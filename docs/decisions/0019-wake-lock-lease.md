# 0019. Replace the fixed 40 minute wake lock with a renewed lease

**Date:** 25 December 2026
**Status:** Proposed. Awaiting Aanya's approval; nothing is implemented.
**Architecture:** Part VIII.2 (pp. 26 and 27, OS and manufacturer killers), VIII.3 (p. 27,
threads), VIII.6 (p. 29, battery targets), Part XVII E1 and E2 (p. 50).

## 1. Context

The experiment build acquires one `PARTIAL_WAKE_LOCK` when monitoring starts, with a fixed
40 minute timeout (`ProtectionService.kt`, `WAKE_LOCK_TIMEOUT_MS`). The timeout was chosen
in December so that an experiment that went wrong could not hold the CPU awake forever. It
was never meant for continuous protection.

Experiment 011 showed, and 013 was run to check, that a held lock, with Android's battery exemption and
ColorOS's background activity switch, keeps the service alive and awake for at least 30
minutes on the Realme. Without a lock the phone sleeps 80 to 88% of the time and the 60 s
heartbeat stalls, because `Handler.postDelayed` runs on a clock that stops during sleep
(`009-010-results.md` section 3). So the lock is currently what makes monitoring work, and
at 40 minutes it silently stops: the lock is released, the phone is free to sleep, and
nothing records that this happened except the dual clock.

Any test longer than 40 minutes therefore measures the timeout, not the phone. That blocks
every step of the longer test plan in section 6.

## 2. Options

| Option | What it does | Main risk |
|---|---|---|
| A. Keep the 40 minute timeout | nothing changes | every run past 40 min is invalid; protection quietly degrades |
| B. Acquire with no timeout | the lock is held until `onDestroy` | if the heartbeat loop stalls or the service gets stuck without being destroyed, the lock drains the battery with nobody noticing |
| **C. Renewed lease** | acquire with a short timeout and renew it on every heartbeat | slightly more code; the lease length has to be chosen |
| D. Drop the lock for an alarm heartbeat and wake-up sensor batching | wake briefly each minute and let the sensor hub buffer motion | sensor batching behaves differently on each phone (Part IV.1, p. 11) and needs its own experiments; motion between wake-ups arrives late |

## 3. Proposal

**Option C.** Each heartbeat re-acquires the same non-reference-counted lock with a timeout
of 3 heartbeat intervals, 180 seconds. While the heartbeat runs, the lock never lapses. If
the heartbeat stops running for any reason short of process death, the lock expires within
three minutes on its own, so a stuck service cannot drain the battery indefinitely. Process
death already releases the lock, because Android ties it to the process.

Why 180 seconds: one interval would let a single late heartbeat drop the lock; the worst
heartbeat delay in any lock-on session so far is 40 ms, so three intervals is a wide margin
for scheduling noise while still bounding a runaway lock to a few minutes.

Lifecycle rules that go with it:

1. The lease is released in `onDestroy` and on Stop, as the current lock is.
2. Each renewal is logged in the heartbeat row through the existing `lock_held` column, and
   a new transition `lock_renew_failed` is written if the lock is not held straight after
   renewal. This needs no schema bump, because transitions are an open event log; the
   heartbeat columns do not change.
3. `START_NOT_STICKY` stays for now. Whether the system should restart a killed service is
   a separate decision, because a restart without a visible screen cannot start the future
   microphone service (Part VIII.2, p. 26), and the architecture's answer to a silent death
   is the watchdog, not a restart.
4. The lease applies to the experiment build first. The protected app's eventual service
   inherits it only after the longer tests in section 6 pass.

## 4. Battery

Nothing is known yet. The battery gauge reports whole percentage points and moved by one
point or less in every 30 minute run, which is below its resolution. Holding the CPU awake
continuously is the single biggest battery cost this design can have, and Part VIII.6 sets a
target of 8% per day for the whole service, so the lock has to be measured before it is
relied on. The measurement belongs in E2, and section 6 starts collecting it with the
longer runs: battery percentage at every heartbeat, which the schema already records, and
the per-app figures from `dumpsys batterystats` read at the end of a run. Resetting battery
statistics before a run changes device state, so it would be done only with Aanya's
approval.

If the lock costs more than the target allows, the architecture's own fallback order
applies: first reduce what runs while the phone is still, and only then consider option D,
which trades continuous motion for lower power and would need its own experiments.

## 5. Failure and recovery

| Failure | With the lease |
|---|---|
| Heartbeat loop stops, process alive | lease expires within 180 s; the phone may then sleep; the dual clock and the backend watchdog show the gap |
| Process killed | lock released by Android; the watchdog sees the missing heartbeat (Part XII) |
| Renewal fails | `lock_renew_failed` transition; the session continues and the dual clock shows any sleep |
| Reboot | nothing held; the architecture's tap-to-resume rule applies |
| ColorOS kill returns, for example after an update resets the switch | same as process killed; onboarding has to re-check the switch, which is an open product question |

## 6. Progressively longer tests

Each stage is declared with criteria before it runs, uses the same four criteria over its
whole length, and only starts after the previous stage passes. All of them run on the phone
unattended, overnight where possible, so they do not hold up other development.

