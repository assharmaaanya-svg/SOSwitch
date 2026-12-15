import { FieldValue, Timestamp, Transaction, DocumentData } from "firebase-admin/firestore";
import type { Caller, Deps } from "../deps";
import {
  EscalationStage, GateOutcome, OPEN_STATES, RECEIPT_FIELD, RECEIPT_KINDS, RESOLUTION_OUTCOMES,
  RESPONSES, Trigger, IncidentState,
} from "../model";
import { LIMITS } from "../config";
import { paths } from "../paths";
import { conflict, denied, invalid, notFound, tooMany } from "../errors";
import { listMembers, Membership, protectedPerson, requireCaller, requireMember } from "../authz";
import { id, incidentReport, int, obj, oneOf } from "../validate";
import { alertMessageId, incidentId } from "../ids";
import { householdText, label, pushToMembers } from "../notify";
import { verifiedDevice } from "./devices";
import { msOf, nowTs } from "../util";
import type { EscalationTask } from "../scheduler";

// the incident lifecycle from X.2 X.3 and XII.3
//
//   alerting --claim--> claimed --arrived--> arrived --resolve--> resolved
//      ^                   |
//      +-----release-------+          (any open state) --resolve--> resolved
//
// the backend never decides that someone needs help. it only acts on a report saying the
// phone's verification gate already ended in an alert, and checks that the trigger and the
// gate exit are consistent, although it cannot prove the gate ran
//
// being dispatched never counts as success, so the escalation timers wait for a device
// receipt and a claim as X.2 requires

const GATE_FOR: Record<Trigger, readonly GateOutcome[]> = {
  explicit_help: ["user_help", "cancel_window_elapsed"],
  checkin_timeout: ["checkin_timeout", "user_help"],
  alarm: ["checkin_timeout", "user_help"],
  inactivity: ["checkin_timeout", "user_help"],
};

const incRef = (deps: Deps, hid: string, iid: string) => paths.incident(deps.db, hid, iid);

// timeline entries are numbered so their order never depends on a clock
function timeline(
  tx: Transaction, deps: Deps, hid: string, iid: string, seq: number,
  ev: { type: string; by: string; detail?: Record<string, unknown> },
) {
  tx.set(paths.timeline(deps.db, hid, iid).doc(String(seq).padStart(6, "0")),
    { ...ev, seq, at: nowTs(deps) });
}

// ingestion

export interface IngestResult {
  incidentId: string;
  created: boolean;
  merged: boolean;
  duplicate: boolean;
}

