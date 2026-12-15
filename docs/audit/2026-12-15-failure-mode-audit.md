# Failure mode, privacy and security audit before physical device testing

**Date:** 15 December 2026, after commit 9f549c2
**Scope:** incident persistence and recovery on the protected phone, notification delivery
and duplicate handling on the responder phone, backend synchronisation, privacy, security,
permissions, data retention, authentication and recovery from failures.
**Prepared by:** Claude (AI implementation partner), for Aanya's review. Every finding below
says how it was established, using three labels:

- **verified**: shown by an automated test that ran and passed on the laptop, in the Firebase
  emulators or on the Android emulator, with the test named
- **emulator only**: shown on an emulator and not yet on a real phone
- **untested**: a conclusion from reading the code, or an assumption still to be checked

No detection mathematics, experimental thresholds or acceptance criteria were changed.

## 1. Could the new duplicate filter suppress a real alert after a crash?

**Yes, on the responder phone, and it is now fixed.** The responder app saved an alert's
message id as seen before it posted the notification. If the process died between those two
steps, or posting failed (for example because notifications were switched off), every later
copy of the same alert was dropped as a duplicate and nothing was ever shown. A copy with the
same id arrives only when the backend resends the same round, which needs the backend itself
to have crashed or lost a reply, so the chance was low, but this is exactly the failure a
duplicate filter must never cause.

The fix (decision 0018) remembers an id only after its notification was posted, and holds an
id in memory while it is being posted so two copies arriving together are still shown once.
The safe direction is now the only possible error: a crash after posting can show a copy
twice, never zero times. Verified by `AlertDeduplicatorTest` (5 tests, including
`aCrashBeforePostingDoesNotSuppressTheNextCopy` and `aFailedPostDoesNotSuppressTheNextCopy`).

**The backend side cannot suppress an alert this way.** A member is skipped in a retried
round only when the send was recorded as finished (`fcmLast` present, no transport failure,
no pending id) and carried this round's id. A crash before the send leaves no finished
record, so the retry sends. The fan out trigger is declared with `retry: true`, so a crashed
run is retried by the platform. Each escalation round has a new message id, so a real
re-escalation is never mistaken for a copy. Verified by `notifications.test.ts` (5 tests)
and, after resolution, by `failure-modes.test.ts`.

## 2. Failure modes

| ID | Where | Failure | Effect | Status |
|---|---|---|---|---|
| F1 | protected phone | the persistence layer is not yet called by `ProtectionService` | nothing is saved on a real run yet; recovery exists only in tests | untested on any device; wiring waits for the check-in screen sketch, because a recovered check-in must be shown to the person |
| F2 | protected phone | `IncidentUploadWorker.schedule` is never called, and the app has no `INTERNET` permission | no upload can happen in a real build | by design until a Firebase project exists; add `INTERNET` with the real transport |
| F3 | protected phone | a reboot during a check-in reopens the window, and recovery only runs when the app is reopened | an open check-in is neither shown nor timed while the app is closed after a reboot | verified in JVM tests (0017); the reopen-on-launch gap is untested on a device |
| F4 | protected phone | a failed save leaves the gate and the saved state different for one tick | the next tick saves again, including an alert | verified (`aFailedSaveOfTheAlertIsMadeGoodOnTheNextTick`) |
| **F5** | **phone and backend** | **if the local sequence counter is lost while the device id survives, the next report reuses an old number** | **the backend answers "duplicate" with the old, resolved incident and alerts nobody** | **verified as unsafe today** (`failure-modes.test.ts`, characterisation); fix proposed in section 4.4 |
| F6 | protected phone | Room's default response to a corrupt database file is to delete it, and a future schema change without a migration would crash or, with destructive fallback, wipe it | unsent alerts and the counter are lost, which leads to F5 | untested; rule recorded in 4.4: never enable destructive migration |
| F7 | protected phone | a report the backend refuses for good is kept, but nothing tells the person | the alert never reaches anyone and the person believes it did | verified that the entry is kept and reported (`aRefusedReportIsKeptAndReportedRatherThanDropped`); telling the person needs a screen |
| F8 | protected phone | a resolve whose report was refused waited forever | the upload worker retried forever | **fixed** (0018), verified by `aResolveWhoseReportWasRefusedStopsWaitingInsteadOfRetryingForever` |
| F9 | protected phone | WorkManager backoff grows to at most five hours | after a long outage an alert can wait hours for the next attempt, although a returning network triggers the job at once through its constraint | untested on a device; the running service should also drain the outbox on its own loop when wired |
| F10 | backend | an escalation task that fails five times stops | that escalation stage is skipped silently | untested; the next stage's timer still fires. Recommend alerting on the dead letter in a real deployment |
| F11 | backend | a resolve sent twice is refused as a conflict | if the phone's real transport treated that as a failure it would mark the resolve refused | verified that the backend refuses and keeps the first outcome; the real transport must map "already resolved" to done |
| F12 | responder phone | a copy of an alert could be dropped after a crash before posting | see section 1 | **fixed** (0018) |
| F13 | monitoring | WorkManager now creates its database in `no_backup`, the folder the experiments read | an experiment folder contains a non-CSV file that changes during copying | **found by the emulator dry run**; the retrieval script now copies only the experiment CSVs. The APK on the Realme predates WorkManager |

