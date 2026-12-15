# Device diagnostics, December 2026 — realme RMX3686

These are **diagnostics, not experiments.** They check that the instrumentation and the
experiment configuration path work on real hardware, and they probe the process-kill
problem found in Experiment 006. They are not 007 or 008, they have no control arm,
and nothing in them establishes what effect the wake lock has.

Raw data, checksums and exit-info dumps are kept outside Git under
`~/Desktop/SOSwitch-Evidence/` and are checksum-verified against the device originals.

## diag-001 — interrupted (12 December 2026)

Session `b3b2832b`, label `diag-kill-check`, schema v3, wake lock requested and held
(13/13 rows). Evidence folder: `2026-12-12-diag-001-interrupted/`.

**Why "interrupted".** Aanya unplugged the USB cable at +5.08 min on purpose, because
the laptop was at 2%. That ended adb's view of the session and changed the charging
condition partway through, so this is not a controlled diagnostic.

**What the unplug did not do.** It did not end the session. The service kept running
unplugged and wrote **14 heartbeats over 13.0 min**. The adb watcher lost contact at
+5.12 min, one second from the 5.1-minute mark where 006 and `cd2206c2` died. That
watcher line reported `exit_records=0` against a baseline of 13, which is impossible for
a kill (records only accumulate), so it was correctly read as a disconnection, not a
kill. The session file confirms it.

**How it ended.** Killed by the system at **+13.81 min**: `reason=13 (OTHER KILLS BY
SYSTEM)`, subreason 2006, `importance=125` (foreground service), uid 1000. This is the
same signature as 006 and `cd2206c2`.

| Elapsed | Event (from the transitions log and exit-info) |
|---:|---|
| 0.00 min | session start, lock requested and held, screen on, on USB |
| 2.46 | screen off for about 1 s, then back on |
| 5.08 | USB unplugged |
| 6.36 | screen off |
| 8.14 | screen on |
| 8.76 | screen off, stays off |
| 13.00 | last heartbeat row |
| **13.81** | **system kill: 5.05 min after the final screen-off, 8.73 min after the unplug** |

**Measured within the recorded span.** 14/14 heartbeats, longest gap 60.041 s,
scheduling delay median 11 ms and maximum 41 ms. `sleep_ms` was 0 throughout, including
about 4.25 min unplugged with the screen off. The largest sensor gap in any interval
was 35.0 ms.

**Observations, not conclusions**

1. **The kill is not a fixed 5.1 minutes from start.** This session ran 13.8 min. It died
   5.05 min after the final screen-off. If 006 and `cd2206c2` were locked as soon as
   they started, "killed about 5 min after screen-off" would fit all three. Their screen
   state was never recorded, though, so this is a **hypothesis supported by one
   session**, not a finding.
2. **Sensor delivery roughly doubled once the screen went off.** The median interval was
   about 19.98 ms (50 Hz) in every interval with the screen on, and about 10.0 ms in
   intervals with the screen off, at 78–92 callbacks/s. This reproduces 006's ~90 Hz in a
   file that now records screen state. It is an **association within one session**, and
   the mechanism is not identified: another sensor client active when the screen is off,
   a HAL mode change, or batching would all fit. It runs opposite to the retracted
   guess that 90 Hz meant the screen was on.
3. Zero deep sleep with the lock held, unplugged, screen off, for about 4.25 min. With no
   control arm, nothing about the lock's effect follows from this.

## diag-002 — configuration checks and a charging screen-off run (13 December 2026)

Schema v4 build, installed with replace semantics. All 14 earlier session files were
SHA-256-identical before and after the install, and `firstInstallTime` was unchanged.
Evidence folder: `2026-12-13-diag-002/`. All 8 files checksum-match the device.

### Configuration path: all checks pass

The Start and Stop taps were sent by adb while the phone was unlocked; each arm was set
with `am start ... --es session_label ... --ez wake_lock_enabled ...`.

