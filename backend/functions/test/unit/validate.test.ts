import { test } from "node:test";
import assert from "node:assert/strict";
import { generateKeyPairSync, sign } from "node:crypto";
import { incidentReport, heartbeatReport, e164, timeZone, isoTimestamp } from "../../src/validate";
import { incidentId, inviteKey, newInviteCode } from "../../src/ids";
import { parseDevicePublicKey, unverifiedPayload, verifyDeviceSignature } from "../../src/signed";
import { LIMITS } from "../../src/config";

const rejects = (f: () => unknown, re?: RegExp) =>
  assert.throws(f, (e: any) => e.code === "invalid-argument" && (!re || re.test(e.message)));

export function goodReport(over: Record<string, unknown> = {}) {
  return {
    schema: "incident-report/1", householdId: "h_test", deviceId: "d_test", localSeq: 42,
    trigger: "checkin_timeout", gateOutcome: "checkin_timeout", detectedAtDevice: "2026-12-15T08:00:00Z",
    evidence: [{ type: "impact", group: "IMPACT", score: 0.9, llr: 2, ageSec: 45 }],
    engineVersion: "0.1.0", modelVersions: { m1: "synthetic" }, demoMode: true, ...over,
  };
}

test("a well-formed incident report passes unchanged", () => {
  const r = incidentReport(goodReport());
  assert.equal(r.localSeq, 42);
  assert.deepEqual(r.evidence[0], { type: "impact", group: "IMPACT", score: 0.9, llr: 2, ageSec: 45 });
});

test("incident report: every malformed field is rejected, never coerced", () => {
  rejects(() => incidentReport(goodReport({ schema: "incident-report/2" })), /schema/);
  rejects(() => incidentReport(goodReport({ extra: 1 })), /unexpected field/);
  rejects(() => incidentReport(goodReport({ localSeq: -1 })));
  rejects(() => incidentReport(goodReport({ localSeq: 1.5 })));
  rejects(() => incidentReport(goodReport({ localSeq: "42" })));
  rejects(() => incidentReport(goodReport({ trigger: "fall" })));
  rejects(() => incidentReport(goodReport({ gateOutcome: "none" })));
  rejects(() => incidentReport(goodReport({ demoMode: "true" })));
  rejects(() => incidentReport(goodReport({ householdId: "../other" })));
  rejects(() => incidentReport(goodReport({ deviceId: "" })));
  rejects(() => incidentReport(goodReport({ detectedAtDevice: "yesterday" })));
  rejects(() => incidentReport(goodReport({ evidence: {} })));
  rejects(() => incidentReport(goodReport({ modelVersions: { "a b": "x" } })));
  rejects(() => incidentReport(null));
  rejects(() => incidentReport([]));
});

test("evidence: NaN, infinity, out-of-range and oversize inputs are rejected", () => {
  const ev = (e: Record<string, unknown>) => goodReport({ evidence: [{ type: "impact", group: "IMPACT", score: 0.5, llr: 1, ageSec: 1, ...e }] });
  rejects(() => incidentReport(ev({ llr: NaN })));
  rejects(() => incidentReport(ev({ llr: Infinity })));
  rejects(() => incidentReport(ev({ llr: LIMITS.maxAbsLlr + 1 })));
  rejects(() => incidentReport(ev({ score: 1.01 })));
  rejects(() => incidentReport(ev({ ageSec: -1 })));
  rejects(() => incidentReport(ev({ group: "CAMERA" })));
  rejects(() => incidentReport(ev({ type: "x".repeat(LIMITS.maxEvidenceTypeLength + 1) })), /at most/);
  rejects(() => incidentReport(ev({ raw: [1, 2, 3] })), /unexpected field/);
  const many = Array.from({ length: LIMITS.maxEvidenceItems + 1 }, () => ({ type: "a", group: "IMPACT", score: 0, llr: 0, ageSec: 0 }));
  rejects(() => incidentReport(goodReport({ evidence: many })), /Too many/);
});

