import { test } from "node:test";
import assert from "node:assert/strict";
import * as inc from "../../src/services/incidents";
import * as dev from "../../src/services/devices";
import { paths } from "../../src/paths";
import { household, makeDeps, newKeyPair, rejectsWith, report, signed, T0, TestDeps, Household, uniq } from "./helpers";

const ingest = (d: TestDeps, h: Household, over: Record<string, unknown> = {}, uid = h.person) =>
  inc.ingestIncident(d, { uid }, signed(report(h, over), h.device.privateKey));
const incident = async (d: TestDeps, h: Household, iid: string) => (await paths.incident(d.db, h.hid, iid).get()).data()!;
const delivery = async (d: TestDeps, h: Household, iid: string, uid: string) =>
  (await paths.delivery(d.db, h.hid, iid, uid).get()).data();

// ingestion and identity

test("a verified report opens one incident: alerting, tier 1, server-timed evidence, three timers", async () => {
  const d = makeDeps();
  const h = await household(d);
  const r = await ingest(d, h);
  assert.deepEqual({ ...r, incidentId: undefined }, { incidentId: undefined, created: true, merged: false, duplicate: false });
  const i = await incident(d, h, r.incidentId);
  assert.equal(i.state, "alerting");
  assert.equal(i.tier, 1);
  assert.equal(i.openedAt.toMillis(), T0, "opened at SERVER time, not the device's detectedAtDevice");
  assert.equal(i.evidenceSummary[0].at.toMillis(), T0 - 45_000, "evidence time = server time minus its reported age");
  assert.equal(i.evidenceSummary[0].llr, undefined, "only type, group, score and time are kept (XII.2)");
  assert.deepEqual(d.scheduler.scheduled.map((t) => [t.stage, t.delayMs, t.round]),
    [["deliver", 30_000, 0], ["ack", 90_000, 0], ["all", 180_000, 0]]);
  assert.equal(i.escalationScheduled, true);
});

test("fan-out: tier 1 only, high-priority data message, no medical, evidence or score in the payload, [TEST] in demo", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 1, 1]);
  const { incidentId } = await ingest(d, h);
  const out = await inc.fanOutIfNeeded(d, h.hid, incidentId);
  assert.deepEqual(new Set(out!.sentTo), new Set([...h.r1, h.admin]));
  const pushes = d.transport.ofKind("incident_alert");
  for (const p of pushes) {
    assert.match(p.data.body, /^\[TEST\] Synthetic Person may need help\.$/);
    const blob = JSON.stringify(p.data);
    for (const banned of ["IMPACT", "score", "llr", "evidence", "medical", "address", "0.9"]) {
      assert.equal(blob.includes(banned), false, `payload must not contain ${banned}`);
    }
  }
  const del = await delivery(d, h, incidentId, h.r1[0]);
  assert.equal(del!.dispatchedAt.toMillis(), T0);
  assert.equal(del!.fcmAcceptedAt.toMillis(), T0);
  assert.equal(del!.deliveredAt, null, "FCM acceptance is NOT device delivery");
  assert.equal(del!.openedAt, null);
  assert.equal(await inc.fanOutIfNeeded(d, h.hid, incidentId), null, "a second call owes nothing");
});

test("the same report retried, sequentially and concurrently, is one incident and one fan-out", async () => {
  const d = makeDeps();
  const h = await household(d);
  const env = signed(report(h, { localSeq: 7 }), h.device.privateKey);
  const first = await inc.ingestIncident(d, { uid: h.person }, env);
  const again = await inc.ingestIncident(d, { uid: h.person }, env);
  assert.equal(again.incidentId, first.incidentId);
  assert.equal(again.duplicate, true);
  const burst = await Promise.all([1, 2, 3, 4, 5].map(() => inc.ingestIncident(d, { uid: h.person }, env)));
  assert.equal(new Set(burst.map((b) => b.incidentId)).size, 1);
  assert.equal((await paths.incidents(d.db, h.hid).get()).size, 1);
  await inc.fanOutIfNeeded(d, h.hid, first.incidentId);
  await inc.fanOutIfNeeded(d, h.hid, first.incidentId);
  assert.equal(d.transport.ofKind("incident_alert").length, 3, "2 tier-1 responders + 1 admin, once each");
});

