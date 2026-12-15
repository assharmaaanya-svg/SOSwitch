import { generateKeyPairSync, sign, KeyObject } from "node:crypto";
import { initializeApp, getApps } from "firebase-admin/app";
import { getFirestore, Firestore } from "firebase-admin/firestore";
import { DEFAULT_CONFIG, BackendConfig } from "../../src/config";
import { ManualClock } from "../../src/clock";
import { RecordingTransport } from "../../src/transport";
import { RecordingScheduler } from "../../src/scheduler";
import type { Deps } from "../../src/deps";
import * as hh from "../../src/services/households";
import * as dev from "../../src/services/devices";

/**
 * Emulator test fixtures. Everything is synthetic: fictional names, generated keys,
 * fake push tokens. Nothing here can reach a real project: the project ID starts with
 * "demo-", which the Firebase tools refuse to connect to production.
 */
export const PROJECT = "demo-soswitch";

if (!process.env.FIRESTORE_EMULATOR_HOST) {
  throw new Error("FIRESTORE_EMULATOR_HOST is not set: run these tests through `npm run test:emu`.");
}

export function db(): Firestore {
  if (getApps().length === 0) initializeApp({ projectId: PROJECT });
  return getFirestore();
}

/** A fixed, recognisable instant: 15 December 2026, 08:00 UTC. */
export const T0 = Date.UTC(2026, 11, 15, 8, 0, 0);

export interface TestDeps extends Deps {
  clock: ManualClock;
  transport: RecordingTransport;
  scheduler: RecordingScheduler;
}

export function makeDeps(config: Partial<BackendConfig> = {}): TestDeps {
  return {
    db: db(), clock: new ManualClock(T0), transport: new RecordingTransport(),
    scheduler: new RecordingScheduler(), config: { ...DEFAULT_CONFIG, ...config },
  };
}

let n = 0;
export const uniq = (p: string) => `${p}${Date.now().toString(36)}${(n++).toString(36)}`;

export interface DeviceKey {
  did: string;
  privateKey: KeyObject;
}

export interface Household {
  hid: string;
  person: string;
  admin: string;
  r1: string[];
  r2: string[];
  r3: string[];
  device: DeviceKey;
}

export function newKeyPair() {
  const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  return { privateKey, spki: publicKey.export({ type: "spki", format: "der" }).toString("base64") };
}

/** Sign a payload exactly as the phone will: base64 of the UTF-8 JSON bytes, DER ECDSA. */
export function signed(payload: unknown, key: KeyObject) {
  const bytes = Buffer.from(JSON.stringify(payload), "utf8");
  return { payload: bytes.toString("base64"), sig: sign("sha256", bytes, key).toString("base64") };
}

/**
 * A synthetic household built through the real services: an admin creates it, invites a
 * protected person and responders in tiers 1-3, everyone registers a fake push token,
 * and the protected person registers a phone.
 */
export async function household(d: TestDeps, tiers: [number, number, number] = [2, 1, 1]): Promise<Household> {
  const admin = uniq("uAdmin");
  const { householdId: hid } = await hh.createHousehold(d, { uid: admin },
    { timezone: "Asia/Dubai", displayName: "Synthetic Admin", role: "admin" });
  const join = async (role: string, tier: number | undefined, name: string) => {
    const uid = uniq("u");
    const { code } = await hh.createInvite(d, { uid: admin }, { householdId: hid, role, ...(tier ? { tier } : {}) });
    await hh.acceptInvite(d, { uid }, { code, displayName: name });
    await hh.registerToken(d, { uid }, { householdId: hid, token: `fake-token-${uid}-000000` });
    return uid;
  };
  const person = await join("protected", undefined, "Synthetic Person");
  const mk = async (tier: number, count: number) => {
    const out: string[] = [];
    for (let i = 0; i < count; i++) out.push(await join("responder", tier, `Responder T${tier}-${i + 1}`));
    return out;
  };
  const r1 = await mk(1, tiers[0]);
  const r2 = await mk(2, tiers[1]);
  const r3 = await mk(3, tiers[2]);
  await hh.registerToken(d, { uid: admin }, { householdId: hid, token: `fake-token-${admin}-000000` });
  const kp = newKeyPair();
  const { deviceId } = await dev.registerDevice(d, { uid: person }, { householdId: hid, publicKey: kp.spki, appVersion: "0.1.0-test" });
  d.transport.sent.length = 0;
  return { hid, person, admin, r1, r2, r3, device: { did: deviceId, privateKey: kp.privateKey } };
}

export function report(h: Household, over: Record<string, unknown> = {}) {
  return {
    schema: "incident-report/1", householdId: h.hid, deviceId: h.device.did, localSeq: 1,
    trigger: "checkin_timeout", gateOutcome: "checkin_timeout", detectedAtDevice: "2026-12-15T12:00:00+04:00",
    evidence: [{ type: "impact", group: "IMPACT", score: 0.9, llr: 2, ageSec: 45 },
      { type: "stillness", group: "IMMOBILITY", score: 0.7, llr: 1.2, ageSec: 0 }],
    engineVersion: "0.1.0-test", modelVersions: { m1: "synthetic" }, demoMode: true, ...over,
  };
}

export function hb(h: Household, seq: number, over: Record<string, unknown> = {}) {
  return {
    schema: "heartbeat/1", householdId: h.hid, deviceId: h.device.did, seq, uptimeSec: seq * 60,
    status: { mic: false, imu: true, net: true }, appVersion: "0.1.0-test", ...over,
  };
}

/** Assert a promise rejects with a given HttpsError code. */
export async function rejectsWith(p: Promise<unknown>, code: string): Promise<void> {
  try {
    await p;
  } catch (e: any) {
    if (e?.code === code) return;
    throw new Error(`expected ${code}, got ${e?.code ?? e}: ${e?.message}`);
  }
  throw new Error(`expected ${code}, but it succeeded`);
}
