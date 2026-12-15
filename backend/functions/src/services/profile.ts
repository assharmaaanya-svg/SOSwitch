import { FieldValue } from "firebase-admin/firestore";
import type { Caller, Deps } from "../deps";
import { paths } from "../paths";
import { denied, invalid, notFound } from "../errors";
import { requireCaller, requireMember } from "../authz";
import { id, obj, str } from "../validate";
import { LIMITS } from "../config";
import { OPEN_STATES } from "../model";
import { audit, nowTs } from "../util";

// the restricted profile holds only the address and access notes a responder needs to get
// in. medical notes were removed from the prototype on 15 december 2026 (decision 0013)
// because the backend should hold nothing that emergency coordination does not need, so a
// request that still sends them is refused rather than silently dropped. the rules deny
// any direct read, so it is only reachable through readProfile, which lets the protected
// person and admins read it at any time and lets a responder read it only while an incident
// is open and only if they were alerted to it or answered it. every read is audited with who
// and which incident but never the contents
const FIELDS = ["address", "accessNotes"] as const;

export async function setProfile(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", ...FIELDS]);
  const hid = id(o.householdId, "householdId");
  await requireMember(deps, hid, uid, ["protected", "admin"]);
  // any medical notes stored before the removal are deleted on the next save
  const data: Record<string, string | null | FieldValue> = { medicalNotes: FieldValue.delete() };
  for (const f of FIELDS) {
    if (o[f] === undefined) continue;
    data[f] = o[f] === null ? null : str(o[f], f, LIMITS.maxProfileFieldLength, 0);
  }
  if (Object.keys(data).length === 1) throw invalid("Nothing to change.");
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
