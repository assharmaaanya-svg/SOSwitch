import { test } from "node:test";
import assert from "node:assert/strict";
import { FcmTransport, LogOnlyTransport, RecordingTransport } from "../../src/transport";

test("FCM transport sends DATA-ONLY, high priority, with a TTL, and maps per-token results", async () => {
  let sent: any = null;
  const fake = {
    sendEachForMulticast: async (m: any) => {
      sent = m;
      return { responses: [
        { success: true, messageId: "projects/x/messages/1" },
        { success: false, error: { code: "messaging/registration-token-not-registered" } },
        { success: false, error: { code: "messaging/internal-error" } },
      ] };
    },
  };
  const t = new FcmTransport(fake as any);
  const r = await t.send({ tokens: ["a", "b", "c"], data: { kind: "incident_alert" }, ttlMs: 900000 });
  assert.equal(sent.android.priority, "high");
  assert.equal(sent.android.ttl, 900000);
  assert.equal(sent.notification, undefined, "a notification block would bypass onMessageReceived");
  assert.deepEqual(r.map((x) => [x.accepted, !!x.tokenDead]), [[true, false], [false, true], [false, false]]);
});

test("FCM transport sends nothing for zero tokens", async () => {
  const t = new FcmTransport({ sendEachForMulticast: async () => { throw new Error("must not be called"); } } as any);
  assert.deepEqual(await t.send({ tokens: [], data: {}, ttlMs: 1 }), []);
});

test("the log-only (emulator) transport never reports acceptance", async () => {
  const r = await new LogOnlyTransport(() => {}).send({ tokens: ["a"], data: { kind: "x" }, ttlMs: 1 });
  assert.equal(r[0].accepted, false);
});

test("the recording transport can script rejection, dead tokens and outages", async () => {
  const t = new RecordingTransport();
  t.outcomes.set("bad", "reject").set("gone", "dead");
  const r = await t.send({ tokens: ["ok", "bad", "gone"], data: { kind: "k" }, ttlMs: 1 });
  assert.deepEqual(r.map((x) => x.accepted), [true, false, false]);
  t.outcomes.set("down", "throw");
  await assert.rejects(t.send({ tokens: ["down"], data: {}, ttlMs: 1 }), /outage/);
});
