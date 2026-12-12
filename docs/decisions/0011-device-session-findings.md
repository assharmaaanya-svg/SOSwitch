# 0011 — Device session of 12 December 2026: process kills, schema v4, stale-arm hardening

**Date:** 12 December 2026
**Status:** recorded; the arming question in §5 needs Aanya's decision
**Supersedes:** nothing. Amends the schema generation table in CLAUDE.md §4 and
`docs/experiments/006-partial-wake-lock.md`.

## 1. Context

The realme RMX3686 was reconnected. Four things were asked for: complete the two
outstanding Experiment 006 checks, install the new build without clearing data, verify
the instrumentation on real hardware, and make a stale experiment arm impossible.

All four were done. One of them produced a finding that matters more than the wake-lock
question the instrumentation was built to answer.

## 2. SHA-256 preservation: verified

All 12 preserved Experiment 006 files are byte-identical to the device originals,
compared with `sha256sum` on the device against `SHA256SUMS.txt`, and **re-verified after
the APK was replaced**. Byte-count equality, which was all the original retrieval
established, does not demonstrate byte-identity. The checksum comparison does.

`firstInstallTime` is still `2026-12-09 15:50:43`, so the install replaced the APK rather
than reinstalling the app, and all 12 session files survived.

## 3. Termination reason: the system killed the service at 5.1 minutes

`dumpsys activity exit-info` still held the record, archived as `exit-info-2026-12-12.txt`.

| Session | Started | Last row | Process exit | Reason | Ran |
|---|---|---|---|---|---|
| **006** `5f52a463` | 19:10:28 | 19:15:28 | 19:15:33.639 | **13 OTHER KILLS BY SYSTEM**, sub 2006 | **5.1 min** |
| `cd2206c2` | 19:54:00 | 19:59:00 | 19:59:08.927 | **13 OTHER KILLS BY SYSTEM**, sub 2006 | **5.1 min** |

Both carry `importance=125`, which is `IMPORTANCE_FOREGROUND_SERVICE`: the process was a
**running foreground service** when it was killed. The description names `uid 1000`, the
system server. Every other exit in the log is `reason=10 (USER REQUESTED) subreason=21
(FORCE STOP)`, matching the deliberate stops and the 19:09:26 reinstall — so these two
are a different event, and they are consistent.

**The wake lock did not prevent it.** Experiment 006 held the lock and was killed anyway.
A `PARTIAL_WAKE_LOCK` stops the CPU sleeping; it does nothing about the system killing
the process. Two different failure modes, and only the second ends monitoring entirely.

Device posture at the time: `oplusrom V13.0.0` (realme/ColorOS), app **not** exempt from
battery optimisation, `RUN_ANY_IN_BACKGROUND` at its default allow.

**Consequence for E1.** E1 asks for 72 hours of survival at >=99% heartbeat coverage. A
foreground service killed at five minutes does not reach that, and no wake-lock tuning
addresses it. Process survival, not CPU wakefulness, is now the first feasibility
question.

## 4. Schema v4: a mode constant is not a duration

Gen 3's **first row on real hardware** exposed a defect in gen 3. `requested_delay_us`
held `SensorManager.SENSOR_DELAY_GAME`, whose value is the **mode constant 1**, not
microseconds. A column named `_us` holding an enum ordinal misleads anyone who trusts the
name.

Gen 4 splits them: `requested_delay_mode` for the constant, `requested_delay_us` for the
documented period of that mode (FASTEST 0, GAME 20000, UI 66667, NORMAL 200000 us), and
**null for an unrecognised constant**, because an unknown mode has no documented period
and inventing one is worse than recording that it is unknown.

**Why bump the version rather than correct v3 in place.** A schema version has to mean a
fixed thing, or an archived file becomes ambiguous. Only one throwaway diagnostic file was
ever written as v3 — no experiment — and the analyser documents the quirk.

This changes no figure already reported. Nothing computes from either column, because the
**requested rate is a hint and never the achieved one**: 006 delivered roughly 90 Hz
against a 50 Hz request. The achieved intervals are the `sensor_dt_*` columns.

## 5. Stale experiment arm: a real defect, closed three ways

Confirmed on inspection: `MainActivity` had `launchMode="standard"`, no `onNewIntent` and
no `setIntent`, so `getIntent()` kept returning the intent that first created the
instance.

**The failure this allowed.** Arm 007 with the lock disabled; later reopen the app from
the launcher or from recents; that same instance resumes, still holding the 007 extras;
press Start, and the **control** arm runs while the operator believes it is the
intervention. The resulting file would carry the wrong label. Silent, invisible, and it
would have corrupted the paired comparison without any sign in the data.

1. `launchMode="singleTop"` — a re-launch reaches the existing instance instead of
   stacking another.
2. `onNewIntent` calls `setIntent` — a fresh launch always replaces the stored intent.
   Verified on device: `am start` reported "intent has been delivered to currently running
   top-most instance".
3. The extras are **single use**, cleared once the service has been started. A Start that
   was not re-armed falls back to the documented defaults and is labelled `unlabelled`,
   which is visible in the data, rather than quietly repeating the previous arm under its
   name.

The arm is therefore never assumed. It is written into every session's transition log as
`lock_requested` and carried in the label, so it is always verifiable from the data.

## 6. The service cannot be started from outside the app

`am start-foreground-service` is refused: `Requires permission not exported from uid
10287`. Correct for security, and worth recording because it has a practical consequence:
**only the Start button can begin a session**, so any smoke test or experiment needs the
phone unlocked, and the arming command must go to `MainActivity` rather than the service.

## 7. Risks and what is still unknown

- Whether the 5.1-minute kill reproduces on the current build, and under what conditions,
  is being measured. Two observations on one day is not a characterisation.
- Whether a battery-optimisation exemption changes it is **unknown**. On ColorOS the
  relevant controls are partly outside the AOSP Doze whitelist that `adb` can reach, so
  this may need changes in the device's own settings — which would alter the conditions
  and must be applied identically to both arms, by Aanya's decision.
- The wake-lock question from 006 is **still unanswered**. It needs the paired comparison,
  and the comparison needs process survival first.
