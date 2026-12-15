import type { Firestore } from "firebase-admin/firestore";
import type { BackendConfig } from "./config";
import type { Clock } from "./clock";
import type { NotificationTransport } from "./transport";
import type { Scheduler } from "./scheduler";

// everything a service needs from outside, injected so tests control all of it
export interface Deps {
  db: Firestore;
  clock: Clock;
  transport: NotificationTransport;
  scheduler: Scheduler;
  config: BackendConfig;
}

// the caller comes only from the verified auth token and never from a uid in the request
export interface Caller {
  uid: string;
}
