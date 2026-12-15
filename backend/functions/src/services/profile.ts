import type { Caller, Deps } from "../deps";
import { paths } from "../paths";
import { denied, invalid, notFound } from "../errors";
import { requireCaller, requireMember } from "../authz";
import { id, obj, str } from "../validate";
import { LIMITS } from "../config";
import { OPEN_STATES } from "../model";
import { audit, nowTs } from "../util";

/**
 * The restricted profile: address, access notes, medical notes (XII.2 private/profile).
 *
 * Clients can never read it from Firestore directly; the rules deny it outright. It is
 * read only through readProfile, which allows:
 *   - the protected person and admins, at any time;
 *   - a responder, only while an incident is open AND only if that responder was alerted
 *     to it or answered it.
 * Every read is written to the audit trail (XIII.3), including who read it and for
 * which incident. The audit never records the contents.
 */
const FIELDS = ["address", "accessNotes", "medicalNotes"] as const;

export async function setProfile(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", ...FIELDS]);
  const hid = id(o.householdId, "householdId");
  await requireMember(deps, hid, uid, ["protected", "admin"]);
  const data: Record<string, string | null> = {};
  for (const f of FIELDS) {
    if (o[f] === undefined) continue;
    data[f] = o[f] === null ? null : str(o[f], f, LIMITS.maxProfileFieldLength, 0);
  }
  if (Object.keys(data).length === 0) throw invalid("Nothing to change.");
  await paths.profile(deps.db, hid).set({ ...data, updatedAt: nowTs(deps), updatedBy: uid }, { merge: true });
  await audit(deps, hid, { type: "profile_updated", by: uid });
  return { ok: true };
}

export async function readProfile(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "incidentId"]);
  const hid = id(o.householdId, "householdId");
  const me = await requireMember(deps, hid, uid);
  let iid: string | undefined;
  if (me.role === "responder") {
    if (o.incidentId === undefined) throw denied("A responder can read this only during an open incident.");
    iid = id(o.incidentId, "incidentId");
    const inc = (await paths.incident(deps.db, hid, iid).get()).data();
    if (!inc || !OPEN_STATES.includes(inc.state)) throw denied("A responder can read this only during an open incident.");
    const del = await paths.delivery(deps.db, hid, iid, uid).get();
    if (!del.exists) throw denied("Only a responder alerted to this incident can read this.");
  } else if (o.incidentId !== undefined) {
    iid = id(o.incidentId, "incidentId");
  }
  const snap = await paths.profile(deps.db, hid).get();
  await audit(deps, hid, { type: "profile_read", by: uid, ...(iid ? { iid } : {}) });
  if (!snap.exists) throw notFound("Profile");
  const d = snap.data()!;
  return Object.fromEntries(FIELDS.map((f) => [f, d[f] ?? null]));
}