| Test | What was done | Recorded | Verdict |
|---|---|---|---|
| A | armed lock OFF, Start, Stop | `diag-002a-lock_off`, `lock_requested 0`, `lock_held 0`, `lock_acquired_at_ms` **empty**, `session_stop` logged | pass |
| B1 | Start again **without re-arming** | `unlabelled`, `lock_requested 1` (the documented default) | pass: the previous arm did not carry over |
| B2 | armed ON, **re-armed OFF**, Start | `diag-002b-lock_off`, `lock_requested 0` | pass: newest arm wins |
| B3 | armed OFF, **re-armed ON**, Start | `diag-002c-lock_on`, `lock_requested 1`, `lock_held 1` | pass: newest arm wins |

The v4 fields read `requested_delay_mode 1`, `requested_delay_us 20000`. On the first
heartbeat `hb_expected_ms` and `hb_delay_ms` are **empty**, not 0. A lock-on session
logs `lock_released` on Stop, and lock-off sessions correctly log no release.

**Not exercised on the device:** `device_idle`, `power_save` and
`ignoring_battery_optimisations` read 0 throughout, and no idle or saver transition
occurred. The code paths for their "on" values are unit-tested, but on the device they
remain **unverified**.

### Long run: lock ON, on USB, screen off for 13.7 min — no kill

The phone was at 8%, so it **had to stay on USB**. This run therefore says nothing about
unplugged behaviour.

- Screen-off was sent at +18.1 s. The screen **re-lit 2.5 s later** and stayed on until
  the normal timeout at **+2.31 min**. diag-001 shows the same brief off-on blip at
  +2.46 min. The cause is unknown, so a protocol that needs the screen off must verify
  it from the transitions log, never assume it.
- 17/17 heartbeats over 16.0 min, longest gap 60.022 s, scheduling delay median 11 ms
  and maximum 22 ms, `sleep_ms` 0 throughout, battery 8% to 18% on charge.
- ~~**No system kill** in 13.7 min of screen-off. diag-001 was killed 5.05 min after its
  final screen-off.~~ **CORRECTED, 13 December 2026:** there was no kill **within the
  16-minute watch**. However, the session kept running after the watch, and it was
  **terminated at 18.84 min, 16.53 min after its last screen-off, still on USB**, with
  `reason=2 (SIGNALED)`, `status=9` (SIGKILL), `importance=125`, and **no description**.
  That is a different signature from the `reason=13 (OTHER KILLS BY SYSTEM)` kills of
  006, `cd2206c2` and diag-001. Under Amendment A it is classed **OTHER TERMINATION**,
  because a SIGKILL from an unrecorded source cannot be attributed to the same policy.
  Its cause is **unknown**: an OEM process manager, a low-memory kill, or the task being
  swiped from recents would all fit. The app's screen was opened at 19:25:26, about
  1.7 min afterwards, so someone may have been using the phone around that time. Final
  file preserved under `2026-12-13-diag-002/final/` and checksum-verified. The copy taken
  while the session was still running is kept unchanged in `raw/`.
- **Sensor delivery stayed at 50 Hz with the screen off** (50.01–50.15 callbacks/s,
  median interval about 20 ms). In diag-001 it doubled once the screen went off unplugged.

### What diag-001 and diag-002 suggest together

| | diag-001 | diag-002c |
|---|---|---|
| Power during screen-off | **battery** | **USB** |
| Screen-off before end | 5.05 min, then killed (`reason=13`) | ~~13.7 min, not killed~~ **16.53 min, then SIGKILLed (`reason=2`, cause unknown)** |
| Sensor rate with screen off | ~80–92 Hz, median interval ~10 ms | ~50 Hz, median interval ~20 ms |

~~Both the kill and the rate doubling appeared **only on battery with the screen off**.
This is **one session each** and is not a finding. It is a sharper hypothesis than
"killed about 5 min after screen-off": the OEM's background policy may engage only on
battery.~~

**CORRECTED, 13 December 2026.** The "only on battery" reading is **not supported**. The
USB session was also terminated, later and with a different signature. What remains:

- **Rate doubling** appeared only on battery with the screen off. One session each, so
  an association, not a finding.
- **Termination occurred in both power states**: `reason=13` at 5.05 min after
  screen-off on battery, and `reason=2` (SIGKILL, cause unknown) at 16.53 min after
  screen-off on USB. That is two sessions, two signatures and two timings. **No rule
  about when this device kills the service can be stated from them.** It matters directly for 007 and 008, whose declared condition, unplugged and
locked, is exactly the condition under which diag-001 was killed.
