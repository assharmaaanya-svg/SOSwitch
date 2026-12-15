import type { DocumentData, Transaction } from "firebase-admin/firestore";
import type { Caller, Deps } from "./deps";
import type { Role } from "./model";
import { denied, unauthenticated } from "./errors";
import { paths } from "./paths";

/**
 * Authorisation inside functions. The Admin SDK BYPASSES Firestore security rules, so
 * every function must check the caller itself; the rules protect only direct client
 * access. Each check below re-reads membership from the database rather than trusting
 * anything the client sent.
 */

export function requireCaller(caller: Caller | undefined): string {
  if (!caller || typeof caller.uid !== "string" || caller.uid.length === 0) throw unauthenticated();
  return caller.uid;
}

export interface Membership {
  uid: string;
  role: Role;
  tier: number | null;
  displayName: string;
}

function asMembership(uid: string, d: DocumentData): Membership {
  return { uid, role: d.role, tier: d.tier ?? null, displayName: d.displayName };
}

/**
 * The caller's membership in hid, with one of `roles` if given. A non-member and a
 * missing household get the SAME error, so the answer reveals nothing about whether a
 * household ID exists.
 */
export async function requireMember(
  deps: Deps, hid: string, uid: string, roles?: readonly Role[], tx?: Transaction,
): Promise<Membership> {
  const ref = paths.member(deps.db, hid, uid);
  const snap = tx ? await tx.get(ref) : await ref.get();
  if (!snap.exists) throw denied();
  const m = asMembership(uid, snap.data()!);
  if (roles && !roles.includes(m.role)) throw denied();
  return m;
}

export async function listMembers(deps: Deps, hid: string): Promise<Membership[]> {
  const snap = await paths.members(deps.db, hid).get();
  return snap.docs.map((d) => asMembership(d.id, d.data()));
}

export function protectedPerson(members: Membership[]): Membership | undefined {
  return members.find((m) => m.role === "protected");
}
