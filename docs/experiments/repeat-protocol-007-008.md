# Experiments 007 and 008 — paired wake-lock comparison: protocol

- **Written:** 12 December 2026, **before any data was collected.**
- **Status:** PREPARED, NOT RUN. Do not start either arm without following §6.
- **Amended:** 13 December 2026, **Amendment A (§2a)**, approved by Aanya, **still before
  any 007 or 008 data existed.** It adds service survival time as a declared outcome.
  It was motivated by diagnostic sessions (`docs/experiments/diagnostics-2026-12.md`),
  not by any result from this experiment. Original wording that the amendment changes is
  kept, struck through, so the change is visible.
- **Supersedes:** nothing. Experiment 006 stays as recorded, inconclusive.
- **This is preliminary feasibility testing for E1. It is NOT the formal 72-hour E1
  experiment,** and nothing from it may be reported as an E1 result.

## 1. Why a pair, and not another single run

Experiment 006 ran with the wake lock and looked excellent: zero deep sleep, every
heartbeat on time. It established nothing, because there was no comparison run under the
same conditions without the lock, and because nothing recorded showed what state the
device was in. A single arm cannot separate "the lock worked" from "the device happened to
be awake".

007 and 008 are therefore a **paired comparison differing in exactly one variable**, run
from **the same APK** so that no rebuild can introduce a second difference.

| | **Experiment 007** | **Experiment 008** |
|---|---|---|
| Role | **control** | **intervention** |
| Partial wake lock | **not requested** | **requested** |
| Everything else | identical | identical |
| Session label | `exp007-lock_off` | `exp008-lock_on` |

## 2. Declared before the data exists

These are fixed now so they cannot be chosen afterwards to flatter the result.

| Quantity | Declared value |
|---|---|
| **Planned duration, each arm** | **30 minutes = 1800 s** |
| **Heartbeat interval** | **60 s**, unchanged from experiments 002-006 |
| **Completeness denominator** | **31 heartbeats** = 1 at start + 30 at 60 s intervals |
| **Primary outcome** | share of elapsed time in deep sleep (`sleep_ms / elapsed_ms`) |
| **Secondary outcomes** | heartbeat completeness against the 31 denominator; median, P95 and maximum heartbeat interval; heartbeat scheduling delay; accelerometer callbacks per elapsed and per awake second; largest sensor inter-sample gap; battery percentage change |
| **Validity conditions** | ~~screen off, off power, lock held for every heartbeat in 008 and for none in 007, no reboot, no premature termination~~ **Amended (A):** screen off, off power, lock held for every heartbeat in 008 and for none in 007, no reboot, and **no termination other than a system kill or the operator's planned Stop.** A system kill is an OUTCOME (§2a), not an invalidation |
| **Analysis command** | `python3 -I tools/analyse_heartbeats.py <dir> --planned-minutes 30` |

**The denominator is the point.** Experiment 006 reported "6 of 6 heartbeats, 100%" only
because the denominator was taken from the span it happened to record. Against the planned
31 it was **6/31 = 19.4%**, and it recorded 300 s of 1800 s = 16.7%. The analysis script
now requires the planned figure and reports both.

## 2a. Amendment A — service survival time (13 December 2026)

**Why.** Experiment 006 and `cd2206c2` were killed by the system at about 5.1 minutes, and
diagnostic `diag-001` was killed 13.8 minutes in, 5.05 minutes after its screen went off
for the last time, **while unplugged**. In `diag-002c`, which stayed **on USB** with the
screen off for 13.7 minutes, no kill occurred. The declared condition of 007 and 008,
**unplugged and locked**, is exactly the condition under which a kill was seen. Under the
original §2, a kill would have counted as "premature termination" and invalidated the
arm, discarding the most important thing the run could show. A kill is now measured.

**Declared outcome: service survival time.**

