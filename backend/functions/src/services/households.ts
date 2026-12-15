import { FieldValue, Timestamp } from "firebase-admin/firestore";
import type { Caller, Deps } from "../deps";
import { ROLES, Role, TIERS } from "../model";
import { LIMITS } from "../config";
import { paths } from "../paths";
import { conflict, denied, invalid, notFound } from "../errors";
import { listMembers, requireCaller, requireMember } from "../authz";
import { bool, e164, id, obj, oneOf, str, timeZone } from "../validate";
import { inviteKey, newId, newInviteCode } from "../ids";
import { householdText, label, pushToMembers } from "../notify";
import { audit, nowTs } from "../util";

/**
 * Households and their circle (XII.2, XIII.3).
 *
 * Membership changes only through these functions, never by a client writing Firestore,
 * and only by the protected person or an admin. Nobody can change their own role, so
 * nobody can make themselves an admin. Every change is written to the audit trail and
 * pushed to the protected person and admins, so a change cannot happen silently.
 */

async function notifyCircleChanged(deps: Deps, hid: string, text: string): Promise<void> {
  const members = await listMembers(deps, hid);
  const t = await householdText(deps, hid, members);
  const to = members.filter((m) => m.role === "protected" || m.role === "admin").map((m) => m.uid);
  await pushToMembers(deps, hid, to, "circle_changed", { title: label(t, "SOSwitch circle"), body: label(t, text) });
}

export async function createHousehold(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["timezone", "displayName", "role", "demoMode"]);
  const timezone = timeZone(o.timezone, "timezone");
  const displayName = str(o.displayName, "displayName", LIMITS.maxDisplayNameLength);
  const role = oneOf(o.role, "role", ["protected", "admin"] as const);
  const demoMode = o.demoMode === undefined ? true : bool(o.demoMode, "demoMode");
  if (!demoMode && !deps.config.allowNonDemoHouseholds) {
    throw conflict("This prototype only creates demo households.");
  }
  const hid = newId("h");
  const now = nowTs(deps);
  const b = deps.db.batch();
  b.set(paths.household(deps.db, hid), { timezone, demoMode, createdAt: now, createdBy: uid, schema: 1 });
  b.set(paths.member(deps.db, hid, uid), {
    role, tier: role === "protected" ? null : 1, displayName, phoneE164: null, joinedAt: now,
  });
  b.set(paths.user(deps.db, uid), { households: FieldValue.arrayUnion(hid) }, { merge: true });
  await b.commit();
  await audit(deps, hid, { type: "household_created", by: uid });
  return { householdId: hid };
}

export async function createInvite(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "role", "tier"]);
  const hid = id(o.householdId, "householdId");
  const me = await requireMember(deps, hid, uid, ["protected", "admin"]);
  const role = oneOf(o.role, "role", ROLES);
  let tier: number | null = null;
  if (role === "protected") {
    if (me.role !== "admin") throw denied();
    const existing = await paths.members(deps.db, hid).where("role", "==", "protected").limit(1).get();
    if (!existing.empty) throw conflict("This household already has a protected person.");
    if (o.tier !== undefined && o.tier !== null) throw invalid("A protected person has no tier.");
  } else {
    tier = oneOf(o.tier, "tier", TIERS);
  }
  const code = newInviteCode();
  const nowMs = deps.clock.nowMs();
  await paths.invite(deps.db, inviteKey(code)).set({
    householdId: hid, role, tier, createdBy: uid,
    createdAt: Timestamp.fromMillis(nowMs),
    expiresAt: Timestamp.fromMillis(nowMs + deps.config.inviteTtlMs),
    usedBy: null, usedAt: null,
  });
  await audit(deps, hid, { type: "invite_created", by: uid, target: role });
  return { code, expiresAtMs: nowMs + deps.config.inviteTtlMs };
}

