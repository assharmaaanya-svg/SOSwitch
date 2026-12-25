import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import * as inc from "../../src/services/incidents";
import * as dev from "../../src/services/devices";
import { unverifiedPayload, verifyDeviceSignature } from "../../src/signed";
import { heartbeatReport, incidentReport } from "../../src/validate";
import { incidentId } from "../../src/ids";
import { paths } from "../../src/paths";
import { household, makeDeps, signed } from "./helpers";

// the fixture was built and signed by the protected app's own kotlin code, ReportBuilder and a
// SHA256withECDSA signer, and app/src/test/.../ReportContractTest.kt fails if the builder stops
// producing it. so these checks are against what the phone really sends, not a hand written copy
const fixture = JSON.parse(readFileSync(join(__dirname, "..", "..", "..", "test", "fixtures", "android-report.json"), "utf8"));

test("android contract: a kotlin signature verifies in node and the report passes the backend's validation", () => {
  const { bytes, json } = unverifiedPayload({ payload: fixture.payload, sig: fixture.sig });
  verifyDeviceSignature(bytes, fixture.sig, fixture.publicKey);
  const r = incidentReport(json);
  assert.equal(r.trigger, "checkin_timeout");
  assert.equal(r.gateOutcome, "checkin_timeout");
  assert.equal(r.evidence.length, 2);
  assert.equal(r.evidence[0].ageSec, 80);
  // one changed byte breaks the signature
  const tampered = Buffer.from(bytes);
  tampered[tampered.length - 3] ^= 1;
  assert.throws(() => verifyDeviceSignature(tampered, fixture.sig, fixture.publicKey));
});

test("android contract: the phone's incident key is the backend's incident id", () => {
  assert.equal(incidentId("dev_demo", 1), "i_833919bed28f6054e416b18fec64431a0971f02b");
});

test("android contract: an android shaped report runs from ingestion through claim to resolution", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const text = Buffer.from(fixture.payload, "base64").toString("utf8")
    .replace("hh_fixture", h.hid).replace("dev_fixture", h.device.did);
  const body = JSON.parse(text);
  const first = await inc.ingestIncident(d, { uid: h.person }, signed(body, h.device.privateKey));
  assert.equal(first.created, true);
  assert.equal(first.incidentId, incidentId(h.device.did, 1));
  // the phone lost the reply and sent the same report again
  const again = await inc.ingestIncident(d, { uid: h.person }, signed(body, h.device.privateKey));
  assert.deepEqual(again, { incidentId: first.incidentId, created: false, merged: false, duplicate: true });
  await inc.fanOutIfNeeded(d, h.hid, first.incidentId);
  const responder = h.r1[0];
  await inc.receipt(d, { uid: responder }, { householdId: h.hid, incidentId: first.incidentId, kind: "delivered" });
  await inc.respond(d, { uid: responder }, { householdId: h.hid, incidentId: first.incidentId, response: "going", etaMinutes: 10 });
  let doc = (await paths.incident(d.db, h.hid, first.incidentId).get()).data()!;
  assert.equal(doc.state, "claimed");
  const seenAtClaim = doc.timelineSeq;
  await inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: first.incidentId, outcome: "person_ok" });
  doc = (await paths.incident(d.db, h.hid, first.incidentId).get()).data()!;
  assert.equal(doc.state, "resolved");
  assert.ok(doc.timelineSeq > seenAtClaim, "the phone can order updates by timelineSeq");
});

// the heartbeat fixture comes from HeartbeatBuilder and a SHA256withECDSA signer in
// app/src/test/.../HeartbeatReporterTest.kt, which fails if the builder stops producing it
const heartbeatFixture = JSON.parse(readFileSync(join(__dirname, "..", "..", "..", "test", "fixtures", "android-heartbeat.json"), "utf8"));

test("android contract: a kotlin heartbeat verifies in node and passes the backend's validation", () => {
  const { bytes, json } = unverifiedPayload({ payload: heartbeatFixture.payload, sig: heartbeatFixture.sig });
  verifyDeviceSignature(bytes, heartbeatFixture.sig, heartbeatFixture.publicKey);
  const h = heartbeatReport(json);
  assert.equal(h.seq, 7);
  assert.deepEqual(h.status, { mic: false, imu: true, net: true });
});

test("android contract: an android shaped heartbeat is accepted once and a repeat seq is ignored", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const body = JSON.parse(Buffer.from(heartbeatFixture.payload, "base64").toString("utf8")
    .replace("hh_fixture", h.hid).replace("dev_fixture", h.device.did));
  assert.deepEqual(await dev.heartbeat(d, { uid: h.person }, signed(body, h.device.privateKey)), { accepted: true });
  assert.deepEqual(await dev.heartbeat(d, { uid: h.person }, signed(body, h.device.privateKey)), { accepted: false });
});
