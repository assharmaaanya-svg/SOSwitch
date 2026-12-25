# Stage L1 protocol: two hours with the wake lock lease

Declared on 25 December 2026, before any L1 data exists. L1 is the first stage of the longer
runs in decision 0019, section 6, and the first session on the lease build (`10d57ad`). It
asks one question: does the lease keep the phone awake and the service alive for two hours,
past the 40 minute point at which the old timeout always ended the lock?

## Configuration

Everything as in 011 and 013 except the build: Realme RMX3686, wake lock requested,
Android battery optimisation exemption on, ColorOS foreground and background activity on,
auto launch off, battery saver off, phone face up on the same still table, screen locked,
USB unplugged, nobody touching it. Label `L1-lease_on`, armed with `session.sh arm l1`.

**The build changed**, so L1 is not comparable build for build with 001 to 013. The APK is
installed with `adb install -r`, which keeps the app's data, after every file on the phone was
pulled and checked by SHA-256 (`2026-12-25-before-lease-install/`).

## Smoke test before the run, plugged in

On power the phone does not sleep, so this checks function, not reliability. A short armed
session, stopped after three heartbeats, must show: a `lock_requested = 1` transition; lock
held in every row; a `status` transition to `SENSING_DETECTION_NOT_CONNECTED`; the
notification and the diagnostic screen showing "Experimental: sensing only, detection not
connected"; and a clean stop with `session_stop` and no crash in the exit history. Any
failure stops L1 until it is understood.

## Window and criteria

Planned 120 minutes, cut on elapsed time, denominator 121 heartbeats. All criteria are the
009 to 013 ones over the longer window, plus one for the lease.

| | Criterion | Threshold |
|---|---|---|
| C1 | not killed before 120 min | survives |
| C2 | worst heartbeat delay | 5 s or less |
| C3 | asleep at the 120 minute row | 1% or less |
| C4 | worst accelerometer gap in the window | 1 s or less |
| C5 | lock held in every window row, and no `lock_renew_failed` or `lock_lapsed_before_renewal` transition | all rows held, no such transition |

Invalid, not failed, under the same rules as before: on power, reported interaction, battery
saver on, the exemption missing in any row, a switch changed, or the wrong arm.

## What each outcome means

| Outcome | Reading |
|---|---|
| all pass | the lease works on this phone for two hours; go to L2, eight hours overnight |
| C5 fails, others pass | the lease logic or the platform's timer misbehaves; read the transitions before anything else |
| C1 fails | a new kill mechanism, or the old one returns past 40 minutes; diagnose from the exit history |
| C2 to C4 fail with C5 passing | the phone slept or delivery stopped despite a held lock; this would contradict 011 and 013 and needs explaining before L2 |

Battery is recorded at the start and end in whole points. Two hours of a held CPU may move it
by a few points, which is still coarse and is a figure to report, not a criterion.

## Deviation log

| Field | L1 |
|---|---|
| Date and start time (GST) | |
| Stop time (GST) | |
| Battery at start / end | |
| Smoke test result | **partial, paused 25 December 2026.** Session `27714758`, label `L1smoke-lease_on`, build `10d57ad`, started 14:41:26 GST on USB. Read over adb at 14:44:43: heartbeats 1 to 4 on time (worst delay 22 ms), `lock_requested` 1 and `lock_held` 1 in every row, no `lock_renew_failed` or `lock_lapsed_before_renewal` transition, status `SENSING_DETECTION_NOT_CONNECTED` from 1.0 s and the notification showing its text. **Not yet checked: a clean stop.** The phone was taken away before Stop was pressed, so the session is presumably still running and holding the renewed lease. On return, retrieve its files first, then press Stop and check `session_stop`, `lock_released` and exit-info for a crash. `lock_acquired_at_ms` stays at the first acquisition across renewals, which is how the column is defined in this build. L1 has not started. |
| Exemption recorded on in every row? | |
| Screen locked from (elapsed) | |
| USB disconnected from (elapsed) | |
| Any interaction during the run | |
| Unattended screen wakes | |
| Survival status and time | |
| C1 / C2 / C3 / C4 / C5 | |
| Session UUID | |
| SHA-256 verified on retrieval? | |
| Other deviations | |