test("heartbeat: shape is strict", () => {
  const hb = { schema: "heartbeat/1", householdId: "h", deviceId: "d", seq: 1, uptimeSec: 60,
    status: { mic: false, imu: true, net: true }, appVersion: "1.0" };
  assert.equal(heartbeatReport(hb).seq, 1);
  rejects(() => heartbeatReport({ ...hb, status: { mic: 1, imu: true, net: true } }));
  rejects(() => heartbeatReport({ ...hb, status: { mic: false, imu: true } }));
  rejects(() => heartbeatReport({ ...hb, location: "home" }), /unexpected field/);
});

test("small validators", () => {
  assert.equal(e164("+971501234567", "p"), "+971501234567");
  rejects(() => e164("0501234567", "p"));
  rejects(() => e164("+0123456789", "p"));
  assert.equal(timeZone("Asia/Dubai", "tz"), "Asia/Dubai");
  rejects(() => timeZone("Mars/Olympus", "tz"));
  assert.equal(isoTimestamp("2026-12-15T08:00:00.123+04:00", "t"), "2026-12-15T08:00:00.123+04:00");
  rejects(() => isoTimestamp("2026-13-45T99:00:00Z", "t"));
});

test("incident ID is deterministic, distinct per (device, seq), and unambiguous", () => {
  assert.equal(incidentId("dev1", 42), incidentId("dev1", 42));
  assert.notEqual(incidentId("dev1", 42), incidentId("dev1", 43));
  assert.notEqual(incidentId("dev1", 42), incidentId("dev2", 42));
  assert.notEqual(incidentId("a", 12), incidentId("a1", 2));
  assert.match(incidentId("dev1", 42), /^i_[0-9a-f]{40}$/);
});

test("invite codes: unambiguous alphabet, normalised lookup key", () => {
  for (let i = 0; i < 200; i++) assert.match(newInviteCode(), /^[A-HJ-NP-Z2-9]{10}$/);
  assert.equal(inviteKey("abcd2345ef"), inviteKey(" ABCD2345EF "));
});

test("device signatures: the exact bytes verify; any change, other key or wrong curve does not", () => {
  const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const spki = publicKey.export({ type: "spki", format: "der" }).toString("base64");
  const bytes = Buffer.from(JSON.stringify({ householdId: "h", deviceId: "d", x: 1 }));
  const sig = sign("sha256", bytes, privateKey).toString("base64");
  verifyDeviceSignature(bytes, sig, spki);
  const denied = (e: any) => e.code === "permission-denied";
  assert.throws(() => verifyDeviceSignature(Buffer.from(bytes.toString().replace("1", "2")), sig, spki), denied);
  const other = generateKeyPairSync("ec", { namedCurve: "prime256v1" }).publicKey.export({ type: "spki", format: "der" }).toString("base64");
  assert.throws(() => verifyDeviceSignature(bytes, sig, other), denied);
  assert.throws(() => verifyDeviceSignature(bytes, "AAAA", spki), denied);
  const k384 = generateKeyPairSync("ec", { namedCurve: "secp384r1" }).publicKey.export({ type: "spki", format: "der" }).toString("base64");
  rejects(() => parseDevicePublicKey(k384), /P-256/);
  const rsa = generateKeyPairSync("rsa", { modulusLength: 2048 }).publicKey.export({ type: "spki", format: "der" }).toString("base64");
  rejects(() => parseDevicePublicKey(rsa), /P-256/);
  rejects(() => parseDevicePublicKey("not base64!"));
});

test("envelope payload: non-base64, non-JSON and oversize payloads are rejected", () => {
  rejects(() => unverifiedPayload({ payload: "%%%", sig: "" }), /base64/);
  rejects(() => unverifiedPayload({ payload: Buffer.from("{not json").toString("base64"), sig: "" }), /JSON/);
  const big = Buffer.from(JSON.stringify({ x: "y".repeat(LIMITS.maxPayloadBytes) })).toString("base64");
  rejects(() => unverifiedPayload({ payload: big, sig: "" }), /too large/);
});
