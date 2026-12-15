# 0012 — Backend foundation for the incident loop and E3

**Date:** 15 December 2026
**Status:** implementation decisions recorded; **§6 needs Aanya's decisions** before
anything is deployed
**Architecture:** Part VIII.5, X.2–X.5, XII.1–XII.4, XIII.3, XVI.2, XVI.5, XVII (E3)

## 1. Context

The Realme was unavailable, so Experiments 007/008 stay pending (unchanged, protocol
untouched). Aanya asked for the next device-independent priority: the Firebase backend
the incident loop and E3 depend on. It was built under `backend/`, as XVI.2 places it,
**without moving the Android app** (it stays at `app/`).

Nothing has been deployed. Nothing has been sent to a phone. All tests use the local
emulators, synthetic households and fake push tokens.

## 2. Versions (checked 15 December 2026)

| Component | Version | Why |
|---|---|---|
| Node.js runtime | 22 (22.24.0 locally) | Newest Cloud Functions runtime, per firebase.google.com/docs/functions/manage-functions |
| firebase-functions | 7.4.0 | Current; 2nd-gen API (`firebase-functions/v2`) |
| firebase-admin | 14.6.0 | Current; within firebase-functions' peer range; requires Node ≥ 22 |
| firebase-tools (dev) | 15.40.0 | Pinned in the lockfile so emulator runs are reproducible |
| @firebase/rules-unit-testing | 6.0.0 | Current; peer `firebase` ^13 |
| firebase (client, tests only) | 13.5.1 | |
| TypeScript | 5.9.3 | **Not** 7.0: firebase-functions is itself built against ^5.9.3 |
| Tests | `node:test` (built in) | No Jest/Vitest: fewer dependencies on an 8 GB laptop |

Node is the official nodejs.org arm64 binary, **SHA-256-verified against nodejs.org's
SHASUMS256.txt**, unpacked under `~/.local/node` with no `sudo` and nothing system-wide.
`backend/scripts/env.sh` puts it, and Android Studio's bundled JDK 25 for the Firestore
emulator, on the PATH of one shell only. `node_modules` is 527 MB and ignored by Git.

## 3. Decisions within the architecture

**3.1 Clients write nothing.** Firestore rules allow role-scoped READS only; every write
goes through a Cloud Function that checks the caller itself. XIII.3 asks for role-scoped
rules; making writes server-only closes several requirements by construction (no
self-granted admin, no fabricated incident state, no receipt filed for someone else).
Because the Admin SDK bypasses rules, **each function re-reads the caller's membership**.

**3.2 Data model refinements to XII.2** (layout in `backend/functions/src/paths.ts`):

| XII.2 | Here | Reason |
|---|---|---|
| `members/{uid}.fcmTokens[]` | `members/{uid}/server/fcm`, server-only | The circle can read member docs; it must not read each other's tokens |
| `incidents/{iid}.timeline[]` | `incidents/{iid}/timeline/{000001…}` | An array grows without bound and serialises every writer on one document |
| deliveries: dispatched, delivered, seen | dispatchedAt, **fcmAcceptedAt**, deliveredAt, **notificationPostedAt**, openedAt, respondedAt | Six different events (Aanya's requirement 5); X.3 merges "dispatched (FCM accepted)", split here so a refused send cannot look like an accepted one |
| — | `incidents.gateOutcome` | The report must say which verification-gate exit (VI.3) it came from; inconsistent pairs are refused |
| `evidenceSummary[{type,score,at}]` | same, plus group; **no LLR** | Kept to what XII.2 lists |
| — | `incidentKeys/`, `invites/` (hashed codes), `audit/`, `users/{uid}` | Idempotency, single-use invites, XIII.3 audit, finding one's own household |

**3.3 Device identity.** XII.2 gives devices a `publicKey` but no protocol. Here a device
request must (1) come from the Firebase account that registered the device, (2) not be
revoked, and (3) carry an ECDSA P-256 signature over the **exact bytes** of the payload,
which names its own household and device. The server verifies the bytes before parsing
them, so Kotlin and TypeScript never have to agree on JSON canonicalisation. Replay is
harmless: reports are idempotent by ID, heartbeats need a rising sequence number. **The
Android signing side is not written yet** (Keystore key, envelope); that is the
protected app's next backend step and touches no detection code.

**3.4 Time.** Every state time is the function instance's clock (Google server time,
XII.4), through an injectable clock so tests choose instants. Evidence time is the server
time minus the age the phone reports. The phone's wall time is stored as metadata only.

**3.5 Fan-out is at-least-once.** A Firestore trigger sends whatever an incident is owed.
If the transport fails, the function throws and the platform retries. Two racing
invocations can send one alert twice; that is accepted because the alternative, a lease
that drops an alert, is worse.

**3.6 Escalation rounds.** X.2's timers run per round. A release starts a new round and
a re-claim a new ETA round; a task from an old round does nothing. Each task is safe to
run twice or late, since Cloud Tasks guarantees neither exactly-once nor punctuality.

**3.7 Coverage is not an incident.** The watchdog marks a silent phone offline and tells
the circle once, explicitly "not an emergency alert"; three flaps in an hour switch to one
digest message. It never opens, escalates or closes an incident. A pause is not an
outage, and silence after a resume counts from the resume.

**3.8 The restricted profile** is never readable from Firestore. `readProfile` allows the
protected person and admins at any time, and a responder **only during an open incident
they were alerted to**. Every read is audited without its contents.

**3.9 Prototype safety.** Households are demo households unless
`allowNonDemoHouseholds` is turned on (it is off). Every message in a demo household
starts with `[TEST]` (X.5). E3 trials refuse non-demo households.

