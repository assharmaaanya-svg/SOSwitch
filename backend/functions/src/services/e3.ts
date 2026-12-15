import { Timestamp } from "firebase-admin/firestore";
import type { Caller, Deps } from "../deps";
import { paths } from "../paths";
import { conflict, notFound } from "../errors";
import { requireCaller, requireMember } from "../authz";
import { bool, id, int, obj, str } from "../validate";
import { tokensOf } from "../notify";

/**
 * E3: notification delivery to a responder phone in Doze (XVII). Target: 50 high-priority
 * pushes, median <= 5 s, P90 <= 15 s, zero lost. These are TARGETS; nothing here measures
 * anything until it is run on physical phones (docs/experiments/e3-protocol.md).
 *
 * Latency is measured without trusting the phone's clock. The server stamps dispatch and
 * the arrival of the phone's receipt, both on ONE clock; the phone reports how long it
 * held the message before uploading the receipt, measured on ITS one clock
 * (elapsedRealtime, which keeps counting in deep sleep). Neither subtraction mixes clocks.
 * See e3-protocol.md section 4 for why the result is an upper bound.
 *
 * Trials run only in demo households, and every trial notification says [TEST].
 */
const trialRef = (deps: Deps, hid: string, trialId: string) =>
  paths.household(deps.db, hid).collection("e3Trials").doc(trialId);

/** Called by the E3 driver (server side, never a client). */
export async function sendTrial(
  deps: Deps, args: { hid: string; targetUid: string; runId: string; index: number },
): Promise<{ trialId: string; tokens: number; accepted: number; errorCodes: string[] }> {
  const h = (await paths.household(deps.db, args.hid).get()).data();
  if (!h) throw notFound("Household");
  if (h.demoMode !== true) throw conflict("E3 trials run only in demo households.");
  await requireMember(deps, args.hid, args.targetUid, ["responder", "admin"]);
  const trialId = `${id(args.runId, "runId")}-${String(args.index).padStart(3, "0")}`;
  const ref = trialRef(deps, args.hid, trialId);
  if ((await ref.get()).exists) throw conflict(`Trial ${trialId} already exists; trials are never re-sent under the same ID.`);
  const tokens = await tokensOf(deps, args.hid, args.targetUid);
  const dispatchedAtMs = deps.clock.nowMs();
  // Written BEFORE sending, so a trial whose send crashes still exists and is counted lost.
  await ref.set({
    runId: args.runId, index: args.index, targetUid: args.targetUid,
    dispatchedAt: Timestamp.fromMillis(dispatchedAtMs), dispatchedAtMs, tokens: tokens.length,
    fcm: null, receipt: null, duplicateReceipts: 0,
  });
  let accepted = 0;
  let errorCodes: string[] = [];
  let transportError: string | null = null;
  try {
    const results = await deps.transport.send({
      tokens, ttlMs: deps.config.alertTtlMs,
      data: {
        schema: "push/1", kind: "e3_trial", hid: args.hid, trialId, sentAtMs: String(dispatchedAtMs),
        title: "[TEST] SOSwitch delivery test", body: `[TEST] Delivery test ${args.index}. No action needed.`,
      },
    });
    accepted = results.filter((r) => r.accepted).length;
    errorCodes = [...new Set(results.filter((r) => !r.accepted && r.errorCode).map((r) => r.errorCode!))];
  } catch (e) {
    transportError = String(e).slice(0, 200);
  }
  await ref.update({
    fcm: { accepted, rejected: tokens.length - accepted, errorCodes, transport: deps.transport.name, transportError,
      returnedAtMs: deps.clock.nowMs() },
  });
  return { trialId, tokens: tokens.length, accepted, errorCodes };
}

/**
 * The responder phone's receipt for one trial. Only the trial's target can file it. The
 * first receipt is kept; later ones are counted, never overwrite it.
 */
export async function trialReceipt(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", [
    "householdId", "trialId", "receivedElapsedMs", "postedElapsedMs", "uploadElapsedMs",
    "receivedWallMs", "notificationPosted", "appState", "deviceIdle", "powerSave",
  ]);
  const hid = id(o.householdId, "householdId");
  const trialId = id(o.trialId, "trialId");
  await requireMember(deps, hid, uid);
  const big = 1e13;
  const receivedElapsedMs = int(o.receivedElapsedMs, "receivedElapsedMs", 0, big);
  const uploadElapsedMs = int(o.uploadElapsedMs, "uploadElapsedMs", receivedElapsedMs, big);
  const postedElapsedMs = o.postedElapsedMs === null || o.postedElapsedMs === undefined
    ? null : int(o.postedElapsedMs, "postedElapsedMs", receivedElapsedMs, big);
  const optBool = (k: string) => (o[k] === null || o[k] === undefined ? null : bool(o[k], k));
  const rec = {
    serverReceivedAtMs: deps.clock.nowMs(),
    receivedElapsedMs, uploadElapsedMs, postedElapsedMs,
    holdMs: uploadElapsedMs - receivedElapsedMs,
    receivedWallMs: o.receivedWallMs === undefined || o.receivedWallMs === null ? null : int(o.receivedWallMs, "receivedWallMs", 0, big),
    notificationPosted: bool(o.notificationPosted, "notificationPosted"),
    appState: o.appState === undefined ? null : str(o.appState, "appState", 20),
    // Unknown is null, never false (same rule as the heartbeat schema).
    deviceIdle: optBool("deviceIdle"), powerSave: optBool("powerSave"),
  };
  const ref = trialRef(deps, hid, trialId);
  return deps.db.runTransaction(async (tx) => {
    const t = (await tx.get(ref)).data();
    if (!t || t.targetUid !== uid) throw notFound("Trial");
    if (t.receipt) {
      tx.update(ref, { duplicateReceipts: (t.duplicateReceipts ?? 0) + 1 });
      return { recorded: false };
    }
    tx.update(ref, { receipt: rec });
    return { recorded: true };
  });
}

/**
 * Clock-offset probe (Cristian's method), for the SECONDARY latency estimate only. The
 * phone notes its wall time before (t0) and after (t3) this call; the offset of its
 * clock from the server's is estimated as serverMs - (t0 + t3) / 2, uncertain by
 * +/- (t3 - t0) / 2. The primary E3 measure does not depend on it.
 */
export async function timeSync(deps: Deps, caller: Caller | undefined) {
  requireCaller(caller);
  return { serverMs: deps.clock.nowMs() };
}