test("concurrent DIFFERENT reports from one household: exactly one incident, the rest merge", async () => {
  const d = makeDeps();
  const h = await household(d);
  const res = await Promise.all([10, 11, 12, 13].map((s) => ingest(d, h, { localSeq: s })));
  assert.equal(res.filter((r) => r.created).length, 1);
  assert.equal(res.filter((r) => r.merged).length, 3);
  assert.equal(new Set(res.map((r) => r.incidentId)).size, 1);
  const i = await incident(d, h, res[0].incidentId);
  assert.equal(i.reportCount, 4);
});

test("merge window: within 120 s merges without a second fan-out; after it, a new incident", async () => {
  const d = makeDeps();
  const h = await household(d);
  const a = await ingest(d, h, { localSeq: 1 });
  await inc.fanOutIfNeeded(d, h.hid, a.incidentId);
  d.clock.advance(119_000);
  const b = await ingest(d, h, { localSeq: 2, trigger: "explicit_help", gateOutcome: "user_help" });
  assert.equal(b.merged, true);
  assert.equal(b.incidentId, a.incidentId);
  assert.equal(await inc.fanOutIfNeeded(d, h.hid, a.incidentId), null, "merging owes no fan-out");
  const i = await incident(d, h, a.incidentId);
  assert.deepEqual(i.triggers, ["checkin_timeout", "explicit_help"]);
  d.clock.advance(2_000);
  const c = await ingest(d, h, { localSeq: 3 });
  assert.equal(c.created, true);
  assert.notEqual(c.incidentId, a.incidentId);
});

test("devices cannot impersonate devices: wrong key, wrong account, revoked, or a payload altered after signing", async () => {
  const d = makeDeps();
  const h = await household(d);
  const other = newKeyPair();
  await rejectsWith(inc.ingestIncident(d, { uid: h.person }, signed(report(h), other.privateKey)), "permission-denied");
  await rejectsWith(ingest(d, h, {}, h.r1[0]), "permission-denied");
  await rejectsWith(ingest(d, h, {}, h.admin), "permission-denied");
  const env = signed(report(h), h.device.privateKey);
  const tampered = { ...env, payload: Buffer.from(Buffer.from(env.payload, "base64").toString().replace('"localSeq":1', '"localSeq":2')).toString("base64") };
  await rejectsWith(inc.ingestIncident(d, { uid: h.person }, tampered), "permission-denied");
  const swapped = signed(report(h, { deviceId: "d_someoneElse" }), h.device.privateKey);
  await rejectsWith(inc.ingestIncident(d, { uid: h.person }, swapped), "permission-denied");
  const h2 = await household(d);
  await rejectsWith(inc.ingestIncident(d, { uid: h.person }, signed(report(h2), h.device.privateKey)), "permission-denied");
  await dev.revokeDevice(d, { uid: h.admin }, { householdId: h.hid, deviceId: h.device.did });
  await rejectsWith(ingest(d, h), "permission-denied");
  assert.equal((await paths.incidents(d.db, h.hid).get()).size, 0);
});

test("the verification-gate contract: a trigger with an impossible gate exit, or the wrong mode, is refused", async () => {
  const d = makeDeps();
  const h = await household(d);
  await rejectsWith(ingest(d, h, { trigger: "explicit_help", gateOutcome: "checkin_timeout" }), "invalid-argument");
  await rejectsWith(ingest(d, h, { trigger: "alarm", gateOutcome: "cancel_window_elapsed" }), "invalid-argument");
  await rejectsWith(ingest(d, h, { demoMode: false }), "failed-precondition");
  await rejectsWith(inc.ingestIncident(d, { uid: h.person }, { payload: "e30=", sig: "AAAA" }), "invalid-argument");
});

test("rate limit applies to NEW incidents only; a retry is never refused", async () => {
  const d = makeDeps({ incidentRateLimit: 2, mergeWindowMs: 1 });
  const h = await household(d);
  const first = signed(report(h, { localSeq: 1 }), h.device.privateKey);
  await inc.ingestIncident(d, { uid: h.person }, first);
  d.clock.advance(10);
  await ingest(d, h, { localSeq: 2 });
  d.clock.advance(10);
  await rejectsWith(ingest(d, h, { localSeq: 3 }), "resource-exhausted");
  assert.equal((await inc.ingestIncident(d, { uid: h.person }, first)).duplicate, true);
});

