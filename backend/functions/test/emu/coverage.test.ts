import { test } from "node:test";
import assert from "node:assert/strict";
import * as dev from "../../src/services/devices";
import * as inc from "../../src/services/incidents";
import * as e3 from "../../src/services/e3";
import { paths } from "../../src/paths";
import { hb, household, makeDeps, newKeyPair, rejectsWith, report, signed, T0, TestDeps, Household, uniq } from "./helpers";

const beat = (d: TestDeps, h: Household, seq: number, over = {}) =>
  dev.heartbeat(d, { uid: h.person }, signed(hb(h, seq, over), h.device.privateKey));
const device = async (d: TestDeps, h: Household) => (await paths.device(d.db, h.hid, h.device.did).get()).data()!;

// the watchdog scans every household in the emulator, including other tests' fixtures, so
// these tests check their own device rather than global counts

test("heartbeats: signed, sequence must rise, a replay or out-of-order beat changes nothing", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  assert.deepEqual(await beat(d, h, 5), { accepted: true });
  d.clock.advance(60_000);
  assert.deepEqual(await beat(d, h, 4), { accepted: false });
  assert.deepEqual(await beat(d, h, 5), { accepted: false });
  const dv = await device(d, h);
  assert.equal(dv.lastSeq, 5);
  assert.equal(dv.lastHeartbeatAt.toMillis(), T0, "the rejected beats did not move the heartbeat time");
  await rejectsWith(dev.heartbeat(d, { uid: h.person }, signed(hb(h, 9), newKeyPair().privateKey)), "permission-denied");
  await rejectsWith(dev.heartbeat(d, { uid: h.r1[0] }, signed(hb(h, 9), h.device.privateKey)), "permission-denied");
  await rejectsWith(beat(d, h, 9, { status: { mic: "yes", imu: true, net: true } }), "invalid-argument");
});

test("watchdog: silent 5 minutes -> offline, told once; a heartbeat -> back online, told once", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await beat(d, h, 1);
  d.clock.advance(5 * 60_000 - 1);
  await dev.watchdog(d);
  assert.equal((await device(d, h)).coverage, "online", "4:59.999 is not yet silent");
  d.clock.advance(1);
  await dev.watchdog(d);
  assert.equal((await device(d, h)).coverage, "offline");
  d.clock.advance(60_000);
  await dev.watchdog(d);
  const mine = (k: string) => d.transport.ofKind(k).filter((p) => p.data.hid === h.hid);
  assert.equal(mine("coverage").length, 2, "one message each to the responder and the admin, not repeated");
  assert.match(mine("coverage")[0].data.body, /not checked in for 5 minutes\. This is not an emergency alert/);
  assert.equal((await paths.incidents(d.db, h.hid).get()).size, 0, "coverage loss never opens an incident");
  await beat(d, h, 2);
  assert.equal((await device(d, h)).coverage, "online");
  assert.match(mine("coverage").at(-1)!.data.body, /back online/);
});

test("watchdog: a phone that never sent a heartbeat is silent from its registration", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  d.clock.advance(5 * 60_000);
  await dev.watchdog(d);
  assert.equal((await device(d, h)).coverage, "offline");
});

test("watchdog: flapping 3 times in an hour switches to one digest message, then silence", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  let seq = 1;
  const mine = () => d.transport.ofKind("coverage").filter((p) => p.data.hid === h.hid).map((p) => p.data.body);
  for (let k = 0; k < 4; k++) {
    await beat(d, h, seq++);
    d.clock.advance(5 * 60_000);
    await dev.watchdog(d);
  }
  await beat(d, h, seq++);
  const bodies = mine();
  const offline = bodies.filter((b) => /not checked in/.test(b)).length;
  const digest = bodies.filter((b) => /keeps losing its connection/.test(b)).length;
  const online = bodies.filter((b) => /back online/.test(b)).length;
  assert.equal(offline, 2 * 2, "two individual offline messages, to two people");
  assert.equal(digest, 1 * 2, "then one digest, to two people");
  assert.equal(online, 2 * 2, "back-online messages stop during the digest");
  assert.equal((await device(d, h)).offlineTransitions.length, 4);
});

test("pause: the watchdog stays quiet while paused, resumes on its own, and watches from the resume", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await rejectsWith(dev.setPaused(d, { uid: h.r1[0] }, { householdId: h.hid, deviceId: h.device.did, paused: true, minutes: 30 }), "permission-denied");
  await rejectsWith(dev.setPaused(d, { uid: h.person }, { householdId: h.hid, deviceId: h.device.did, paused: true, minutes: 0 }), "invalid-argument");
  await dev.setPaused(d, { uid: h.person }, { householdId: h.hid, deviceId: h.device.did, paused: true, minutes: 30 });
  d.clock.advance(29 * 60_000);
  await dev.watchdog(d);
  assert.equal((await device(d, h)).status, "paused");
  assert.equal((await device(d, h)).coverage, "online", "a pause is not an outage");
  d.clock.advance(60_000);
  await dev.watchdog(d);
  const dv = await device(d, h);
  assert.equal(dv.status, "active");
  assert.equal(dv.watchFromAt.toMillis(), T0 + 30 * 60_000);
  d.clock.advance(4 * 60_000);
  await dev.watchdog(d);
  assert.equal((await device(d, h)).coverage, "online", "silence is counted from the resume, not from before the pause");
});

