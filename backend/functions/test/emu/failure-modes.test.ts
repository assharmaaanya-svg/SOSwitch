import { test } from "node:test";
import assert from "node:assert/strict";
import * as inc from "../../src/services/incidents";
import { paths } from "../../src/paths";
import { household, makeDeps, report, signed, TestDeps, Household } from "./helpers";

// failure modes found in the 15 december audit (docs/audit/2026-12-15-failure-mode-audit.md).
// the first test is a characterisation: it pins behaviour that is unsafe today, so that the fix
// proposed in the audit changes it on purpose rather than by accident

const ingest = (d: TestDeps, h: Household, over: Record<string, unknown> = {}) =>
  inc.ingestIncident(d, { uid: h.person }, signed(report(h, over), h.device.privateKey));
const incident = async (d: TestDeps, h: Household, iid: string) =>
  (await paths.incident(d.db, h.hid, iid).get()).data()!;

test("audit F5 (characterisation, unsafe today): a phone that lost its counter reuses localSeq and its new emergency is swallowed as a duplicate of an old resolved incident", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const first = await ingest(d, h, { localSeq: 1 });
  await inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: first.incidentId, outcome: "person_ok" });
  d.clock.advance(24 * 3600_000);
  d.transport.sent.length = 0;
  // a day later the database was wiped but the device id survived, so the counter starts again
  const second = await ingest(d, h, { localSeq: 1, trigger: "explicit_help", gateOutcome: "user_help" });
  assert.equal(second.duplicate, true);
  assert.equal(second.incidentId, first.incidentId);
  assert.equal((await incident(d, h, first.incidentId)).state, "resolved");
  assert.equal(d.transport.sent.length, 0, "nobody is alerted for the new emergency");
});

test("a fan-out retried after the incident was resolved sends nothing", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: iid, outcome: "person_ok" });
  d.transport.sent.length = 0;
  // the trigger is retried for days, so a late retry must not alert anyone about a closed incident
  const r = await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.deepEqual(r?.sentTo ?? [], []);
  assert.equal(d.transport.sent.length, 0);
});

test("receipts that arrive after resolution are kept but change nothing", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: iid, outcome: "person_ok" });
  const before = await incident(d, h, iid);
  await inc.receipt(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, kind: "delivered" });
  await inc.receipt(d, { uid: h.r1[0] }, { householdId: h.hid, incidentId: iid, kind: "opened" });
  const after = await incident(d, h, iid);
  assert.equal(after.state, "resolved");
  assert.equal(after.outcome, before.outcome);
  const del = (await paths.delivery(d.db, h.hid, iid, h.r1[0]).get()).data()!;
  assert.ok(del.deliveredAt, "the late receipt is still recorded for E3 style analysis");
  for (const stage of ["deliver", "ack", "all"] as const) {
    assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage, round: 0 })).raisedTo, null);
  }
});

test("a second resolve is refused as a conflict, which the phone's transport must treat as done", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: iid, outcome: "person_ok" });
  await assert.rejects(
    inc.resolve(d, { uid: h.person }, { householdId: h.hid, incidentId: iid, outcome: "help_given" }),
    (e: any) => e.code === "failed-precondition" || e.code === "aborted" || /already resolved/.test(String(e.message)),
  );
  assert.equal((await incident(d, h, iid)).outcome, "person_ok");
});