test("network interruption: if scheduling fails after the incident commits, the phone's retry schedules it", async () => {
  const d = makeDeps();
  const h = await household(d);
  const realSchedule = d.scheduler.schedule.bind(d.scheduler);
  d.scheduler.schedule = async () => { throw new Error("simulated Cloud Tasks outage"); };
  const env = signed(report(h), h.device.privateKey);
  await assert.rejects(inc.ingestIncident(d, { uid: h.person }, env), /outage/);
  const [only] = (await paths.incidents(d.db, h.hid).get()).docs;
  assert.equal(only.data().escalationScheduled, false);
  d.scheduler.schedule = realSchedule;
  const retry = await inc.ingestIncident(d, { uid: h.person }, env);
  assert.equal(retry.duplicate, true);
  assert.equal((await incident(d, h, retry.incidentId)).escalationScheduled, true);
  assert.deepEqual(d.scheduler.stages(retry.incidentId), ["deliver", "ack", "all"]);
});

// escalation

test("deliver timer: no tier-1 device receipt -> tier 2 is alerted; tier 1 is not re-sent", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 1, 1]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  d.transport.sent.length = 0;
  d.clock.advance(30_000);
  assert.deepEqual(await inc.escalate(d, { hid: h.hid, iid, stage: "deliver", round: 0 }), { raisedTo: 2 });
  const out = await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.deepEqual(out!.sentTo, h.r2);
});

test("deliver timer: a tier-1 device receipt prevents escalation; FCM acceptance alone does not", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 1, 1]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.ok((await delivery(d, h, iid, h.r1[0]))!.fcmAcceptedAt, "FCM accepted it...");
  await inc.receipt(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, kind: "delivered" });
  d.clock.advance(30_000);
  assert.deepEqual(await inc.escalate(d, { hid: h.hid, iid, stage: "deliver", round: 0 }), { raisedTo: null });
});

test("ack and all timers: unclaimed -> tier 2 then tier 3; idempotent, and stale or late tasks do nothing", async () => {
  const d = makeDeps();
  const h = await household(d);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await inc.receipt(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, kind: "delivered" });
  d.clock.advance(90_000);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "ack", round: 0 })).raisedTo, 2);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "ack", round: 0 })).raisedTo, null, "at-least-once delivery");
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "all", round: 99 })).raisedTo, null, "wrong round");
  d.clock.advance(90_000);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "all", round: 0 })).raisedTo, 3);
  assert.equal((await incident(d, h, iid)).tier, 3);
  const types = (await paths.timeline(d.db, h.hid, iid).get()).docs.map((x) => x.data().type);
  assert.deepEqual(types, ["opened", "escalated", "escalated"]);
});

test("a timer that fires after a claim or a resolution does nothing", async () => {
  const d = makeDeps();
  const h = await household(d);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await inc.respond(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 10 });
  d.clock.advance(200_000);
  for (const stage of ["deliver", "ack", "all"] as const) {
    assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage, round: 0 })).raisedTo, null);
  }
  await inc.resolve(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, outcome: "person_ok" });
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "eta", round: 1 })).raisedTo, null);
});

// receipts

test("receipts: own record only, only for an alert actually sent, first wins, order preserved, kinds never conflated", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 1, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const r = (uid: string, kind: string, extra = {}) => inc.receipt(d, { uid }, { householdId: h.hid, incidentId: iid, kind, ...extra });
  await rejectsWith(r(h.r2[0], "delivered"), "not-found");
  await rejectsWith(r(h.person, "delivered"), "permission-denied");
  await rejectsWith(r(uniq("uOut"), "delivered"), "permission-denied");
  await rejectsWith(r(h.r1[0], "claimed"), "invalid-argument");
  d.clock.advance(4_000);
  assert.deepEqual(await r(h.r1[0], "opened", { deviceTimeMs: 1 }), { recorded: true });
  d.clock.advance(1_000);
  assert.deepEqual(await r(h.r1[0], "delivered"), { recorded: true });
  assert.deepEqual(await r(h.r1[0], "delivered"), { recorded: false });
  const del = (await delivery(d, h, iid, h.r1[0]))!;
  assert.equal(del.openedAt.toMillis(), T0 + 4_000);
  assert.equal(del.deliveredAt.toMillis(), T0 + 5_000, "the later receipt keeps its own, later, time");
  assert.equal(del.notificationPostedAt, null, "opened does not imply posted");
  assert.equal(del.deviceTimes.opened, 1, "device time kept as metadata only");
  const others = (await delivery(d, h, iid, h.admin))!;
  assert.equal(others.deliveredAt, null, "nobody can file a receipt for anyone else");
});