## 3. Privacy

**Raw detection scores (0013, item 1). Correction.** Decision 0013 said the backend stores the
log-likelihood ratio. It does not. `validate.ts` requires `llr` in the report, and
`ingestIncident` stores only `type`, `group`, `score` and a server time. But `score` is the
phone's logistic of the same value, so it carries the same information in another form. It is
a model output about a possible health event, not identity data, and it is not needed to
coordinate a response: the fan out payload already excludes it (verified by the fan out test).

**Phone number (0013, item 2).** `phoneE164` is always written as null, no client can write a
member record (verified by `rules.test.ts`), and nothing reads it. It exists for the E8 voice
fallback, which is a stretch feature that has not been built.

**Routine history and audio** have no backend collection at all, and the protected app's
backup rules exclude its databases, files and external storage (decision 0005). The new Room
database sits in the excluded `databases` folder. Verified by reading the rules; not tested
with a real backup.

## 4. Recommended decisions (awaiting Aanya's approval, nothing implemented)

### 4.1 Decision 0013: raw scores and phone numbers

**Recommendation:** stop storing `score` on the backend and stop sending `llr`. Keep only the
evidence type, group and server time, which is what coordination and the E9 latency
evaluation need. The E9 and ablation replays use the phone's own evidence logs, not the
backend. **Remove the `phoneE164` field** until E8 is actually built, and add it back with its
own consent wording if it ever is.

**Trade off:** a server copy of the scores would help debug a disputed alert after the fact.
Against that, a backend that holds less about a person's health events has less to leak, and
Part XIII asks for the minimum. This needs a backend and phone contract change, so it waits
for approval.

### 4.2 Decision 0015 A: when a responder's ETA runs out

**Recommendation: accept proposal A.** Another responder who says going after the ETA expired
takes over as primary with a new claim version and a new ETA watch, the first responder is
kept as also going, and a late ETA from the first cannot reclaim. One reminder after a
configurable 10 minutes, no automatic release.

**Trade off:** today the circle is re-alerted but the claim stays with the first responder,
so a second person who sets off is only "also going" and the incident still reports the
first person's stale ETA as the plan. That is the more dangerous state, because the person's
screen can say help is coming from someone who has stopped. A takeover risks two people
going, which costs little compared with nobody going.

### 4.3 Decision 0015 B: a report more than 120 s into an open incident

**Recommendation: accept proposal B.** While an incident is open, a later report from the same
household merges into it instead of opening a second incident. If the new report is an
explicit help request, the circle is sent an update on the same incident. After resolution a
report opens a new incident.

**Trade off:** the architecture's 120 s figure is an illustrative merge window, and today a
report at three minutes opens a second incident and a second alert to everyone (verified by
the characterisation test). The prototype has one protected person per household, so a
second open incident is almost always the same emergency, and two alerts for one event
divide the circle's attention. The risk is that a genuinely new emergency during an open one
is folded in; the explicit help update keeps that visible. This deviates from a literal
reading of the 120 s window, so it is recorded as a deviation, not a correction.

