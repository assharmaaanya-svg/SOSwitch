import { FieldValue, Timestamp } from "firebase-admin/firestore";
import type { Deps } from "./deps";
import type { PushKind } from "./model";
import type { TokenResult } from "./transport";
import { paths } from "./paths";
import { listMembers, protectedPerson, Membership } from "./authz";

// pushes carry no health details, address, evidence or scores, only that someone may need
// help, and the responder app fetches details after opening the alert. in demo mode every
// text starts with [TEST]

export async function tokensOf(deps: Deps, hid: string, uid: string): Promise<string[]> {
  const snap = await paths.tokens(deps.db, hid, uid).get();
  const t = snap.exists ? snap.data()!.tokens : [];
  return Array.isArray(t) ? t.filter((x): x is string => typeof x === "string") : [];
}

async function dropDeadTokens(deps: Deps, hid: string, uid: string, results: TokenResult[]) {
  const dead = results.filter((r) => r.tokenDead).map((r) => r.token);
  if (dead.length > 0) {
    await paths.tokens(deps.db, hid, uid).set({ tokens: FieldValue.arrayRemove(...dead) }, { merge: true });
  }
}

export interface HouseholdText {
  demo: boolean;
  personName: string;
}

export async function householdText(deps: Deps, hid: string, members?: Membership[]): Promise<HouseholdText> {
  const h = await paths.household(deps.db, hid).get();
  const ms = members ?? (await listMembers(deps, hid));
  return { demo: h.data()?.demoMode !== false, personName: protectedPerson(ms)?.displayName ?? "Your contact" };
}

export function label(t: HouseholdText, text: string): string {
  return (t.demo ? "[TEST] " : "") + text;
}

export interface PushOutcome {
  uid: string;
  tokens: number;
  accepted: number;
  rejected: number;
  errorCodes: string[];
  transportFailed: boolean;
}

// dispatchedAt is set when the message is handed to the transport and fcmAcceptedAt only if
// fcm took it for at least one token. a member with no token is recorded as unreachable
// rather than skipped. a transport that throws is recorded and the error rethrown so the
// platform retries, because for an emergency a duplicate push does less harm than none
export async function pushToMembers(
  deps: Deps, hid: string, uids: string[], kind: PushKind,
  fields: { title: string; body: string; iid?: string; extra?: Record<string, string> },
  record?: { iid: string; tierOf: (uid: string) => number | null },
): Promise<PushOutcome[]> {
  const out: PushOutcome[] = [];
  let outage: unknown = null;
  for (const uid of uids) {
    const tokens = await tokensOf(deps, hid, uid);
    const dispatchedAtMs = deps.clock.nowMs();
    const data: Record<string, string> = {
      schema: "push/1", kind, hid, title: fields.title, body: fields.body,
      sentAtMs: String(dispatchedAtMs), ...(fields.iid ? { iid: fields.iid } : {}), ...(fields.extra ?? {}),
    };
    let results: TokenResult[] = [];
    let transportFailed = false;
    if (tokens.length > 0) {
      try {
        results = await deps.transport.send({ tokens, data, ttlMs: deps.config.alertTtlMs });
      } catch (e) {
        transportFailed = true;
        outage = e;
      }
    }
    const accepted = results.filter((r) => r.accepted).length;
    const o: PushOutcome = {
      uid, tokens: tokens.length, accepted, rejected: results.length - accepted,
      errorCodes: [...new Set(results.filter((r) => !r.accepted && r.errorCode).map((r) => r.errorCode!))],
      transportFailed,
    };
    out.push(o);
    await dropDeadTokens(deps, hid, uid, results);

    if (record) {
      const now = Timestamp.fromMillis(dispatchedAtMs);
      const ref = paths.delivery(deps.db, hid, record.iid, uid);
      await deps.db.runTransaction(async (tx) => {
        const cur = await tx.get(ref);
        const d = cur.data() ?? {};
        tx.set(ref, {
          uid,
          tier: d.tier ?? record.tierOf(uid),
          dispatchedAt: d.dispatchedAt ?? now,
          lastDispatchedAt: now,
          dispatchCount: (d.dispatchCount ?? 0) + 1,
          lastKind: kind,
          tokensAtDispatch: tokens.length,
          unreachable: tokens.length === 0,
          fcmAcceptedAt: d.fcmAcceptedAt ?? (accepted > 0 ? now : null),
          fcmLast: {
            at: now, accepted, rejected: o.rejected, errorCodes: o.errorCodes,
            transport: deps.transport.name, transportFailed,
          },
          deliveredAt: d.deliveredAt ?? null,
          notificationPostedAt: d.notificationPostedAt ?? null,
          openedAt: d.openedAt ?? null,
          response: d.response ?? null,
          respondedAt: d.respondedAt ?? null,
        });
      });
    }
  }
  if (outage) throw outage;
  return out;
}
