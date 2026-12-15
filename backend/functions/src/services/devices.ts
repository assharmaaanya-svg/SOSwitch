import { Timestamp } from "firebase-admin/firestore";
import type { Caller, Deps } from "../deps";
import { paths } from "../paths";
import { conflict, denied, notFound } from "../errors";
import { listMembers, requireCaller, requireMember } from "../authz";
import { bool, heartbeatReport, id, int, isPlainObject, obj, str } from "../validate";
import { envelope, parseDevicePublicKey, unverifiedPayload, verifyDeviceSignature } from "../signed";
import { LIMITS } from "../config";
import { newId } from "../ids";
import { householdText, label, pushToMembers } from "../notify";
import { audit, msOf, nowTs } from "../util";

/**
 * The protected person's phone(s): registration, signed heartbeats, pause/resume (XII.3).
 *
 * A device is identified by a key pair whose private half stays in the phone's keystore.
 * A request "from" a device is accepted only if (1) the caller is signed in as the
 * account that registered the device, (2) the device is not revoked, and (3) the payload
 * is signed by the registered key. So knowing another device's ID is useless, and so is
 * a valid signature replayed under someone else's account.
 *
 * Coverage (is the phone watching?) is kept apart from incidents (does someone need
 * help?). Nothing here opens, changes or closes an incident.
 */

export interface VerifiedDevice<T> {
  hid: string;
  did: string;
  device: FirebaseFirestore.DocumentData;
  payload: T;
}

export async function verifiedDevice<T>(
  deps: Deps, caller: Caller | undefined, raw: unknown, parse: (v: unknown) => T,
): Promise<VerifiedDevice<T>> {
  const uid = requireCaller(caller);
  const env = envelope(raw);
  const { bytes, json } = unverifiedPayload(env);
  const head = isPlainObject(json) ? json : {};
  const hid = id(head.householdId, "householdId");
  const did = id(head.deviceId, "deviceId");
  const snap = await paths.device(deps.db, hid, did).get();
  const device = snap.data();
  // Unknown device, another account's device and a revoked device are indistinguishable.
  if (!device || device.ownerUid !== uid || device.status === "revoked") throw denied();
  verifyDeviceSignature(bytes, env.sig, device.publicKey);
  await requireMember(deps, hid, uid, ["protected"]);
  return { hid, did, device, payload: parse(json) };
}

export async function registerDevice(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "publicKey", "appVersion"]);
  const hid = id(o.householdId, "householdId");
  const publicKey = str(o.publicKey, "publicKey", 400);
  const appVersion = str(o.appVersion, "appVersion", LIMITS.maxVersionStringLength);
  await requireMember(deps, hid, uid, ["protected"]);
  parseDevicePublicKey(publicKey);
  const existing = await paths.devices(deps.db, hid).where("status", "in", ["active", "paused"]).get();
  if (existing.size >= deps.config.maxDevicesPerHousehold) throw conflict("Too many devices in this household.");
  const did = newId("d");
  const now = nowTs(deps);
  await paths.device(deps.db, hid, did).set({
    type: "phone", ownerUid: uid, publicKey, appVersion, status: "active",
    registeredAt: now, lastHeartbeatAt: null, lastSeq: -1, heartbeatStatus: null,
    // The watchdog measures silence from the later of the last heartbeat and this. A
    // device that has never sent a heartbeat is therefore silent from registration.
    watchFromAt: now, coverage: "online", coverageChangedAt: now,
    pausedUntil: null, offlineTransitions: [], digestUntil: null,
    incidentRate: { windowStartMs: 0, count: 0 },
  });
  await audit(deps, hid, { type: "device_registered", by: uid, target: did });
  return { deviceId: did };
}

export async function revokeDevice(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "deviceId"]);
  const hid = id(o.householdId, "householdId");
  const did = id(o.deviceId, "deviceId");
  await requireMember(deps, hid, uid, ["protected", "admin"]);
  const ref = paths.device(deps.db, hid, did);
  if (!(await ref.get()).exists) throw notFound("Device");
  await ref.update({ status: "revoked", revokedAt: nowTs(deps) });
  await audit(deps, hid, { type: "device_revoked", by: uid, target: did });
  return { ok: true };
}

/**
 * Pause monitoring for a bounded time (X: pause and auto-resume). A pause is NOT a
 * coverage loss: the watchdog stays quiet while paused, and the circle is told that
 * monitoring is paused rather than that the phone vanished.
 */
export async function setPaused(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "deviceId", "paused", "minutes"]);
  const hid = id(o.householdId, "householdId");
  const did = id(o.deviceId, "deviceId");
  const paused = bool(o.paused, "paused");
  await requireMember(deps, hid, uid, ["protected", "admin"]);
  const ref = paths.device(deps.db, hid, did);
  const nowMs = deps.clock.nowMs();
  await deps.db.runTransaction(async (tx) => {
    const d = (await tx.get(ref)).data();
    if (!d || d.status === "revoked") throw notFound("Device");
    if (paused) {
      const minutes = int(o.minutes, "minutes", 1, deps.config.maxPauseMinutes);
      tx.update(ref, { status: "paused", pausedUntil: Timestamp.fromMillis(nowMs + minutes * 60_000) });
    } else {
      tx.update(ref, { status: "active", pausedUntil: null, watchFromAt: Timestamp.fromMillis(nowMs) });
    }
    tx.set(paths.coverage(deps.db, hid, did).doc(), {
      event: paused ? "paused" : "resumed", at: Timestamp.fromMillis(nowMs), by: uid,
    });
  });
  await audit(deps, hid, { type: paused ? "monitoring_paused" : "monitoring_resumed", by: uid, target: did });
  return { ok: true };
}

