import { Timestamp } from "firebase-admin/firestore";
import type { Caller, Deps } from "../deps";
import { paths } from "../paths";
import { conflict, invalid, notFound } from "../errors";
import { requireCaller, requireMember } from "../authz";
import { bool, id, int, obj, oneOf, str } from "../validate";
import { tokensOf } from "../notify";

// E3 sends 50 high priority pushes to a responder phone in doze, with targets of a median
// of at most 5 s, a p90 of at most 15 s and nothing lost. these are targets, and nothing is
// measured until it runs on real phones
//
// latency never trusts the phone's wall clock. the server stamps the dispatch and the
// arrival of the receipt on one clock, and the phone reports how long it held the message on
// its own elapsed clock, so no subtraction mixes clocks. e3-protocol.md section 4 explains
// why the result is an upper bound. trials only run in demo households and say [TEST]
const trialRef = (deps: Deps, hid: string, trialId: string) =>
  paths.household(deps.db, hid).collection("e3Trials").doc(trialId);

// called by the e3 driver on the server and never by a client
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
  // written before sending so a trial whose send crashes still exists and counts as lost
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

// only the trial's target can file a receipt. the first one is kept and later ones are only
// counted
export async function trialReceipt(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", [
    "householdId", "trialId", "receivedElapsedMs", "postedElapsedMs", "uploadElapsedMs",
    "receivedWallMs", "notificationPosted", "appState", "deviceIdle", "powerSave",
    "holdUnknown", "receivedBootCount", "uploadBootCount",
  ]);
  const hid = id(o.householdId, "householdId");
  const trialId = id(o.trialId, "trialId");
  await requireMember(deps, hid, uid);
  const big = 1e13;
  const receivedElapsedMs = int(o.receivedElapsedMs, "receivedElapsedMs", 0, big);
  // the phone sends no hold time when the two readings may come from different boots, and
  // says why, so the analysis can fall back to a bound that does not need it
  const holdUnknown = o.holdUnknown === undefined || o.holdUnknown === null
    ? null : oneOf(o.holdUnknown, "holdUnknown", ["reboot", "boot_unknown", "clock_backwards"] as const);
  const optInt = (k: string) => (o[k] === undefined || o[k] === null ? null : int(o[k], k, 0, 1e9));
  const receivedBootCount = optInt("receivedBootCount");
  const uploadBootCount = optInt("uploadBootCount");
  const uploadElapsedMs = o.uploadElapsedMs === undefined || o.uploadElapsedMs === null
    ? null : int(o.uploadElapsedMs, "uploadElapsedMs", receivedElapsedMs, big);
  if ((uploadElapsedMs === null) === (holdUnknown === null)) {
    throw invalid("Send uploadElapsedMs, or holdUnknown with a reason, but not both.");
  }
  if (uploadElapsedMs !== null && receivedBootCount !== null && uploadBootCount !== null &&
      receivedBootCount !== uploadBootCount) {
    throw invalid("A hold time cannot span a reboot.");
  }
  const postedElapsedMs = o.postedElapsedMs === null || o.postedElapsedMs === undefined
    ? null : int(o.postedElapsedMs, "postedElapsedMs", 0, big);
  const optBool = (k: string) => (o[k] === null || o[k] === undefined ? null : bool(o[k], k));
  const rec = {
    serverReceivedAtMs: deps.clock.nowMs(),
    receivedElapsedMs, uploadElapsedMs, postedElapsedMs,
    holdMs: uploadElapsedMs === null ? null : uploadElapsedMs - receivedElapsedMs,
    holdUnknown, receivedBootCount, uploadBootCount,
    receivedWallMs: o.receivedWallMs === undefined || o.receivedWallMs === null ? null : int(o.receivedWallMs, "receivedWallMs", 0, big),
    notificationPosted: bool(o.notificationPosted, "notificationPosted"),
    appState: o.appState === undefined ? null : str(o.appState, "appState", 20),
    // unknown stays null and never becomes false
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

// a cristian clock offset probe for the secondary estimate only. the phone notes its wall
// time before and after the call, and the offset is serverMs minus their midpoint with an
// uncertainty of half the round trip. the primary measure does not use it
export async function timeSync(deps: Deps, caller: Caller | undefined) {
  requireCaller(caller);
  return { serverMs: deps.clock.nowMs() };
}
