# Firebase deployment guide (for later, not yet carried out)

**Written:** 15 December 2026
**Status:** nothing described here has been done. Billing is postponed, no Firebase
project exists, and every test still runs in the local emulators with synthetic data.
Each step that creates a resource, enables billing or sends a real notification needs
Aanya's approval at the time.

This guide exists so that when E3 can run, the setup is a checklist rather than a
research task. It follows Part XII of the architecture and decisions 0012 to 0016.

## 1. Region: Doha is supported for everything SOSwitch needs

Official Google and Firebase location pages were read on 15 December 2026. None showed a
last updated date, so check them again before deploying.

| Service | me-central1 (Doha) | What the page says |
|---|---|---|
| Cloud Functions for Firebase, 2nd gen | supported, Tier 2 pricing, 2nd gen only | firebase.google.com/docs/functions/locations |
| Cloud Firestore | supported as a regional location | firebase.google.com/docs/firestore/locations, which warns the location cannot be changed after the database is created |
| Cloud Tasks (escalation timers) | supported | docs.cloud.google.com/tasks/docs/locations |
| Cloud Scheduler (the watchdog) | supported | docs.cloud.google.com/scheduler/docs/locations |
| Cloud Run (which runs 2nd gen functions) | supported, Tier 2 pricing | docs.cloud.google.com/run/docs/locations |
| Authentication, Cloud Messaging, App Check | not stated | the locations page does not list them, and says some products do not support location selection |

Two consequences follow. First, every piece of the backend can sit in Doha, which is the
nearest supported region to Abu Dhabi. Second, it costs more per unit than a Tier 1
region, and the Firestore location is permanent, so the choice is worth making once and
deliberately. The scheduled watchdog is a 2nd gen scheduled function, which the projects
page says does not depend on the project's default resource location.

**Not verified:** where Authentication, FCM and App Check process or store data. The
pages read do not say. Before any non-demo use this should be checked against Firebase's
privacy and data processing documentation, because it decides whether "the backend is in
Doha" is a complete statement.

**Code change needed when the region is chosen:** `backend/functions/src/index.ts` sets
`setGlobalOptions({ maxInstances: 5 })` without a region, so functions would deploy to the
default `us-central1`. Adding `region: "me-central1"` there, and creating the Cloud Tasks
queue in the same region, is the change. It has not been made because the region is
Aanya's decision (0012 section 6).

## 2. Cost

From firebase.google.com/pricing, read on 15 December 2026. Free quotas apply per project.

| Item | Free each month or day | After that |
|---|---|---|
| Function invocations | 2 million a month | $0.40 per million |
| Function compute | 400,000 GB-seconds and 200,000 CPU-seconds a month | metered |
| Firestore (standard edition) | 50,000 reads, 20,000 writes and 20,000 deletes a day, 1 GiB stored | metered |
| Cloud Messaging | no cost | |
| App Check | no cost, within provider quotas | |

A rough estimate for a prototype with one or two test households: the watchdog runs
1,440 times a day, about 43,000 invocations a month, and each run reads every device.
Heartbeats every 60 s from one phone add about the same. That is around 2 to 5 % of the
free invocation quota and well inside the daily Firestore reads, so the expected bill is
zero. This is an estimate from the code's schedules, not a measurement, and Tier 2
pricing in Doha should be checked against the quotas before relying on it.

Cloud Functions need the pay as you go Blaze plan, which needs a billing account even if
nothing is ever charged.

## 3. Spending controls

**A budget alert does not stop spending.** The Cloud Billing page says an alerts only
budget does not cap usage or spending. So the protection is in layers:

1. Create a budget of a small amount, for example $5, with alerts at 50, 90 and 100 %, sent
   to Aanya and a parent or mentor.
2. `maxInstances: 5` is already set for every function, which limits how far a runaway
   loop can scale.
3. The watchdog and E3 driver are the only things that run without a user, and both are
   bounded (one run a minute, and 50 trials with an explicit `--confirm-real-sends`).
4. If an alert fires unexpectedly, disable billing on the project, which stops paid
   services, and investigate before turning it back on.

## 4. Setup steps, in order

1. **Create the project** in the Firebase console with a name that does not identify the
   family. Do not enable Google Analytics.
2. **Upgrade to Blaze** and create the budget from section 3 before anything else.
3. **Firestore:** create the default database in standard edition at `me-central1` (or the
   chosen region). This cannot be undone.
4. **Authentication:** enable the sign-in method agreed for the responder and protected
   apps. Use test accounts with fictional names for E3.
5. **Register the Android apps** `com.soswitch.app` and `com.soswitch.responder`. Do not
   download `google-services.json` into the repository. Put the four values the responder
   needs into the git-ignored `local.properties` as `soswitch.firebase.projectId`,
   `appId`, `apiKey` and `senderId`.
6. **Cloud Messaging:** nothing to configure beyond the app registration for the v1 API,
   which the Admin SDK uses with the project's own service identity.
7. **Cloud Tasks:** create the queue the escalation function uses, in the same region,
   with a retry policy, and leave the default rate limits.
8. **Deploy rules and indexes first**, then functions:
   `firebase deploy --only firestore:rules,firestore:indexes` and then
   `firebase deploy --only functions`. Never use a service account key file. The E3
   driver uses `gcloud auth application-default login` instead.
9. **App Check:** register both apps with Play Integrity and set `enforceAppCheck: true`
   on the callables before any non-demo household exists. It stays off for E3 with demo
   households, which is recorded in 0012.
10. **Check** with one `[TEST]` push to the responder phone before starting E3.

## 5. Removing everything afterwards

- `firebase functions:delete <name>` removes a function, and deleting every function
  stops all compute charges.
- Deleting the Firestore database removes all stored data.
- Shutting down the project in the Google Cloud console schedules everything in it for
  deletion and stops billing for it. Google keeps the project recoverable for a period
  before final deletion, which should be checked in the console at the time.
- Remove the Firebase values from `local.properties` on the laptop.

## 6. What stays local regardless

Routine history and raw audio never reach Firebase (decision 0005 and Part XIII), and
the protected person's routine model has no backend collection at all. Medical notes were
removed from the backend in decision 0013.