| Quantity | Declared definition |
|---|---|
| **Start** | the `session_start` event in the transitions log (UTC) |
| **Termination record** | the first `ApplicationExitInfo` record whose timestamp is at or after the session's last heartbeat row and **no more than 120 s** after it (two heartbeat intervals). The dump is taken with `adb shell dumpsys activity exit-info com.soswitch.app` and saved whole |
| **Time base** | `exit-info` prints device-local time with no zone; it is converted with the device's UTC offset, **+4 (GST)**, recorded in the deviation log |
| **Survival time** | termination record time minus Start, in minutes |
| **Status categories** | **KILLED BY SYSTEM** (`reason=13`): survival is an observed event. **STOPPED** (a `session_stop` in the transitions log, i.e. the operator's Stop): survival is **right-censored**, reported as "at least" the stop time. **OTHER TERMINATION** (force stop, crash, any other reason): a protocol deviation, reported with its reason. **UNKNOWN** (no record inside the window, and no `session_stop`): survival is at least the recorded span, and the cause is reported as unknown, never assumed |
| **Also reported** | time from the **last screen-off** and from the **last unplug** to termination, because the diagnostics associate kills with those events. These are descriptive and test nothing |

**Consequence for the primary outcome.** If the arms survive for different lengths of
time, their whole-session sleep fractions cover different windows and must not be
compared as if they were alike. So, declared now:

1. Each arm's `sleep_ms / elapsed_ms` is reported **over its own recorded span**, with
   that span stated beside it.
2. **The comparison between arms is made over the common window**, from Start to the
   shorter arm's last heartbeat, using each arm's last row at or before that point
   (`--window-minutes`). **The window is aligned on NOMINAL heartbeat time,
   `(heartbeat − 1) × 60 s`, not on measured `elapsed_ms`.** This was corrected while
   validating the analyser, still before any 007/008 data: real heartbeats run a few
   milliseconds late (300 060 ms for the 5-minute beat), so a window cut on measured time
   drops its own boundary row, and a window equal to the shorter arm's measured span
   would exclude that arm's last heartbeat. `W` is the shorter arm's **nominal span**,
   which the analyser prints. A difference in that window is the only between-arm sleep
   comparison that may be made.
3. If either arm survives less than **5 minutes**, the comparison window is too short to
   say anything about deep sleep under the lock, and the pair is reported as
   **survival-only**.

**Order of reporting.** Survival first, because a process that has been killed is
neither asleep nor awake: it is not monitoring at all. Then the windowed sleep comparison.

**What survival does and does not show.** With one pair, survival is descriptive. A
kill in both arms at a similar time would suggest that the wake lock does not influence
the kill, which is what 006 already hints at, but **it would not be shown.** A kill in
one arm only would be **one observation**, not an effect of the lock. Nothing here is an
E1 result; E1 asks for 72 hours.

**Analysis command, amended:**

```bash
python3 -I tools/analyse_heartbeats.py <dir> --planned-minutes 30 --exit-info <dir>/exit-info.txt
python3 -I tools/analyse_heartbeats.py <dir> --planned-minutes 30 --window-minutes <W>
```

where `W` is the shorter arm's **nominal span** in minutes, printed by the first command.

## 3. What the instrumentation records

~~Schema version 3, written by every session from this build onward.~~ **Schema version 4**
(13 December 2026): identical to version 3 except that the sensor request is split into
`requested_delay_mode` (the `SENSOR_DELAY_GAME` constant, 1) and `requested_delay_us`
(its documented period, 20000). Version 3 stored the constant under the `_us` name. Historical files are
untouched and still readable; see `tools/analyse_heartbeats.py`.

| Group | Fields |
|---|---|
| Identity | `schema_version`, `session_id`, `session_label`, `app_version`, `boot_id` |
| Time | `wall_timestamp`, `heartbeat`, `uptime_seconds` |
| Dual clock | `elapsed_ms`, `awake_ms`, `sleep_ms` |
| Heartbeat scheduling | `hb_expected_ms`, `hb_actual_ms`, `hb_delay_ms` |
| Wake lock | `lock_requested`, `lock_held`, `lock_acquired_at_ms`, `lock_released_at_ms` |
| Power environment | `screen_on`, `charging`, `battery_pct`, `power_save`, `device_idle`, `ignoring_battery_optimisations` |
| Sensor delivery | `requested_delay_us`, `motion_samples`, `sensor_events`, `sensor_gap_count`, `sensor_dt_min_ns`, `sensor_dt_median_ns`, `sensor_dt_p95_ns`, `sensor_dt_max_ns`, `sensor_dt_truncated`, `sensor_out_of_order` |

Plus `transitions-<uuid>.csv`, which records screen, power, battery-saver and Doze changes
**as they happen**. A 60-second snapshot can miss a screen that woke and slept again
between heartbeats, which would leave a broken run looking clean.

Three distinctions the schema now keeps, each of which 006 could not:

- **Requested is not held.** `lock_requested` is the experiment's independent variable;
  `lock_held` is what the framework reports back. They answer different questions.
- **Held is not honoured.** `isHeld` means the lock was taken and neither released nor
  timed out. It is **not** evidence that the platform kept the CPU awake throughout, which
  is why the dual clock is retained as the primary outcome rather than `lock_held`.
- **Unavailable is not false.** A measurement the platform cannot supply is written as an
  **empty field**, never as `0`. `device_idle` empty means "not reported", which differs
  from "not idle". The analyser warns rather than silently reading empty as zero.

## 4. Conditions, identical across both arms

1. Same device: realme RMX3686 (RE58A6L1), Android 13 / SDK 33.
2. Same APK, same `app_version` string, no rebuild between arms.
3. Screen locked, and confirmed locked.
4. USB disconnected, and confirmed disconnected.
5. Phone stationary, face up, on a surface that does not vibrate.
6. No interaction for the full 30 minutes. Do not wake the screen to check progress;
   that invalidates the arm and the transitions file will record it.
7. Comparable initial battery: both arms start within **10 percentage points** of each
   other, and neither below 40%.
8. Identical battery-optimisation settings. `ignoring_battery_optimisations` is recorded
   each heartbeat so a change is visible rather than assumed.
9. Identical sensor configuration: `SENSOR_DELAY_GAME`, recorded as `requested_delay_us`.
10. Run the two arms **close together in time** and in the same place, so background
    activity and temperature are as similar as practical. Note the order; if the pair is
    repeated, reverse it.

## 5. Order and timing

Run **007 (control) first**, then 008. Rationale: if the pair is cut short, the control is
the arm we lack, since 006 already provides an uncontrolled lock-enabled observation.
Leave at least 10 minutes between arms so the device settles.

## 6. Exact commands

See the reply accompanying this protocol for the step-by-step physical procedure. The
commands themselves:

```bash
# Arm the session, then press Start in the app. The extras ride on the activity launch;
# there is no user interface for them, by design.
adb shell am start -n com.soswitch.app/.MainActivity \
    --es session_label exp007-lock_off --ez wake_lock_enabled false
```

```bash
adb shell am start -n com.soswitch.app/.MainActivity \
    --es session_label exp008-lock_on --ez wake_lock_enabled true
```

**With no extras the defaults apply: wake lock REQUESTED, label `unlabelled`.** That
default is deliberate, so an unconfigured run reproduces experiments 004-006 rather than
silently becoming a control run.

**Verify the arm before trusting the run.** The first transition row states it:

```bash
adb shell run-as com.soswitch.app cat no_backup/transitions-<uuid>.csv | head -3
```

## 7. Required checks on the device, before and after

Before each arm, record: battery percentage, whether battery saver is on, whether the app
is exempt from battery optimisation, and the time. After each arm, retrieve with SHA-256
verification and check the termination reason:

```bash
adb shell dumpsys activity exit-info com.soswitch.app
```

~~That last command is **also outstanding for Experiment 006**, whose termination reason is
still unknown.~~ Resolved 12 December 2026: 006 was killed by the system at 5.1 minutes.
**Save the whole `exit-info` dump into the arm's evidence folder as `exit-info.txt`**,
immediately after retrieval and before anything else is started, because Android keeps
a limited history and a later session can push the record out.

## 8. Analysis

For each arm, report: recorded versus planned duration; heartbeat completeness against the
declared 31; median, P95 and maximum heartbeat interval; heartbeat scheduling delays; CPU
awake and deep sleep proportions; accelerometer callback rates per elapsed and per awake
second; sensor timestamp gaps and delivery interruptions; wake-lock and device-idle
transitions; battery consumption; and all missing data and premature termination.

Then compare the arms on the primary outcome, reporting the difference with both arms'
validity conditions stated alongside it.

## 9. What may and may not be claimed afterwards

**May not be claimed from one pair:** that the partial wake lock causes improved
background monitoring reliability. One pair on one device is a single observation under
one set of conditions. Repeat the pair, reversing the order, before treating the direction
as real — and even then this is preliminary feasibility work, not E1.

**May not be claimed ever from this experiment:** any emergency-detection figure, any
sensing-coverage figure, or any E1 result. **Heartbeat completeness is not sensor
coverage**: it establishes that the 60-second handler ran, not that accelerometer events
were arriving between heartbeats. Only the sensor interval statistics speak to delivery,
and only for the intervals in which they were recorded.

**May be claimed, if the validity conditions hold:** the measured difference between the
arms on each declared outcome, on this device, on this date, under these conditions, with
the protocol deviations listed.

## 10. Deviation log — fill in during the run, not afterwards

| Field | 007 | 008 |
|---|---|---|
| Date and start time (GST) | 22 December 2026, 21:55:31 | 22 December 2026, 23:03:19 |
| Stop time (GST) | 22:38:23, Stop pressed after reconnection | none, killed by the system at 23:14:02 |
| Battery at start / end | 80% / 78% (79% after reconnection) | 92% / 91% at the last heartbeat |
| Battery saver on? | no | no |
| Exempt from battery optimisation? | no | no |
| Screen confirmed locked? | yes, from 2.06 min (setup before that) | yes, from 0.74 min (setup before that) |
| USB confirmed disconnected? | yes, from 0.55 min until 40.34 min | yes, from 0.51 min; reconnected after the kill |
| Phone location and surface | face up on a still table, away from the laptop | same table and placement |
| Any interaction during the run | none reported | none reported |
| Any notification, call or alarm | none seen; the log shows the screen on again for 30.5 s at 1.55 min, during setup | two 10.5 s screen wakes with no interaction reported, at 1.75 and 5.49 min |
| Termination: planned, or reason | planned Stop at 42.9 min | reason=13 OTHER KILLS BY SYSTEM, subreason 2006, importance 125 |
| `exit-info` result | no new termination record; the Stop is a session_stop in the transitions log | record at 23:14:02.701, pid 14941, 42.9 s after the last heartbeat |
| Device UTC offset (`adb shell date +%z`) | +0400 | +0400 |
| Survival status (A): killed / stopped / other / unknown | stopped (right-censored) | killed |
| Survival time, minutes | at least 42.86 | 10.72 |
| Last screen-off and last unplug, elapsed | screen off 2.06 min, unplug 0.55 min | screen off 5.67 min, unplug 0.51 min |
| Session UUID | 6ce77e41-e76f-4597-a85e-e8429b148f5a | 68f1d897-e723-4295-a6fc-496f614d300e |
| SHA-256 verified on retrieval? | yes, all files, twice (before and after Stop) | yes, all files |
| Other deviations | reconnected at 40.3 min instead of 30 min, which does not affect the planned window | battery started 12 points above 007, outside the declared 10 point band, because the phone kept charging between arming and Start |

An empty cell is a missing measurement, not a zero, and must be reported as missing.