export async function ingestIncident(deps: Deps, caller: Caller | undefined, raw: unknown): Promise<IngestResult> {
  const v = await verifiedDevice(deps, caller, raw, incidentReport);
  const r = v.payload;
  if (!GATE_FOR[r.trigger].includes(r.gateOutcome)) {
    throw invalid(`gateOutcome ${r.gateOutcome} cannot follow trigger ${r.trigger}.`);
  }
  const household = (await paths.household(deps.db, v.hid).get()).data()!;
  if (household.demoMode !== r.demoMode) {
    throw conflict("Report demoMode does not match the household's mode.");
  }
  const key = incidentId(v.did, r.localSeq);
  const nowMs = deps.clock.nowMs();
  const now = Timestamp.fromMillis(nowMs);
  // evidence time is rebuilt from its age at upload on the server clock, and the phone's own
  // wall time is only kept as metadata as XII.4 asks
  const evidence = r.evidence.map((e) => ({
    type: e.type, group: e.group, score: e.score, at: Timestamp.fromMillis(nowMs - Math.round(e.ageSec * 1000)),
  }));

  const result = await deps.db.runTransaction<IngestResult>(async (tx) => {
    const keyRef = paths.incidentKey(deps.db, v.hid, key);
    const keySnap = await tx.get(keyRef);
    if (keySnap.exists) {
      const k = keySnap.data()!;
      return { incidentId: k.incidentId, created: false, merged: !!k.merged, duplicate: true };
    }
    const devRef = paths.device(deps.db, v.hid, v.did);
    const dev = (await tx.get(devRef)).data()!;
    const recent = await tx.get(paths.incidents(deps.db, v.hid)
      .where("openedAt", ">=", Timestamp.fromMillis(nowMs - deps.config.mergeWindowMs)));
    const open = recent.docs
      .filter((d) => OPEN_STATES.includes(d.data().state))
      .sort((a, b) => a.data().openedAt.toMillis() - b.data().openedAt.toMillis())[0];

    if (open) {
      // XII.3 merges reports so one household gets one incident and one fan-out
      const inc = open.data();
      const room = Math.max(0, LIMITS.maxEvidencePerIncident - inc.evidenceSummary.length);
      const sources: string[] = inc.sourceDevices.includes(v.did) ||
        inc.sourceDevices.length >= LIMITS.maxSourceDevicesPerIncident
        ? inc.sourceDevices : [...inc.sourceDevices, v.did];
      tx.update(open.ref, {
        sourceDevices: sources,
        triggers: FieldValue.arrayUnion(r.trigger),
        evidenceSummary: [...inc.evidenceSummary, ...evidence.slice(0, room)],
        evidenceDropped: (inc.evidenceDropped ?? 0) + Math.max(0, evidence.length - room),
        reportCount: inc.reportCount + 1,
        timelineSeq: inc.timelineSeq + 1,
        updatedAt: now,
      });
      timeline(tx, deps, v.hid, open.id, inc.timelineSeq + 1, {
        type: "report_merged", by: `device:${v.did}`, detail: { reportId: key, trigger: r.trigger },
      });
      tx.set(keyRef, { incidentId: open.id, merged: true, at: now });
      return { incidentId: open.id, created: false, merged: true, duplicate: false };
    }

    // only new incidents are rate limited, never a retry of an existing report
    const rate = dev.incidentRate ?? { windowStartMs: 0, count: 0 };
    const inWindow = nowMs - rate.windowStartMs < deps.config.incidentRateWindowMs;
    if (inWindow && rate.count >= deps.config.incidentRateLimit) {
      throw tooMany("Too many incident reports from this device.");
    }
    tx.update(devRef, {
      incidentRate: inWindow ? { ...rate, count: rate.count + 1 } : { windowStartMs: nowMs, count: 1 },
    });
    tx.set(incRef(deps, v.hid, key), {
      idemKey: key, openedAt: now, updatedAt: now,
      trigger: r.trigger, triggers: [r.trigger], gateOutcome: r.gateOutcome,
      sourceDevices: [v.did], evidenceSummary: evidence, evidenceDropped: 0, reportCount: 1,
      detectedAtDevice: r.detectedAtDevice, engineVersion: r.engineVersion, modelVersions: r.modelVersions,
      demoMode: r.demoMode,
      state: "alerting" as IncidentState, tier: 1,
      primaryResponder: null, eta: null, etaDeadline: null, claimedAt: null, claimVersion: 0,
      arrivedAt: null, resolvedAt: null, resolvedBy: null, outcome: null,
      escalationRound: 0, escalationScheduled: false,
      fanOutSeq: 1, fanOutDoneSeq: 0, fanOutReason: "opened", lastReleasedBy: null,
      timelineSeq: 1,
    });
    timeline(tx, deps, v.hid, key, 1, {
      type: "opened", by: `device:${v.did}`, detail: { trigger: r.trigger, gateOutcome: r.gateOutcome },
    });
    tx.set(keyRef, { incidentId: key, merged: false, at: now });
    return { incidentId: key, created: true, merged: false, duplicate: false };
  });

  if (!result.merged) await ensureEscalationScheduled(deps, v.hid, result.incidentId);
  return result;
}

// schedules the three X.2 timers once per round after the creating transaction commits. if
// this fails the phone's retry finds the incident unscheduled and schedules it then
export async function ensureEscalationScheduled(deps: Deps, hid: string, iid: string): Promise<void> {
  const ref = incRef(deps, hid, iid);
  const inc = (await ref.get()).data();
  if (!inc || inc.escalationScheduled || !OPEN_STATES.includes(inc.state)) return;
  await scheduleRound(deps, hid, iid, inc.escalationRound);
  await ref.update({ escalationScheduled: true });
}

