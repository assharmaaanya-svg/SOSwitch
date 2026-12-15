# 0017. Saving the protected phone's incident state and recovering it after a restart

**Date:** 15 December 2026
**Status:** implemented and tested on the laptop with simulated clocks, storage and backend.
It has never run on a phone. Proposed for Aanya's review, in particular the two recovery
rules in section 3, which are judgement calls.
**Architecture:** Part VI.3 and VI.4 (verification states, deadlines, persistence on every
transition, recovery of same boot deadlines, reboot handling), Part VIII (Room, WorkManager,
truthful resume after reboot), Part XII.3 and XII.4 (idempotent incident ids from the device
id and a local sequence number, durable retry)

## 1. Problem

Until now the verification state lived only in the detection controller's memory. If the
app was killed during a check-in, or the phone restarted, an unresolved emergency simply
vanished, and an alert that had been decided but not yet uploaded was lost with it. The
architecture asks for the state, the deadline and an evidence snapshot to be saved on
every transition and recovered afterwards without creating duplicate incidents or giving
the person extra time.

## 2. What was built

All of it is in `app/src/main/java/com/soswitch/app/incident/`.

- `IncidentCoordinator` saves each verification state the gate produces before anything
  acts on it. When the gate ends in an alert it takes the next local sequence number and
  writes the alert and its upload in one commit, so neither can exist without the other.
  It refuses a jump from monitoring straight to an alert, which the gate already prevents,
  as a second guard.
- `ProtectedPipeline` joins the existing `DetectionController` to the coordinator. The
  controller still runs the verification gate exactly as before. The only change to the
  detection package is a new `DetectionController.restore`, which puts a saved state back
  after a restart and tells the controller when an incident was closed outside the gate.
  No fusion, decision, decay or gate logic changed.
- `IncidentUploader` sends the outbox oldest first and never deletes an entry. A report
  whose reply was lost is sent again and the backend returns the same incident, because it
  keys reports on the device id and the local sequence number. A report the backend
  refuses is kept and reported rather than dropped. A resolution waits until its report has
  reached the backend.
- `ReportBuilder` produces the `incident-report/1` body. Evidence ages are measured at
  upload, because the backend rebuilds evidence times from them on its own clock, and they
  are capped at the backend's one hour limit so a report delayed by a long outage is not
  refused for good.
- On Android: `RoomIncidentStore` (Room 2.8.5 with KSP 2.3.15, which build with the
  project's Kotlin 2.2.10 and AGP 9.5.3), `KeystoreSigner` (a P-256 key in the Android
  keystore), `IncidentUploadWorker` (WorkManager, network constraint, exponential backoff
  from 10 s) and `AndroidDeviceClock`. The database lives in the `databases` folder, which
  the backup rules already exclude from cloud backup and device transfer.

## 3. Recovery rules

Elapsed time (`elapsedRealtime`) counts through deep sleep but restarts at every reboot.
Wall time survives a reboot but can be wrong or jump. Every saved state therefore records
the boot count with its elapsed readings, and a saved elapsed deadline is trusted only when
the boot count matches and elapsed time has not gone backwards. An unknown boot count is
treated as a reboot.

| Situation | What happens | Why |
|---|---|---|
| Nothing saved | monitoring | first start |
| Saved state unreadable | a fresh check-in with the reason "Saved incident state could not be read" | it might have been a check-in or an alert, so assuming the person is fine is the unsafe choice; asking costs little, and any queued upload is in the separately stored outbox |
| Process died, same boot, deadline not reached | the original deadline is kept exactly | no extra time is given |
| Process died, same boot, deadline passed | the gate's timeout rule runs and the alert is queued once | the deadline really passed without an answer |
| Reboot during a check-in or cancel window, first time | the window opens again for its full length from now | **judgement call.** The person may never have seen the prompt while the phone was off, and alerting on the wall clock alone could alert someone who would have answered |
| Reboot again during the reopened window | alert | a phone stuck restarting must not hold an alert back forever |
| Alert or acknowledged state | kept, and its upload stays queued | an unresolved emergency is never discarded |

The reopened window is the one place this design gives more time than the original
deadline. It happens at most once per episode (`maxRebootReopens`, default 1), and the
choice between it and alerting at once is Aanya's to confirm. The alternative, alerting
immediately when the wall clock says the deadline passed, is safer against a missed
emergency and worse for false alerts after an ordinary restart.

**What recovery cannot do yet.** After a reboot the protection service does not start by
itself (Part VIII's truthful tap to resume), so recovery runs when the person reopens the
app. Until then an open check-in is neither shown nor timed. Queued uploads do not wait for
that, because WorkManager keeps its jobs across reboots. The check-in prompt itself is a
screen and waits for Aanya's sketch.

## 4. Backend state

The phone applies the backend's view of its incident only when the timeline number is
higher than the last one applied and the incident id is the one its report landed in. So a
duplicated, delayed or reordered read changes nothing, and a read about another incident is
ignored. Claimed or arrived becomes acknowledged, alerting again (after a release) becomes
alerting, and resolved returns the phone to monitoring with its evidence cleared.

## 5. Defects found while testing and fixed before commit

1. After an incident was resolved from the phone, the detection controller still thought
   it was alerting, so the next explicit help request tripped the monitoring to alert guard.
   Resolutions now reach the controller through `restore`, which clears evidence on a
   return to monitoring exactly as `handleEvent` does.
2. The pipeline cleared its evidence list on every monitoring result, so the first piece of
   evidence was forgotten before the second one started the check-in. It now clears only on
   a return to monitoring.

## 6. Tests

`app/src/test/java/com/soswitch/app/incident/`: recovery 16, upload and sync 14, end to end
1, codec and incident key 5, report contract 2. The backend's
`test/emu/android-contract.test.ts` (3) reads a report built and signed by the Kotlin code,
verifies the signature with Node's crypto, runs it through the backend's validation, and
takes it from ingestion through a lost reply, claim and resolution. The incident key is
checked to be identical in Kotlin and TypeScript.

All of this uses simulated clocks, storage and a simulated backend. It shows the logic holds
together. It does not show that Room, WorkManager, the keystore or uploads behave the same on
a real phone, and none of it has run on one. No real transport exists yet: until a Firebase
project exists, `UnconfiguredTransport` keeps every upload waiting in the outbox.