test("explicit help still goes through while monitoring is paused", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await dev.setPaused(d, { uid: h.person }, { householdId: h.hid, deviceId: h.device.did, paused: true, minutes: 60 });
  const r = await inc.ingestIncident(d, { uid: h.person },
    signed(report(h, { trigger: "explicit_help", gateOutcome: "cancel_window_elapsed" }), h.device.privateKey));
  assert.equal(r.created, true);
});

test("a revoked device is no longer watched and can no longer send", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  await dev.revokeDevice(d, { uid: h.person }, { householdId: h.hid, deviceId: h.device.did });
  d.clock.advance(60 * 60_000);
  await dev.watchdog(d);
  assert.equal((await device(d, h)).coverage, "online", "revoked devices are not reported offline");
  await rejectsWith(beat(d, h, 1), "permission-denied");
});

// e3 services

test("E3: a trial is written before it is sent, is demo-only, and is never re-sent under its ID", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const run = uniq("run");
  const t = await e3.sendTrial(d, { hid: h.hid, targetUid: h.r1[0], runId: run, index: 1 });
  assert.equal(t.trialId, `${run}-001`);
  assert.equal(t.accepted, 1);
  const p = d.transport.ofKind("e3_trial")[0];
  assert.match(p.data.title, /^\[TEST\]/);
  assert.equal(p.data.trialId, t.trialId);
  await rejectsWith(e3.sendTrial(d, { hid: h.hid, targetUid: h.r1[0], runId: run, index: 1 }), "failed-precondition");
  await rejectsWith(e3.sendTrial(d, { hid: h.hid, targetUid: h.person, runId: run, index: 2 }), "permission-denied");
  await paths.household(d.db, h.hid).update({ demoMode: false });
  await rejectsWith(e3.sendTrial(d, { hid: h.hid, targetUid: h.r1[0], runId: run, index: 3 }), "failed-precondition");
});

test("E3: a transport crash still leaves the trial on record, so it is counted, not forgotten", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  d.transport.outcomes.set(`fake-token-${h.r1[0]}-000000`, "throw");
  const t = await e3.sendTrial(d, { hid: h.hid, targetUid: h.r1[0], runId: uniq("run"), index: 1 });
  assert.equal(t.accepted, 0);
  const doc = (await paths.household(d.db, h.hid).collection("e3Trials").doc(t.trialId).get()).data()!;
  assert.match(doc.fcm.transportError, /outage/);
  assert.equal(doc.receipt, null);
});

test("E3 receipts: target only, first kept, duplicates counted, device intervals on one clock, unknown is null", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const t = await e3.sendTrial(d, { hid: h.hid, targetUid: h.r1[0], runId: uniq("run"), index: 1 });
  const body = { householdId: h.hid, trialId: t.trialId, receivedElapsedMs: 1_000_000, postedElapsedMs: 1_000_050,
    uploadElapsedMs: 1_002_500, notificationPosted: true };
  await rejectsWith(e3.trialReceipt(d, { uid: h.r1[1] }, body), "not-found");
  await rejectsWith(e3.trialReceipt(d, { uid: h.r1[0] }, { ...body, uploadElapsedMs: 999_999 }), "invalid-argument");
  d.clock.advance(4_200);
  assert.deepEqual(await e3.trialReceipt(d, { uid: h.r1[0] }, body), { recorded: true });
  d.clock.advance(1_000);
  assert.deepEqual(await e3.trialReceipt(d, { uid: h.r1[0] }, { ...body, uploadElapsedMs: 1_009_000 }), { recorded: false });
  const doc = (await paths.household(d.db, h.hid).collection("e3Trials").doc(t.trialId).get()).data()!;
  assert.equal(doc.receipt.serverReceivedAtMs - doc.dispatchedAtMs, 4_200);
  assert.equal(doc.receipt.holdMs, 2_500);
  assert.equal(doc.receipt.deviceIdle, null);
  assert.equal(doc.duplicateReceipts, 1);
  assert.equal(doc.dispatchedAtMs, T0);
});

test("E3 receipts after a reboot: delivered but hold unknown is recorded, never refused and never lost", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const t = await e3.sendTrial(d, { hid: h.hid, targetUid: h.r1[0], runId: uniq("run"), index: 1 });
  const base = { householdId: h.hid, trialId: t.trialId, receivedElapsedMs: 5_000_000, notificationPosted: true,
    receivedBootCount: 7, uploadBootCount: 8 };
  await rejectsWith(e3.trialReceipt(d, { uid: h.r1[0] }, base), "invalid-argument");
  await rejectsWith(e3.trialReceipt(d, { uid: h.r1[0] }, { ...base, uploadElapsedMs: 5_001_000 }), "invalid-argument");
  await rejectsWith(e3.trialReceipt(d, { uid: h.r1[0] },
    { ...base, uploadElapsedMs: 5_001_000, holdUnknown: "reboot" }), "invalid-argument");
  await rejectsWith(e3.trialReceipt(d, { uid: h.r1[0] }, { ...base, holdUnknown: "maybe" }), "invalid-argument");
  d.clock.advance(90_000);
  assert.deepEqual(await e3.trialReceipt(d, { uid: h.r1[0] }, { ...base, holdUnknown: "reboot" }), { recorded: true });
  const doc = (await paths.household(d.db, h.hid).collection("e3Trials").doc(t.trialId).get()).data()!;
  assert.equal(doc.receipt.holdMs, null);
  assert.equal(doc.receipt.holdUnknown, "reboot");
  assert.equal(doc.receipt.serverReceivedAtMs - doc.dispatchedAtMs, 90_000);
});