// claim race and lifecycle

test("three responders claim at once: exactly one primary, the person is told once, X.4 holds before the claim", async () => {
  const d = makeDeps();
  const h = await household(d, [3, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.equal(d.transport.ofKind("help_status").length, 0, "nobody is coming until somebody claims");
  const res = await Promise.all(h.r1.map((uid, k) =>
    inc.respond(d, { uid }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 5 + k })));
  assert.equal(res.filter((x) => x.primary).length, 1);
  assert.equal(res.filter((x) => x.joined).length, 2);
  const i = await incident(d, h, iid);
  assert.equal(i.state, "claimed");
  const winner = h.r1[res.findIndex((x) => x.primary)];
  assert.equal(i.primaryResponder, winner);
  const told = d.transport.ofKind("help_status");
  assert.equal(told.length, 1);
  assert.match(told[0].data.body, /^\[TEST\] Responder T1-\d is going \(ETA \d+ min\)\.$/);
  assert.equal(d.scheduler.scheduled.filter((t) => t.stage === "eta").length, 1);
});

test("release: back to alerting, a new escalation round, and everyone eligible except the releaser is re-alerted", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const [a, b] = h.r1;
  await inc.respond(d, { uid: a }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 10 });
  await rejectsWith(inc.release(d, { uid: b }, { householdId: h.hid, incidentId: iid }), "failed-precondition");
  d.transport.sent.length = 0;
  await inc.release(d, { uid: a }, { householdId: h.hid, incidentId: iid });
  const i = await incident(d, h, iid);
  assert.equal(i.state, "alerting");
  assert.equal(i.primaryResponder, null);
  assert.equal(i.escalationRound, 1);
  assert.deepEqual(d.scheduler.scheduled.filter((t) => t.round === 1 && t.stage !== "eta").map((t) => t.stage), ["deliver", "ack", "all"]);
  const out = await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.deepEqual(new Set(out!.sentTo), new Set([b, h.admin]));
  assert.match(d.transport.ofKind("incident_alert")[0].data.body, /can no longer come/);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "ack", round: 0 })).raisedTo, null, "old round is dead");
});

test("'I can't' from the primary is a release; from anyone else it only records the answer", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await inc.respond(d, { uid: h.r1[1] }, { householdId: h.hid, incidentId: iid, response: "cannot" });
  assert.equal((await incident(d, h, iid)).state, "alerting");
  await inc.respond(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 3 });
  const r = await inc.respond(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, response: "cannot" });
  assert.equal(r.released, true);
  const out = await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.deepEqual(out!.sentTo, [h.admin], "the one who said 'cannot' and the releaser are both left out");
});

test("ETA expiry re-escalates to every tier but keeps the claim; an ETA task from an older claim does nothing", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 1, 1]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const [a] = h.r1;
  await inc.respond(d, { uid: a }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 10 });
  await inc.respond(d, { uid: a }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 20 });
  d.clock.advance(10 * 60_000);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "eta", round: 1 })).raisedTo, null, "superseded ETA");
  d.clock.advance(10 * 60_000);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "eta", round: 2 })).raisedTo, 3);
  const i = await incident(d, h, iid);
  assert.equal(i.state, "claimed");
  assert.equal(i.primaryResponder, a);
  const out = await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.equal(out!.sentTo.includes(a), false);
  assert.ok(out!.sentTo.includes(h.r3[0]));
  assert.match(d.transport.ofKind("incident_alert").at(-1)!.data.body, /has not confirmed arriving/);
});

test("an eta task delivered twice alerts the circle once", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 1, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await inc.respond(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 5 });
  d.clock.advance(5 * 60_000);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "eta", round: 1 })).raisedTo, 3);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const seq = (await incident(d, h, iid)).fanOutSeq;
  d.transport.sent.length = 0;
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "eta", round: 1 })).raisedTo, null);
  assert.equal((await incident(d, h, iid)).fanOutSeq, seq, "no second fan-out is owed");
  assert.equal(await inc.fanOutIfNeeded(d, h.hid, iid), null);
  assert.equal(d.transport.ofKind("incident_alert").length, 0);
});