async function scheduleRound(deps: Deps, hid: string, iid: string, round: number): Promise<void> {
  const c = deps.config;
  const stages: Array<[EscalationStage, number]> = [["deliver", c.tDeliverMs], ["ack", c.tAckMs], ["all", c.tAllMs]];
  for (const [stage, delay] of stages) await deps.scheduler.schedule({ hid, iid, stage, round }, delay);
}

// fan-out

function alertText(reason: string, person: string, primaryName: string | null): string {
  switch (reason) {
    case "released": return `${person} may still need help. The person who was going can no longer come.`;
    case "eta_expired": return `${person} may still need help. ${primaryName ?? "The person going"} has not confirmed arriving yet.`;
    default: return `${person} may need help.`;
  }
}

// sends whatever the incident is owed whenever fanOutSeq rises above fanOutDoneSeq, which
// happens on creation, a tier raise, a release or an eta expiry
//
// a new incident or tier raise goes to eligible members not yet alerted, while a release or
// eta expiry goes to everyone eligible again apart from whoever released. two racing runs can
// send someone the same alert twice, which is accepted because a lease that silently drops an
// alert would be worse
export async function fanOutIfNeeded(deps: Deps, hid: string, iid: string): Promise<{ sentTo: string[] } | null> {
  const ref = incRef(deps, hid, iid);
  const inc = (await ref.get()).data();
  if (!inc || inc.fanOutSeq <= inc.fanOutDoneSeq) return null;
  const seq: number = inc.fanOutSeq;
  let sentTo: string[] = [];
  if (inc.state !== "resolved") {
    const members = await listMembers(deps, hid);
    const deliveries = new Map((await paths.deliveries(deps.db, hid, iid).get()).docs.map((d) => [d.id, d.data()]));
    const eligible = members.filter((m) =>
      (m.role === "responder" || m.role === "admin") && m.tier !== null && m.tier <= inc.tier &&
      deliveries.get(m.uid)?.response !== "cannot");
    const reason: string = inc.fanOutReason;
    const fresh = reason === "opened" || reason === "tier_raised";
    // only a completed attempt counts as alerted, so a retry after a transport outage or a
    // crash reaches exactly the members who were missed. the outage test found that counting
    // any delivery record skipped them for good, and a pending intent with no result is not
    // a completed attempt
    const settled = (d: DocumentData | undefined) =>
      !!d && !!d.fcmLast && d.fcmLast.transportFailed !== true && !d.pendingMessageId;
    const midOf = (uid: string) => alertMessageId(hid, iid, seq, uid);
    // within one round a member already settled for this round's id is never sent it again.
    // the release test found that a retried release fan-out re-alerted everyone
    const doneThisRound = (uid: string) => {
      const d = deliveries.get(uid);
      return settled(d) && d!.lastMessageId === midOf(uid);
    };
    const targets = eligible.filter((m) => !doneThisRound(m.uid) && (
      fresh ? !settled(deliveries.get(m.uid))
        : m.uid !== inc.lastReleasedBy && !(reason === "eta_expired" && m.uid === inc.primaryResponder)));
    const t = await householdText(deps, hid, members);
    const primaryName = members.find((m) => m.uid === inc.primaryResponder)?.displayName ?? null;
    const tierOf = new Map(members.map((m) => [m.uid, m.tier]));
    sentTo = targets.map((m) => m.uid);
    await pushToMembers(deps, hid, sentTo, "incident_alert",
      { title: label(t, "SOSwitch alert"), body: label(t, alertText(reason, t.personName, primaryName)), iid,
        extra: { reason } },
      { iid, tierOf: (u) => tierOf.get(u) ?? null, messageIdOf: midOf });
  }
  await deps.db.runTransaction(async (tx) => {
    const cur = (await tx.get(ref)).data()!;
    if (cur.fanOutDoneSeq < seq) tx.update(ref, { fanOutDoneSeq: seq });
  });
  return { sentTo };
}

// escalation

function reachedDevice(d: DocumentData | undefined): boolean {
  return !!d && !!(d.deliveredAt || d.notificationPostedAt || d.openedAt || d.respondedAt);
}

