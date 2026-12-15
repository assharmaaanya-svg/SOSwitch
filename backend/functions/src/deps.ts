import type { Firestore } from "firebase-admin/firestore";
import type { BackendConfig } from "./config";
import type { Clock } from "./clock";
import type { NotificationTransport } from "./transport";
import type { Scheduler } from "./scheduler";

/** Everything a service needs from outside. Injected, so tests control all of it. */
export interface Deps {
  db: Firestore;
  clock: Clock;
  transport: NotificationTransport;
  scheduler: Scheduler;
  config: BackendConfig;
}

/**
 * The authenticated caller, taken ONLY from the verified Firebase Auth token. A uid that
 * arrives in a request body is never used to decide who is acting.
 */
export interface Caller {
  uid: string;
}