async function notifyCoverage(deps: Deps, hid: string, text: string): Promise<void> {
  const members = await listMembers(deps, hid);
  const t = await householdText(deps, hid, members);
  const to = members.filter((m) => m.role !== "protected").map((m) => m.uid);
  await pushToMembers(deps, hid, to, "coverage", { title: label(t, "SOSwitch status"), body: label(t, text) });
}

/**
 * A signed heartbeat (XII.3, XVI.5). The sequence number must rise: a lower or repeated
 * one is a replay or an out-of-order delivery and changes nothing. The phone must keep
 * its sequence across restarts for this to hold.
 */
export async function heartbeat(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const v = await verifiedDevice(deps, caller, raw, heartbeatReport);
  const ref = paths.device(deps.db, v.hid, v.did);
  const nowMs = deps.clock.nowMs();
  const result = await deps.db.runTransaction(async (tx) => {
    const d = (await tx.get(ref)).data()!;
    if (v.payload.seq <= d.lastSeq) return { accepted: false, backOnline: false };
    const backOnline = d.coverage === "offline";
    tx.update(ref, {
      lastHeartbeatAt: Timestamp.fromMillis(nowMs), lastSeq: v.payload.seq,
      heartbeatStatus: { ...v.payload.status, uptimeSec: v.payload.uptimeSec },
      appVersion: v.payload.appVersion,
      ...(backOnline ? { coverage: "online", coverageChangedAt: Timestamp.fromMillis(nowMs) } : {}),
    });
    if (backOnline) {
      tx.set(paths.coverage(deps.db, v.hid, v.did).doc(), { event: "online", at: Timestamp.fromMillis(nowMs) });
    }
    const digest = (msOf(d.digestUntil) ?? 0) > nowMs;
    return { accepted: true, backOnline: backOnline && !digest };
  });
  if (result.backOnline) {
    const t = await householdText(deps, v.hid);
    await notifyCoverage(deps, v.hid, `${t.personName}'s SOSwitch phone is back online.`);
  }
  return { accepted: result.accepted };
}

/**
 * The watchdog (XII.3): every minute, find phones that have gone silent.
 *
 * Silence of watchdogSilenceMs marks a phone offline and tells the circle once. The first
 * valid heartbeat marks it online again. If it flaps flapDigestThreshold times within
 * flapWindowMs, individual messages stop and one "unstable" message is sent instead, so
 * a bad connection cannot become a stream of alarms the circle learns to ignore.
 *
 * "Offline" means "SOSwitch cannot watch", never "something has happened". It is not an
 * incident and does not escalate.
 */
export async function watchdog(deps: Deps): Promise<{ checked: number; wentOffline: number; resumed: number }> {
  const nowMs = deps.clock.nowMs();
  const now = Timestamp.fromMillis(nowMs);
  const snap = await deps.db.collectionGroup("devices").where("status", "in", ["active", "paused"]).get();
  let wentOffline = 0;
  let resumed = 0;
  for (const doc of snap.docs) {
    const hid = doc.ref.parent.parent!.id;
    const outcome = await deps.db.runTransaction(async (tx) => {
      const d = (await tx.get(doc.ref)).data();
      if (!d) return null;
      if (d.status === "paused") {
        if ((msOf(d.pausedUntil) ?? Infinity) <= nowMs) {
          tx.update(doc.ref, { status: "active", pausedUntil: null, watchFromAt: now });
          tx.set(paths.coverage(deps.db, hid, doc.id).doc(), { event: "resumed_automatically", at: now });
          return "resumed" as const;
        }
        return null;
      }
      if (d.status !== "active" || d.coverage === "offline") return null;
      const since = Math.max(msOf(d.lastHeartbeatAt) ?? 0, msOf(d.watchFromAt) ?? 0);
      if (nowMs - since < deps.config.watchdogSilenceMs) return null;
      const recent: number[] = (d.offlineTransitions ?? [])
        .filter((t: number) => t > nowMs - deps.config.flapWindowMs);
      recent.push(nowMs);
      const inDigest = (msOf(d.digestUntil) ?? 0) > nowMs;
      const startDigest = !inDigest && recent.length >= deps.config.flapDigestThreshold;
      tx.update(doc.ref, {
        coverage: "offline", coverageChangedAt: now, offlineTransitions: recent,
        ...(startDigest ? { digestUntil: Timestamp.fromMillis(nowMs + deps.config.flapWindowMs) } : {}),
      });
      tx.set(paths.coverage(deps.db, hid, doc.id).doc(), {
        event: "offline", at: now, silentForMs: nowMs - since,
      });
      return startDigest ? "digest" as const : inDigest ? "suppressed" as const : "offline" as const;
    });
    if (outcome === "resumed") resumed++;
    if (outcome === "offline" || outcome === "digest" || outcome === "suppressed") wentOffline++;
    if (outcome === "offline" || outcome === "digest") {
      const t = await householdText(deps, hid);
      const minutes = Math.round(deps.config.watchdogSilenceMs / 60_000);
      await notifyCoverage(deps, hid, outcome === "digest"
        ? `${t.personName}'s SOSwitch phone keeps losing its connection. Further changes in the next hour will not be sent one by one. SOSwitch may not be able to watch.`
        : `${t.personName}'s SOSwitch phone has not checked in for ${minutes} minutes. This is not an emergency alert, but SOSwitch cannot watch until it reconnects.`);
    }
  }
  return { checked: snap.size, wentOffline, resumed };
}