## 4. Interpretations to confirm (the architecture is silent or ambiguous)

1. **ETA expiry** (X.3 "ETA watch → re-escalate"): implemented as raising the incident to
   tier 3 and alerting everyone except the primary responder, **keeping** their claim.
   The alternative, releasing the claim automatically, would tell the protected person
   nobody is coming while someone may be at the door.
2. **Merge window** (XII.3: within 120 s): measured from the incident's opening. A
   second report three minutes into an open incident therefore opens a **second**
   incident and a second fan-out. Merging into any open incident instead is a one-line
   change, but it is the architecture's number, so it is left as written.
3. **Rate limit** (XIII.3): 10 new incidents per device per 10 minutes. Retries of an
   existing report are never limited. A refused real emergency is the cost of a limit,
   which is why it is high.

## 5. Defects found during the work

- **Fan-out retry skipped the members it had failed to reach** (found by the transport
  outage test). A failed attempt left a delivery record, and "has a record" was taken as
  "already alerted", so the platform's retry re-sent to nobody. Fixed: only an attempt
  that reached FCM counts. The test now also checks no one else is sent a duplicate.
- E3 driver protocol: an early draft said "unplugged" and also "needs USB for forced
  Doze". Resolved with Android's documented method (`dumpsys battery unplug`).
- Test harness only: one rules-test context built before the environment existed; Node
  22's runner needs a glob, not a directory. Neither affected product code.

Mutation check on the rules: weakening the private-profile, incident-write and
household-read rules each failed exactly the intended test; the file was restored
byte-identical and the suite passed again.

## 6. Decisions that are Aanya's, needed before any deployment

1. **A real Firebase project on the Blaze plan.** Cloud Functions require it. At
   prototype scale the cost should be within free quotas, but it needs a billing
   account, and E3 cannot run without it. **Suggested: set a budget alert first.**
2. **Region.** The code uses the default (`us-central1`) because no region was chosen.
   XIII says a nearby region is an assumption. This is a data-residency and latency
   choice for a UAE household.
3. **App Check** (XIII.3) is off (`enforceAppCheck: false`): it needs a real project and
   Play Integrity. To be turned on before any non-demo use.
4. **Medical notes.** XII.2 includes them; they are optional and access-controlled, but
   they are the most sensitive field on the backend. Keep, or drop for the prototype?
5. Not implemented yet: 90-day incident retention (XIII), the voice-call fallback (E8),
   and the Android responder app and protected-app signing client.

## 7. Evidence

Fresh run 15 December 2026, archived at
`~/Desktop/SOSwitch-Evidence/2026-12-15-backend-foundation/` with `PROVENANCE.txt` and
checksums: **unit 13/13, emulator 53/53, end-to-end 2/2, E3 analysis 11/11**; source test
counts match. Android: **192 tests, 0 failures, 0 errors, 0 skipped** from the JUnit XML,
with `app/` unchanged. These are software tests on synthetic data. They say nothing about
real notification delivery, Doze, or emergency detection.

## Addendum A — responder app foundation (15 December 2026, same day)

A second Android application module, `:responder` (`com.soswitch.responder`), as Parts X
and XVI describe. It is separate from the protected app: it senses nothing, and the
protected app (`:app`, unchanged) never receives incident alerts.

**Built, no screens.** CLAUDE.md requires Aanya's sketch before any new user-facing
screen, so only the non-visual layer exists:

- `PushMessage` parses `push/1` strictly; anything malformed is *Unreadable*, not guessed.
- `NotificationPlan`: every message maps to a visible notification (VIII.5), including
  an unreadable one, which goes on the alert channel in case it was an alert from a
  newer backend. Emergency alerts have their own IMPORTANCE_HIGH channel.
- `ResponderMessagingService`: captures receipt time on `elapsedRealtime`, queues the
  `delivered` receipt *before* posting the notification (VIII.5 order), then
  `notification_posted` only if posting actually succeeded.
- `ReceiptWorker`: expedited WorkManager upload with backoff, unique per receipt;
  stops on a refusal the backend made on the merits, retries anything else. E3 hold
  time is read just before upload, on the phone's own clock. Unknown Doze state travels
  as unknown, never as false.
- Firebase settings come from the git-ignored `local.properties`; no
  `google-services.json` exists or is committed. Without them the app stays inert.
- Backup and device transfer excluded, as for the protected app (0005).

**Firebase BoM pinned to 34.19.0, not the newest 35.3.0.** 35.x's Auth 25.0.0 is
compiled with Kotlin 2.4 and the project uses Kotlin 2.2.10, which cannot read it.
Per CLAUDE.md the toolchain was not upgraded for convenience; the newest compatible BoM
was chosen. Raising Kotlin is a separate, deliberate decision for later.

**Not possible yet, and not faked:**

1. **Notification permission (Android 13+)** must be requested in-app, which needs a
   screen. Until then receipts report `notificationPosted = false` when it is denied.
   For E3 it can be granted by adb (`pm grant`), which is a device change needing
   Aanya's approval.
2. **The `opened` receipt** needs the alert screen to open; it is never produced.
3. **Sign-in and joining a household** need the onboarding screen; `ResponderState`
   holds the token and households for when they exist.

**Verified:** 9 JVM tests (parsing, notification plan, receipt arguments matching the
backend's validators), `:responder:assembleDebug` (6.25 MB), Android Lint with no
errors (remaining warnings: no app icon, which is a design decision; a `fullBackupContent`
suggestion that `allowBackup="false"` already makes moot). The protected app was rebuilt
with `--rerun-tasks`: **192 tests, 0 failures**, APK assembles. **Not run on any phone.**