### 4.4 Decision 0017: the reboot rule, and the counter (F5)

**Recommendation: keep the rule as implemented.** After a reboot an open window reopens once
for its full length, and a second reboot alerts. Alerting immediately would be safer against a
missed emergency when the person really is unresponsive, but an ordinary restart during a
check-in would then send a false alert to the whole circle, and repeated false alerts are the
failure most likely to make a family stop trusting the system. The one reopen bounds the
delay to one extra check-in length.

**Add, for F5 (no backend change):** the device identity and the local counter must be stored
together, in the same database, so they can only be lost together, and any loss of that
database must force a fresh device registration, which gives a new device id and so a new
key space. Destructive Room migration must never be enabled. This becomes binding when the
registration storage is built, which needs a screen and the Firebase project.

## 5. Security, permissions, retention and authentication

| Area | Finding | Status |
|---|---|---|
| Authentication | every callable takes the user from the auth token, never the request body, and refuses unauthenticated callers | verified (`callables` e2e test, households tests) |
| Household isolation | a member of another household reads nothing; a non member gets the same answer whether or not the household exists | verified (rules and households tests) |
| Roles | nobody can raise their own role; the protected person cannot be demoted or removed | verified |
| Device identity | reports and heartbeats are signed by a P-256 key that stays in the Android keystore; wrong key, other account, revoked device or altered payload are refused | verified in the emulators; keystore signing verified on the Android emulator only |
| Client writes | no client can write incident state, deliveries, timeline, devices or coverage | verified (rules) |
| Receipts | a member can record receipts only on their own delivery record, for an alert actually sent | verified |
| App Check | off until a Firebase project exists | recorded in 0012; must be on before any non demo household |
| Protected app permissions | foreground service and its health type, wake lock, activity recognition, notifications. No internet yet (F2) | read from the manifest |
| Responder permissions | notifications and internet only; `allowBackup="false"` | read from the manifest |
| Exported activity | `MainActivity` is exported as the launcher and accepts the experiment's arm extras, so another app on the phone could set the arm before Start is pressed | low risk on a test phone; recommend accepting the extras only in debug builds before any real use |
| Phone retention | the outbox keeps finished entries; heartbeat CSVs in `no_backup` are kept until the app is uninstalled; the responder keeps at most 256 message ids | untested; recommend pruning finished outbox entries after 30 days |
| Backend retention | incidents, timelines, deliveries, heartbeat state, audit and E3 trials have **no expiry** | recommend a Firestore TTL policy before any real household, for example 90 days for incidents and E3 trials; this is a privacy decision for Aanya |
| Secrets in Git | no keys, tokens, service account files or device serials; the contract fixture holds only a public key | checked before each commit |

## 6. What the emulators can and cannot test

| Test | Where it can run | Status |
|---|---|---|
| Recovery rules, outbox, retries, lost replies, conflicting and stale backend updates | laptop JVM | 40 tests, verified |
| Responder duplicate handling, receipts, parsing | laptop JVM | 19 tests, verified |
| Security rules, roles, isolation, signatures, lifecycle, escalation, concurrency, F5 | Firebase emulators | emulator 71, verified |
| Kotlin report format and signature accepted by the backend | Firebase emulator with a Kotlin built fixture | verified |
| Room storage across close and reopen, transaction, damaged row, keystore signing | Android emulator (API 37) | 7 instrumented tests, emulator only |
| 007/008 tools: check, arm, verify arm, retrieve with checksums, analyse | Android emulator | dry run passed, emulator only |
| WorkManager job surviving a reboot and waiting for a network | Android emulator, possible but not run | untested; the emulator on this laptop showed repeated "not responding" prompts, so a reboot test was not attempted |
| Doze, OEM process killing, sensor delivery, battery, push delivery latency, keystore hardware | physical phones only | untested |

The Android emulator ran headless with 1.5 GB of memory on the 8 GB laptop and stayed usable
but slow, with System UI and the launcher reporting "not responding" during the dry run.
Its results show the code runs on Android 37; they say nothing about the Realme.