export async function acceptInvite(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["code", "displayName", "phoneE164"]);
  const code = str(o.code, "code", 20);
  const displayName = str(o.displayName, "displayName", LIMITS.maxDisplayNameLength);
  const phone = o.phoneE164 === undefined || o.phoneE164 === null ? null : e164(o.phoneE164, "phoneE164");
  const ref = paths.invite(deps.db, inviteKey(code));

  const joined = await deps.db.runTransaction(async (tx) => {
    const inv = await tx.get(ref);
    // An unknown, used and expired code all get the same answer.
    const d = inv.data();
    if (!d || d.usedBy !== null || d.expiresAt.toMillis() <= deps.clock.nowMs()) {
      throw notFound("Invite");
    }
    const hid: string = d.householdId;
    const memberRef = paths.member(deps.db, hid, uid);
    const already = await tx.get(memberRef);
    if (already.exists) throw conflict("Already a member of this household.");
    if (d.role === "protected") {
      const p = await tx.get(paths.members(deps.db, hid).where("role", "==", "protected").limit(1));
      if (!p.empty) throw conflict("This household already has a protected person.");
    }
    const now = nowTs(deps);
    tx.set(memberRef, { role: d.role, tier: d.tier, displayName, phoneE164: phone, joinedAt: now });
    tx.update(ref, { usedBy: uid, usedAt: now });
    tx.set(paths.user(deps.db, uid), { households: FieldValue.arrayUnion(hid) }, { merge: true });
    return { hid, role: d.role as Role };
  });
  await audit(deps, joined.hid, { type: "member_joined", by: uid, target: joined.role });
  await notifyCircleChanged(deps, joined.hid, `${displayName} joined the circle as ${joined.role}.`);
  return { householdId: joined.hid, role: joined.role };
}

export async function updateMember(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "uid", "role", "tier"]);
  const hid = id(o.householdId, "householdId");
  const target = id(o.uid, "uid");
  await requireMember(deps, hid, uid, ["protected", "admin"]);
  if (target === uid) throw denied("You cannot change your own role or tier.");
  const role = o.role === undefined ? undefined : oneOf(o.role, "role", ["responder", "admin"] as const);
  const tier = o.tier === undefined ? undefined : oneOf(o.tier, "tier", TIERS);
  if (role === undefined && tier === undefined) throw invalid("Nothing to change.");

  const ref = paths.member(deps.db, hid, target);
  const name = await deps.db.runTransaction(async (tx) => {
    const t = await tx.get(ref);
    if (!t.exists) throw notFound("Member");
    if (t.data()!.role === "protected") throw denied("The protected person's role cannot be changed.");
    tx.update(ref, { ...(role ? { role } : {}), ...(tier ? { tier } : {}) });
    return t.data()!.displayName as string;
  });
  await audit(deps, hid, { type: "member_updated", by: uid, target });
  await notifyCircleChanged(deps, hid,
    `${name} is now ${[role, tier ? `tier ${tier}` : undefined].filter(Boolean).join(", ")}.`);
  return { ok: true };
}

export async function removeMember(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "uid"]);
  const hid = id(o.householdId, "householdId");
  const target = id(o.uid, "uid");
  if (target === uid) {
    const me = await requireMember(deps, hid, uid);
    if (me.role === "protected") throw denied("The protected person cannot leave their own household.");
  } else {
    await requireMember(deps, hid, uid, ["protected", "admin"]);
  }
  const ref = paths.member(deps.db, hid, target);
  const t = await ref.get();
  if (!t.exists) throw notFound("Member");
  if (t.data()!.role === "protected") throw denied("The protected person cannot be removed.");
  const b = deps.db.batch();
  b.delete(ref);
  b.delete(paths.tokens(deps.db, hid, target));
  b.set(paths.user(deps.db, target), { households: FieldValue.arrayRemove(hid) }, { merge: true });
  await b.commit();
  await audit(deps, hid, { type: target === uid ? "member_left" : "member_removed", by: uid, target });
  await notifyCircleChanged(deps, hid, `${t.data()!.displayName} left the circle.`);
  return { ok: true };
}

/** Each member registers their own push token. It is never stored where others can read it. */
export async function registerToken(deps: Deps, caller: Caller | undefined, raw: unknown) {
  const uid = requireCaller(caller);
  const o = obj(raw, "request", ["householdId", "token"]);
  const hid = id(o.householdId, "householdId");
  const token = str(o.token, "token", LIMITS.maxFcmTokenLength, 20);
  await requireMember(deps, hid, uid);
  const ref = paths.tokens(deps.db, hid, uid);
  await deps.db.runTransaction(async (tx) => {
    const cur = await tx.get(ref);
    const list: string[] = (cur.data()?.tokens ?? []).filter((t: unknown) => t !== token);
    list.push(token);
    tx.set(ref, { tokens: list.slice(-LIMITS.maxFcmTokensPerMember), updatedAt: nowTs(deps) });
  });
  return { ok: true };
}