// a timer can fire twice, late, or after the incident moved on, so it reads the incident
// again and acts only if the condition still holds in the current round
export async function escalate(deps: Deps, task: EscalationTask): Promise<{ raisedTo: number | null }> {
  const ref = incRef(deps, task.hid, task.iid);
  const tier1 = new Set((await listMembers(deps, task.hid)).filter((m) => m.tier === 1).map((m) => m.uid));
  const dels = await paths.deliveries(deps.db, task.hid, task.iid).get();
  const tier1Reached = dels.docs.some((d) => tier1.has(d.id) && reachedDevice(d.data()));

  return deps.db.runTransaction(async (tx) => {
    const inc = (await tx.get(ref)).data();
    if (!inc || inc.state === "resolved") return { raisedTo: null };
    let target: number | null = null;
    let reason = "tier_raised";
    if (task.stage === "eta") {
      // a second delivery of the same eta task must not alert the whole circle again, which
      // the open questions test found it did, so expiry is recorded once per claim version
      if (task.round === inc.claimVersion && inc.state === "claimed" &&
          inc.etaExpiredForClaim !== inc.claimVersion &&
          (msOf(inc.etaDeadline) ?? Infinity) <= deps.clock.nowMs()) {
        target = 3;
        reason = "eta_expired";
      }
    } else if (task.round === inc.escalationRound && inc.state === "alerting") {
      if (task.stage === "deliver" && !tier1Reached) target = 2;
      if (task.stage === "ack") target = 2;
      if (task.stage === "all") target = 3;
    }
    if (target === null || (reason === "tier_raised" && inc.tier >= target)) return { raisedTo: null };
    tx.update(ref, {
      tier: Math.max(inc.tier, target), fanOutSeq: inc.fanOutSeq + 1, fanOutReason: reason,
      timelineSeq: inc.timelineSeq + 1, updatedAt: nowTs(deps),
      ...(reason === "eta_expired" ? { etaExpiredAt: nowTs(deps), etaExpiredForClaim: inc.claimVersion } : {}),
    });
    timeline(tx, deps, task.hid, task.iid, inc.timelineSeq + 1, {
      type: reason === "eta_expired" ? "eta_expired" : "escalated", by: "server",
      detail: { stage: task.stage, fromTier: inc.tier, toTier: Math.max(inc.tier, target) },
    });
    return { raisedTo: Math.max(inc.tier, target) };
  });
}

// responder actions

function common(raw: unknown, extra: string[]) {
  const o = obj(raw, "request", ["householdId", "incidentId", ...extra]);
  return { o, hid: id(o.householdId, "householdId"), iid: id(o.incidentId, "incidentId") };
}

// a member can only record receipts on their own delivery record for an alert that was
// really sent to them. the first report of each kind wins, and receipts may arrive in any
// order or after resolution and are kept as sent, so opened never fills in delivered
export async function receipt(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const { o, hid, iid } = common(raw, ["kind", "deviceTimeMs"]);
  const kind = oneOf(o.kind, "kind", RECEIPT_KINDS);
  const deviceTimeMs = o.deviceTimeMs === undefined ? null : int(o.deviceTimeMs, "deviceTimeMs", 0, 1e14);
  await requireMember(deps, hid, uid, ["responder", "admin"]);
  const ref = paths.delivery(deps.db, hid, iid, uid);
  const field = RECEIPT_FIELD[kind];
  return deps.db.runTransaction(async (tx) => {
    const d = (await tx.get(ref)).data();
    if (!d) throw notFound("Alert for this member");
    if (d[field]) return { recorded: false };
    const inc = (await tx.get(incRef(deps, hid, iid))).data();
    tx.update(ref, {
      [field]: nowTs(deps),
      [`deviceTimes.${kind}`]: deviceTimeMs,
      ...(inc?.state === "resolved" ? { [`afterResolution.${kind}`]: true } : {}),
    });
    return { recorded: true };
  });
}

interface RespondOutcome {
  newClaim: boolean;
  joined: boolean;
  released: boolean;
  me: Membership;
  eta: number | null;
  claimVersion: number;
}