test("arrival and resolution: who may, and the first outcome is the one kept", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const [a, b] = h.r1;
  await rejectsWith(inc.arrived(d, { uid: a }, { householdId: h.hid, incidentId: iid }), "failed-precondition");
  await inc.respond(d, { uid: a }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 5 });
  await rejectsWith(inc.arrived(d, { uid: b }, { householdId: h.hid, incidentId: iid }), "permission-denied");
  await inc.arrived(d, { uid: a }, { householdId: h.hid, incidentId: iid });
  assert.match(d.transport.ofKind("help_status").at(-1)!.data.body, /has arrived/);
  await rejectsWith(inc.resolve(d, { uid: b }, { householdId: h.hid, incidentId: iid, outcome: "false_alarm" }), "permission-denied");
  await rejectsWith(inc.resolve(d, { uid: a }, { householdId: h.hid, incidentId: iid, outcome: "cured" }), "invalid-argument");
  await inc.resolve(d, { uid: a }, { householdId: h.hid, incidentId: iid, outcome: "help_given" });
  await rejectsWith(inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: iid, outcome: "false_alarm" }), "failed-precondition");
  await rejectsWith(inc.respond(d, { uid: b }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 1 }), "failed-precondition");
  const i = await incident(d, h, iid);
  assert.equal(i.outcome, "help_given");
  assert.equal(i.resolvedBy, a);
  assert.deepEqual(await inc.receipt(d, { uid: b }, { householdId: h.hid, incidentId: iid, kind: "opened" }), { recorded: true },
    "a late receipt after resolution is still kept, and flagged");
  assert.equal((await delivery(d, h, iid, b))!.afterResolution.opened, true);
  assert.deepEqual((await paths.timeline(d.db, h.hid, iid).get()).docs.map((x) => x.data().type),
    ["opened", "claimed", "arrived", "resolved"]);
});

test("the protected person can close their own alert ('I'm OK') at any point", async () => {
  const d = makeDeps();
  const h = await household(d);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: iid, outcome: "person_ok" });
  assert.equal((await incident(d, h, iid)).state, "resolved");
  assert.equal(d.transport.ofKind("incident_update").length, 3, "everyone alerted is told it is closed");
});

// transport failures

test("transport outage: fan-out throws so the platform retries, and the retry sends what is still owed", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  d.transport.outcomes.set(`fake-token-${h.r1[0]}-000000`, "throw");
  await assert.rejects(inc.fanOutIfNeeded(d, h.hid, iid), /outage/);
  const i = await incident(d, h, iid);
  assert.equal(i.fanOutDoneSeq, 0, "not marked done, so it will be retried");
  assert.equal((await delivery(d, h, iid, h.r1[0]))!.fcmLast.transportFailed, true);
  d.transport.outcomes.clear();
  const before = d.transport.sent.length;
  const out = await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.deepEqual(out!.sentTo, [h.r1[0]], "only the member whose send failed is re-sent; the admin is not duplicated");
  assert.equal(d.transport.sent.length - before, 1);
  assert.equal((await incident(d, h, iid)).fanOutDoneSeq, 1);
  assert.equal((await delivery(d, h, iid, h.r1[0]))!.dispatchCount, 2);
});

test("rejected and dead tokens: recorded as not accepted, dead tokens removed, unreachable members marked", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const [a, b] = h.r1;
  d.transport.outcomes.set(`fake-token-${a}-000000`, "dead");
  await paths.tokens(d.db, h.hid, b).delete();
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const da = (await delivery(d, h, iid, a))!;
  assert.equal(da.fcmAcceptedAt, null);
  assert.deepEqual(da.fcmLast.errorCodes, ["messaging/registration-token-not-registered"]);
  assert.deepEqual((await paths.tokens(d.db, h.hid, a).get()).data()!.tokens, []);
  const db_ = (await delivery(d, h, iid, b))!;
  assert.equal(db_.unreachable, true);
  assert.equal(db_.dispatchedAt.toMillis(), T0, "an attempt is still recorded, not silently skipped");
  d.clock.advance(30_000);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "deliver", round: 0 })).raisedTo, 2,
    "nobody in tier 1 could be reached, so the deliver timer escalates");
});
