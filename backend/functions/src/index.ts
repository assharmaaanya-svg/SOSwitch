/**
 * Cloud Functions entry points (2nd gen). Each is a thin wrapper: authentication comes
 * from the verified Firebase ID token in the request, and everything else happens in a
 * service function that tests call directly.
 *
 * NOTHING HERE HAS BEEN DEPLOYED. Deployment needs a real Firebase project on the Blaze
 * (pay-as-you-go) plan, which is Aanya's decision (docs/decisions/0012).
 */
import { initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import { getFunctions } from "firebase-admin/functions";
import { setGlobalOptions } from "firebase-functions/v2";
import { onCall, CallableRequest } from "firebase-functions/v2/https";
import { onTaskDispatched } from "firebase-functions/v2/tasks";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { onDocumentWritten } from "firebase-functions/v2/firestore";
import { DEFAULT_CONFIG } from "./config";
import { systemClock } from "./clock";
import type { Deps } from "./deps";
import { FcmTransport, LogOnlyTransport } from "./transport";
import { CloudTasksScheduler, EscalationTask, RecordingScheduler } from "./scheduler";
import * as hh from "./services/households";
import * as dev from "./services/devices";
import * as inc from "./services/incidents";
import * as prof from "./services/profile";
import * as e3 from "./services/e3";

initializeApp();

// Caps runaway cost: no function scales past this many instances. The region is a
// pending decision (0012): the default is us-central1 until Aanya chooses.
setGlobalOptions({ maxInstances: 5 });

const emulated = process.env.FUNCTIONS_EMULATOR === "true";
let cached: Deps | null = null;

function deps(): Deps {
  if (cached) return cached;
  const db = getFirestore();
  cached = {
    db,
    clock: systemClock,
    config: DEFAULT_CONFIG,
    // In the emulator nothing is ever sent, and the log-only transport reports every
    // message as NOT accepted, so no emulator run can be mistaken for delivery.
    transport: emulated ? new LogOnlyTransport() : new FcmTransport(getMessaging()),
    scheduler: emulated
      ? new RecordingScheduler()
      : new CloudTasksScheduler((data, opts) =>
        getFunctions().taskQueue<EscalationTask>("escalationTask").enqueue(data, opts)),
  };
  return cached;
}

type Svc = (d: Deps, c: { uid: string } | undefined, raw: unknown) => Promise<unknown>;
const callable = (svc: Svc) =>
  onCall({ enforceAppCheck: false }, (req: CallableRequest) =>
    svc(deps(), req.auth ? { uid: req.auth.uid } : undefined, req.data));

export const createHousehold = callable(hh.createHousehold);
export const createInvite = callable(hh.createInvite);
export const acceptInvite = callable(hh.acceptInvite);
export const updateMember = callable(hh.updateMember);
export const removeMember = callable(hh.removeMember);
export const registerToken = callable(hh.registerToken);

export const registerDevice = callable(dev.registerDevice);
export const revokeDevice = callable(dev.revokeDevice);
export const setPaused = callable(dev.setPaused);
export const heartbeat = callable(dev.heartbeat);

export const ingestIncident = callable(inc.ingestIncident);
export const receipt = callable(inc.receipt);
export const respond = callable(inc.respond);
export const release = callable(inc.release);
export const arrived = callable(inc.arrived);
export const resolve = callable(inc.resolve);

export const setProfile = callable(prof.setProfile);
export const readProfile = callable(prof.readProfile);

export const e3Receipt = callable(e3.trialReceipt);
export const timeSync = callable((d, c) => e3.timeSync(d, c));

/** fanOut (XII.3): fires on every incident write and sends only what is owed. */
export const fanOut = onDocumentWritten(
  { document: "households/{hid}/incidents/{iid}", retry: true },
  async (event) => {
    const after = event.data?.after.data();
    if (!after || after.fanOutSeq <= after.fanOutDoneSeq) return;
    await inc.fanOutIfNeeded(deps(), event.params.hid, event.params.iid);
  },
);

/** escalate (XII.3): one per-incident timer firing. Cloud Tasks retries a failure. */
export const escalationTask = onTaskDispatched<EscalationTask>(
  { retryConfig: { maxAttempts: 5, minBackoffSeconds: 5 }, rateLimits: { maxConcurrentDispatches: 20 } },
  async (req) => {
    await inc.escalate(deps(), req.data);
  },
);

/** watchdog (XII.3): every minute. */
export const watchdog = onSchedule({ schedule: "every 1 minutes" }, async () => {
  await dev.watchdog(deps());
});