// the claim runs in a transaction so when several responders answer at once exactly one
// becomes primary and the rest are recorded as also going. the protected person is only told
// someone is coming after a real claim, as X.4 requires
export async function respond(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const { o, hid, iid } = common(raw, ["response", "etaMinutes"]);
  const response = oneOf(o.response, "response", RESPONSES);
  const eta = response === "going" ? int(o.etaMinutes, "etaMinutes", 0, deps.config.maxEtaMinutes) : null;
  if (response === "cannot" && o.etaMinutes !== undefined) throw invalid("etaMinutes only goes with going.");
  const me = await requireMember(deps, hid, uid, ["responder", "admin"]);
  const ref = incRef(deps, hid, iid);
  const delRef = paths.delivery(deps.db, hid, iid, uid);

  const out = await deps.db.runTransaction<RespondOutcome>(async (tx) => {
    const inc = (await tx.get(ref)).data();
    if (!inc) throw notFound("Incident");
    if (inc.state === "resolved") throw conflict("This incident is already resolved.");
    const del = (await tx.get(delRef)).data();
    const nowMs = deps.clock.nowMs();
    const now = Timestamp.fromMillis(nowMs);
    const res: RespondOutcome = { newClaim: false, joined: false, released: false, me, eta, claimVersion: inc.claimVersion };
    const upd: Record<string, unknown> = { updatedAt: now, timelineSeq: inc.timelineSeq + 1 };
    let ev = "";
    if (response === "going") {
      if (inc.primaryResponder === uid) {
        upd.eta = eta;
        upd.etaDeadline = Timestamp.fromMillis(nowMs + eta! * 60_000);
        upd.claimVersion = inc.claimVersion + 1;
        res.claimVersion = inc.claimVersion + 1;
        ev = "eta_updated";
        res.newClaim = true;
      } else if (inc.primaryResponder === null) {
        Object.assign(upd, {
          state: "claimed", primaryResponder: uid, eta, claimedAt: now,
          etaDeadline: Timestamp.fromMillis(nowMs + eta! * 60_000), claimVersion: inc.claimVersion + 1,
        });
        res.claimVersion = inc.claimVersion + 1;
        res.newClaim = true;
        ev = "claimed";
      } else {
        res.joined = true;
        ev = "also_going";
      }
    } else if (inc.primaryResponder === uid) {
      Object.assign(upd, releaseFields(inc, uid));
      res.released = true;
      ev = "released";
    } else {
      ev = "cannot";
    }
    tx.update(ref, upd);
    tx.set(delRef, {
      uid, tier: del?.tier ?? me.tier, dispatchedAt: del?.dispatchedAt ?? null,
      response, respondedAt: now, eta,
      ...(del ? {} : { joinedWithoutDispatch: true }),
    }, { merge: true });
    timeline(tx, deps, hid, iid, inc.timelineSeq + 1, { type: ev, by: `uid:${uid}`, detail: { eta } });
    return res;
  });

  await afterResponse(deps, hid, iid, out);
  return { primary: out.newClaim, joined: out.joined, released: out.released };
}

function releaseFields(inc: DocumentData, uid: string): Record<string, unknown> {
  return {
    state: "alerting", primaryResponder: null, eta: null, etaDeadline: null, claimedAt: null,
    lastReleasedBy: uid, escalationRound: inc.escalationRound + 1, escalationScheduled: false,
    fanOutSeq: inc.fanOutSeq + 1, fanOutReason: "released",
  };
}

async function afterResponse(deps: Deps, hid: string, iid: string, out: RespondOutcome): Promise<void> {
  if (out.released) {
    await ensureEscalationScheduled(deps, hid, iid);
    return;
  }
  if (!out.newClaim && !out.joined) return;
  const members = await listMembers(deps, hid);
  const t = await householdText(deps, hid, members);
  const person = protectedPerson(members);
  if (out.newClaim) {
    await deps.scheduler.schedule({ hid, iid, stage: "eta", round: out.claimVersion }, out.eta! * 60_000);
    if (person) {
      await pushToMembers(deps, hid, [person.uid], "help_status", {
        title: label(t, "SOSwitch"), body: label(t, `${out.me.displayName} is going (ETA ${out.eta} min).`), iid,
      });
    }
  }
  const dels = (await paths.deliveries(deps.db, hid, iid).get()).docs
    .map((d) => d.id).filter((u) => u !== out.me.uid);
  await pushToMembers(deps, hid, dels, "incident_update", {
    title: label(t, "SOSwitch update"), iid,
    body: label(t, out.newClaim ? `${out.me.displayName} is going to ${t.personName}.`
      : `${out.me.displayName} is also going to ${t.personName}.`),
  });
}

