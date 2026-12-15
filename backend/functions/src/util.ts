import { Timestamp } from "firebase-admin/firestore";
import type { Deps } from "./deps";
import { paths } from "./paths";

export const nowTs = (deps: Deps): Timestamp => Timestamp.fromMillis(deps.clock.nowMs());

export const msOf = (t: unknown): number | null =>
  t instanceof Timestamp ? t.toMillis() : null;

// the audit trail records who did what and never the content of private fields
export async function audit(
  deps: Deps, hid: string, entry: { type: string; by: string; target?: string; iid?: string },
): Promise<void> {
  await paths.audit(deps.db, hid).add({ ...entry, at: nowTs(deps) });
}
