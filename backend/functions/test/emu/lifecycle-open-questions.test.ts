import { test } from "node:test";
import assert from "node:assert/strict";
import * as inc from "../../src/services/incidents";
import { paths } from "../../src/paths";
import { household, makeDeps, report, signed, TestDeps, Household } from "./helpers";

// these pin how the lifecycle behaves today in the cases decision 0015 asks aanya to decide.
// they describe current behaviour rather than approve it, so when a proposal is accepted the
// matching test here is replaced by a regression test for the new rule, as decision 0009
// does for characterisation tests

const ingest = (d: TestDeps, h: Household, over: Record<string, unknown> = {}) =>
  inc.ingestIncident(d, { uid: h.person }, signed(report(h, over), h.device.privateKey));
const incident = async (d: TestDeps, h: Household, iid: string) => (await paths.incident(d.db, h.hid, iid).get()).data()!;
const going = (d: TestDeps, h: Household, iid: string, uid: string, eta: number) =>
  inc.respond(d, { uid }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: eta });

test("after an eta expires, a second responder who says going is only recorded as also going", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const [a, b] = h.r1;
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await going(d, h, iid, a, 5);
  d.clock.advance(5 * 60_000);
  await inc.escalate(d, { hid: h.hid, iid, stage: "eta", round: 1 });
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const r = await going(d, h, iid, b, 3);
  assert.deepEqual(r, { primary: false, joined: true, released: false });
  const i = await incident(d, h, iid);
  assert.equal(i.primaryResponder, a, "the silent original keeps the claim");
  assert.equal(d.scheduler.scheduled.filter((t) => t.stage === "eta" && t.round > 1).length, 0,
    "nobody watches the second responder's eta");
});

test("after an eta expires and its fan-out runs, nothing else ever fires for that claim", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 1, 1]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await going(d, h, iid, h.r1[0], 5);
  d.clock.advance(5 * 60_000);
  assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage: "eta", round: 1 })).raisedTo, 3);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  d.clock.advance(60 * 60_000);
  // the stale timers below include a second delivery of the eta task that already fired
  for (const stage of ["deliver", "ack", "all", "eta"] as const) {
    for (const round of [0, 1, 2]) {
      assert.equal((await inc.escalate(d, { hid: h.hid, iid, stage, round })).raisedTo, null);
    }
  }
  assert.equal((await incident(d, h, iid)).state, "claimed", "an hour later it is still claimed by someone silent");
});

test("a report three minutes into an open incident opens a second incident and a second fan-out", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const first = await ingest(d, h, { localSeq: 1 });
  await inc.fanOutIfNeeded(d, h.hid, first.incidentId);
  d.clock.advance(180_000);
  const second = await ingest(d, h, { localSeq: 2, trigger: "explicit_help", gateOutcome: "cancel_window_elapsed" });
  assert.equal(second.created, true);
  assert.notEqual(second.incidentId, first.incidentId);
  assert.equal((await incident(d, h, first.incidentId)).state, "alerting", "both are open at once");
  const out = await inc.fanOutIfNeeded(d, h.hid, second.incidentId);
  assert.ok(out!.sentTo.length > 0, "the circle is alerted again for the same person");
});