// the primary responder can no longer go, so the incident returns to alerting and escalates again
export async function release(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const { hid, iid } = common(raw, []);
  await requireMember(deps, hid, uid, ["responder", "admin"]);
  const ref = incRef(deps, hid, iid);
  await deps.db.runTransaction(async (tx) => {
    const inc = (await tx.get(ref)).data();
    if (!inc) throw notFound("Incident");
    if (inc.primaryResponder !== uid || inc.state !== "claimed") throw conflict("Only the primary responder can release a claim.");
    tx.update(ref, { ...releaseFields(inc, uid), timelineSeq: inc.timelineSeq + 1, updatedAt: nowTs(deps) });
    tx.set(paths.delivery(deps.db, hid, iid, uid), { response: "cannot", respondedAt: nowTs(deps) }, { merge: true });
    timeline(tx, deps, hid, iid, inc.timelineSeq + 1, { type: "released", by: `uid:${uid}` });
  });
  await ensureEscalationScheduled(deps, hid, iid);
  return { ok: true };
}

export async function arrived(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const { hid, iid } = common(raw, []);
  const me = await requireMember(deps, hid, uid, ["responder", "admin"]);
  const ref = incRef(deps, hid, iid);
  await deps.db.runTransaction(async (tx) => {
    const inc = (await tx.get(ref)).data();
    if (!inc) throw notFound("Incident");
    const del = (await tx.get(paths.delivery(deps.db, hid, iid, uid))).data();
    if (inc.state !== "claimed" && inc.state !== "arrived") throw conflict("Nobody has claimed this incident.");
    if (inc.primaryResponder !== uid && del?.response !== "going") throw denied("Only someone who said they are going can arrive.");
    tx.update(ref, {
      state: "arrived", arrivedAt: inc.arrivedAt ?? nowTs(deps),
      timelineSeq: inc.timelineSeq + 1, updatedAt: nowTs(deps),
    });
    timeline(tx, deps, hid, iid, inc.timelineSeq + 1, { type: "arrived", by: `uid:${uid}` });
  });
  const members = await listMembers(deps, hid);
  const t = await householdText(deps, hid, members);
  const person = protectedPerson(members);
  if (person) {
    await pushToMembers(deps, hid, [person.uid], "help_status",
      { title: label(t, "SOSwitch"), body: label(t, `${me.displayName} has arrived.`), iid });
  }
  return { ok: true };
}

// the protected person, an admin or a responder who said they were going can close the
// incident. resolving twice is refused so the first recorded outcome is kept
export async function resolve(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const { o, hid, iid } = common(raw, ["outcome"]);
  const outcome = oneOf(o.outcome, "outcome", RESOLUTION_OUTCOMES);
  const me = await requireMember(deps, hid, uid);
  const ref = incRef(deps, hid, iid);
  await deps.db.runTransaction(async (tx) => {
    const inc = (await tx.get(ref)).data();
    if (!inc) throw notFound("Incident");
    if (inc.state === "resolved") throw conflict("This incident is already resolved.");
    if (me.role === "responder") {
      const del = (await tx.get(paths.delivery(deps.db, hid, iid, uid))).data();
      if (del?.response !== "going") throw denied("Only someone who went can resolve this incident.");
    }
    tx.update(ref, {
      state: "resolved", resolvedAt: nowTs(deps), resolvedBy: uid, outcome,
      timelineSeq: inc.timelineSeq + 1, updatedAt: nowTs(deps),
    });
    timeline(tx, deps, hid, iid, inc.timelineSeq + 1, { type: "resolved", by: `uid:${uid}`, detail: { outcome } });
  });
  const members = await listMembers(deps, hid);
  const t = await householdText(deps, hid, members);
  const to = (await paths.deliveries(deps.db, hid, iid).get()).docs.map((d) => d.id).filter((u) => u !== uid);
  await pushToMembers(deps, hid, to, "incident_update",
    { title: label(t, "SOSwitch update"), body: label(t, `${me.displayName} closed the alert for ${t.personName}.`), iid });
  return { ok: true };
}