| Stage | Length | Adds | Pass |
|---|---|---|---|
| L1 | 2 h | the lease, the first run past 40 min | C1 to C4 over 2 h |
| L2 | 8 h, overnight | Doze and the night idle period | C1 to C4, plus battery figure recorded |
| L3 | 24 h, normal use allowed after a declared quiet window | real life, screen use, charging | heartbeat coverage 99% or more, every gap visible in the data |
| L4 | 72 h | the E1 run on the Realme, including one reboot and one battery saver toggle as E1 requires | the E1 criteria in Part XVII |

E1 itself still needs three brands. The Realme can only ever be one of them.

## 7. Tests

Unit tests for the lease rule without a device: renewal on each heartbeat, timeout of three
intervals, release on stop, the `lock_renew_failed` transition, and no renewal after stop.
The existing 232 app tests must still pass.

## 8. What would make us revisit this

A lease that fails to hold the phone awake in L1 or L2, a battery cost above the target, or
evidence that ColorOS treats a renewed lock differently from a single long one.

## Addendum A, 25 December 2026: approval and revisions

**Approved by Aanya** on 25 December 2026, conditional on Experiment 013 passing, which it
did the same day (`docs/experiments/013-results.md`). Her safeguards, and what each changed:

1. **Renewal semantics checked against the official documentation.** The `PowerManager.WakeLock`
   reference and the Android wake lock guides state that `acquire(long)` takes milliseconds
   and releases the lock when the timeout expires, and that one `release()` undoes every
   earlier `acquire()` of a lock that is not reference counted. They do **not** say what a
   second timed `acquire()` does to a timeout already pending on the same lock, what
   `release()` does on a lock that is not held, or what `isHeld()` returns after a timeout.
   Section 3 relied on the first of these, so it is revised: the lease **never re-acquires a
   lock that is still held**. It uses two lock objects and hands over between them on each
   heartbeat, acquiring the next with a fresh timeout before releasing the current one. Each
   object is only ever acquired when it is not held and only ever released when `isHeld()`
   says it is, and any exception from `release()` is caught and logged.
2. **No accumulation.** At most two locks are held, and only between the two calls of one
   handover; straight after a renewal exactly one is held. Tests check this after every step.
3. **Tests** cover acquisition, renewal, expiry, a lapse between renewals, a failed renewal
   and release on stop, against a fake lock that follows only the documented behaviour.
4. **A healthy heartbeat is not a healthy detection pipeline.** The service now derives one
   monitoring status from separate facts: whether it is running, whether a requested lock is
   held, how long since the last accelerometer sample, and whether a detection pipeline is
   connected. Until the IMU milestone wires one in, the status says so instead of implying
   protection.
5. **Failures are shown, not hidden.** The foreground notification text, which said
   "Experimental monitoring active" whatever happened, now states the status, including lock
   lost, motion data stopped, and detection not connected. Status changes are written to the
   transition log.

**A limit the approval states and this record accepts.** The three minute timeout bounds how
long the lock is held after the last successful renewal. It does not stop every possible
stuck service from using battery: a heartbeat loop that keeps renewing while the rest of the
service has failed would keep the lock indefinitely, which is why the status checks sensor
delivery separately from the heartbeat.

**Build consequence.** This changes `ProtectionService`, so sessions after it run on a new
APK and are not comparable build for build with 001 to 013. Stage L1 will declare that.

## Addendum B, 25 December 2026: implementation and what each test covers

Implemented in `instrumentation/WakeLockLease.kt`, `instrumentation/MonitoringStatus.kt` and
`ProtectionService.kt`; 19 tests in `WakeLockLeaseTest`. The lease is renewed at the start of
every heartbeat, before the row is written, so `lock_held` describes the lock after renewal.
The two platform locks are tagged `SOSwitch:Monitoring:a` and `:b`.

| Case | Where it is tested | How far that goes |
|---|---|---|
| initial acquisition, renewal, no accumulation over 50 renewals | JVM, fake lock | logic only |
| expiry when renewals stop, renewal after a lapse | JVM, fake clock | logic only; the platform's timer is untested until L1 |
| release, repeated start and stop, stop after expiry | JVM | logic only |
| acquire throwing, acquire not taking, release throwing | JVM | the platform has not been seen to do any of these |
| sensor silence while heartbeats continue | JVM, `MonitoringStatusRule` | the service computes it once a second from the time of the last sample |
| notification and transition log follow the status | build only | first checked on the phone in L1 |
| process termination | not testable on the JVM | Android releases a dead process's wake locks; the heartbeat stops, which the backend watchdog detects (Part XII, tested in the Firebase emulator under decision 0012) |
| monitoring offline | as above | the phone cannot report its own death, so offline is the watchdog's job, not the app's |

**Nominal guarantee and real failure.** The guarantee is narrow: if renewals stop while the
process lives, no lock remains held more than 180 s after the last successful renewal. It
does not cover a heartbeat that keeps renewing while sensing has failed, which the status
reports as motion data stopped but does not stop; a platform that ignores the timeout, which
the documentation does not suggest; or a release that throws, after which two locks can be
held until the next renewal frees the stuck one.

**A defect found while wiring it in, fixed before any run.** On Stop, the status change to
stopped would have been logged after the log writer had been shut down, and the executor
would have thrown. The status is no longer logged once the service has stopped, and a
transition raised after shutdown is dropped rather than submitted.
