import { test } from "node:test";
import assert from "node:assert/strict";
import * as inc from "../../src/services/incidents";
import { paths } from "../../src/paths";
import { household, makeDeps, report, signed, TestDeps, Household } from "./helpers";

// these tests cover the gap between fcm accepting a message and the backend recording that
// it did. fcm has no idempotency key, so the backend cannot guarantee exactly one push.
// what it can guarantee is that a retry never alerts anyone who was already reached in the
// same fan-out, that an ambiguous resend reuses the same message id so the phone can drop
// it, and that every ambiguous resend is counted rather than hidden

const ingest = (d: TestDeps, h: Household) =>
  inc.ingestIncident(d, { uid: h.person }, signed(report(h), h.device.privateKey));
const delivery = async (d: TestDeps, h: Household, iid: string, uid: string) =>
  (await paths.delivery(d.db, h.hid, iid, uid).get()).data()!;
const tokenOf = (uid: string) => `fake-token-${uid}-000000`;
const alertsTo = (d: TestDeps, uid: string) =>
  d.transport.ofKind("incident_alert").filter((p) => p.tokens.includes(tokenOf(uid)));

// makes the next transaction after a send fail, as if the function crashed between fcm
// accepting the message and the backend writing down that it did
function crashAfterNextSend(d: TestDeps) {
  const send = d.transport.send.bind(d.transport);
  const run = d.db.runTransaction.bind(d.db);
  let armed = false;
  d.transport.send = async (p) => {
    const r = await send(p);
    armed = true;
    return r;
  };
  (d.db as unknown as { runTransaction: unknown }).runTransaction = (fn: never, opts?: never) => {
    if (armed) {
      armed = false;
      d.transport.send = send;
      (d.db as unknown as { runTransaction: unknown }).runTransaction = run;
      return Promise.reject(new Error("simulated crash before recording"));
    }
    return run(fn, opts);
  };
}

test("every alert carries a message id that is stable for one member within one fan-out", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const [a, b] = h.r1;
  const ma = alertsTo(d, a)[0].data.mid;
  const mb = alertsTo(d, b)[0].data.mid;
  assert.match(ma, /^m_[0-9a-f]{32}$/);
  assert.notEqual(ma, mb, "each member gets their own id");
  assert.equal((await delivery(d, h, iid, a)).lastMessageId, ma);
});

test("fcm accepted but the response was lost: the retry reuses the message id and counts the resend as ambiguous", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const [a, b] = h.r1;
  const { incidentId: iid } = await ingest(d, h);
  d.transport.outcomes.set(tokenOf(a), "accept-then-throw");
  await assert.rejects(inc.fanOutIfNeeded(d, h.hid, iid), /lost response/);
  d.transport.outcomes.clear();
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const toA = alertsTo(d, a);
  assert.equal(toA.length, 2, "fcm has no idempotency key, so the phone may receive it twice");
  assert.equal(toA[0].data.mid, toA[1].data.mid, "the resend carries the same id so the phone can drop it");
  assert.equal(alertsTo(d, b).length, 1, "nobody already reached is sent the alert again");
  const da = await delivery(d, h, iid, a);
  assert.equal(da.ambiguousResends, 1);
  assert.equal(da.dispatchCount, 2);
  assert.ok(da.fcmAcceptedAt, "the second attempt's acceptance is recorded");
  assert.equal(da.pendingMessageId, null, "nothing is left pending once the outcome is known");
});

test("crash after fcm accepted and before the backend recorded it: the retry is recognised as an ambiguous resend", async () => {
  const d = makeDeps();
  const h = await household(d, [1, 0, 0]);
  const { incidentId: iid } = await ingest(d, h);
  crashAfterNextSend(d);
  await assert.rejects(inc.fanOutIfNeeded(d, h.hid, iid), /crash before recording/);
  // the crash hits whichever member was sent first, and the others were never reached
  const a = [h.admin, h.r1[0]].find((u) => d.transport.sent[0].tokens.includes(tokenOf(u)))!;
  const other = a === h.admin ? h.r1[0] : h.admin;
  const pending = await delivery(d, h, iid, a);
  assert.ok(pending.pendingMessageId, "the intent to send was written before sending");
  assert.equal(pending.fcmAcceptedAt ?? null, null, "acceptance was never recorded");
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const toA = alertsTo(d, a);
  assert.equal(toA.length, 2);
  assert.equal(toA[0].data.mid, toA[1].data.mid);
  assert.equal((await delivery(d, h, iid, a)).ambiguousResends, 1);
  assert.equal(alertsTo(d, other).length, 1, "the member the crash stopped us reaching is sent once");
  assert.equal((await delivery(d, h, iid, other)).ambiguousResends, 0);
  assert.equal((await paths.incident(d.db, h.hid, iid).get()).data()!.fanOutDoneSeq, 1);
});

test("a retried release fan-out re-sends only to the member it missed", async () => {
  const d = makeDeps();
  const h = await household(d, [3, 0, 0]);
  const [a, b, c] = h.r1;
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  await inc.respond(d, { uid: a }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 5 });
  await inc.release(d, { uid: a }, { householdId: h.hid, incidentId: iid });
  d.transport.sent.length = 0;
  d.transport.outcomes.set(tokenOf(c), "throw");
  await assert.rejects(inc.fanOutIfNeeded(d, h.hid, iid), /outage/);
  d.transport.outcomes.clear();
  const out = await inc.fanOutIfNeeded(d, h.hid, iid);
  assert.deepEqual(out!.sentTo, [c], "b and the admin already have the release alert");
  assert.equal(alertsTo(d, b).length, 1);
  assert.equal(alertsTo(d, c).length, 1, "the outage attempt never reached fcm, so c has one copy");
});

test("a new fan-out round gets a new message id, so a real re-escalation is never dropped as a duplicate", async () => {
  const d = makeDeps();
  const h = await household(d, [2, 0, 0]);
  const [a, b] = h.r1;
  const { incidentId: iid } = await ingest(d, h);
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const first = alertsTo(d, b)[0].data.mid;
  await inc.respond(d, { uid: a }, { householdId: h.hid, incidentId: iid, response: "going", etaMinutes: 5 });
  await inc.release(d, { uid: a }, { householdId: h.hid, incidentId: iid });
  await inc.fanOutIfNeeded(d, h.hid, iid);
  const second = alertsTo(d, b)[1].data.mid;
  assert.notEqual(first, second);
});
