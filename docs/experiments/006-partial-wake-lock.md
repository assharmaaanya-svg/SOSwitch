# Experiment 006 — partial wake lock: retrieval and analysis

- **Experiment run:** 9 December 2026, ~19:10 GST
- **Retrieved and analysed:** 12 December 2026
- **Device:** realme RMX3686 (RE58A6L1), Android 13 / SDK 33, serial IVINSSBYOR6L9LJ7
- **Verdict:** **INCONCLUSIVE, and encouraging.** The run covers 5 minutes of *recorded
  observations* out of a planned 30, its sensor delivery is unexplained and unlike every
  comparison run, and nothing recorded establishes the device was in the intended locked,
  unplugged state. Nothing here suggests the wake lock fails; the data simply cannot
  attribute what it shows.
- **Raw data:** `~/Desktop/SOSwitch-Evidence/2026-12-12-experiment-006-retrieval/raw/`,
  all 12 device session CSVs, set read-only, with `PROVENANCE.txt`, `SHA256SUMS.txt` and
  `analyse.py`. Kept outside Git per the project rule on personal device logs; the
  analysis below is the committed record.
- **Preservation caveat.** Only **byte-count equality** was verified against the device.
  **SHA-256 verification is PENDING**: matching byte counts do not establish
  byte-identical preservation, and the device was unplugged before checksums could be
  taken. `SHA256SUMS.txt` records the preserved copies' checksums so the comparison can be
  completed on reconnection. Until then, preservation rests on the weaker check.
- **This is a preliminary experiment, NOT E1 or E2.**

**Raw data was preserved and byte-verified before any analysis, and the application was
not started, stopped, reinstalled or modified during retrieval.**

## 1. Which file is Experiment 006

Twelve session CSVs were on the device, all from 9 December 2026. Four reproduce the
figures recorded in `CLAUDE.md` §4 **exactly**, which validates the identification method
before it is applied to the unknown file:

| Experiment | File | Recorded figure | Reproduced |
|---|---|---|---|
| 002 | `0d5677b2` | #31 at 1800 s / 105 581 callbacks; #32 at 2004 s / 109 078; interval 204.683 s | yes |
| 003 | `08a1e2b9` | final #12 at 2687 s / 36 002 callbacks; longest gap 673.743 s | yes |
| 004 | `a9458675` | elapsed 60 014, awake 60 014, sleep 0, 3197 callbacks | yes |
| 005 | `1a62a6c9` | elapsed 775 340, awake 120 013, sleep 655 327, 6328 callbacks | yes |

**Experiment 006 is `heartbeat-5f52a463-a3d0-42c3-a229-4e9d5d1955b9.csv`.** It starts at
**19:10:28 GST**, matching the documented "initiated 9 Dec ~19:10 GST", and begins 62
seconds after the APK's `lastUpdateTime` of 19:09:26 — consistent with a fresh install of
the wake-lock build immediately before the run. The single-row session `615b1cf0` at
19:09:31, five seconds after that install, is consistent with the documented
acquire/release smoke test.

## 2. What Experiment 006 contains

```
timestamp,heartbeat,uptime_seconds,motion_samples,elapsed_ms,awake_ms,sleep_ms
2026-12-09T15:10:28.549312Z,1,0,0,11,11,0
2026-12-09T15:11:28.550610Z,2,60,3243,60012,60013,0
2026-12-09T15:12:28.552924Z,3,120,8663,120014,120015,0
2026-12-09T15:13:28.554360Z,4,180,14161,180016,180016,0
2026-12-09T15:14:28.556468Z,5,240,19660,240018,240018,0
2026-12-09T15:15:28.558279Z,6,300,25021,300020,300020,0
```

**What "span" does and does not mean.** The figures below describe **recorded
observations**, not service runtime. The service may have run longer and stopped writing,
or stopped entirely, or been killed; the CSV cannot distinguish these, because it records
no stop event and no exit reason. **Termination reason is an open question**, and
`adb shell dumpsys activity exit-info com.soswitch.app` may still answer it — that check
is pending reconnection.

| Quantity | Value |
|---|---|
| Span of recorded observations | **300.0 s, against a planned 1800 s** |
| Heartbeats recorded / nominal | **6 / 6 = 100%** (see the caveat below) |
| Longest inter-heartbeat gap | **60.002 s** |
| Deep sleep | **0 ms throughout; 0.0% of elapsed time** |
| Clock identity `awake + sleep − elapsed` | 0 ms at every row |
| Callbacks per elapsed second | **83.40** |
| Per-interval delivery | 54.05, **90.33, 91.63, 91.65, 89.35** Hz |

**Heartbeat completeness is NOT sensor coverage.** A delivered heartbeat establishes that
the 60-second handler ran. It says nothing about whether accelerometer events were arriving
between heartbeats, nor whether any were dropped. The two are different quantities and
100% of the first does not imply any particular value of the second. Only the per-sample
timestamp statistics added in schema v3 can speak to delivery continuity, and Experiment
006 has none.

## 3. Comparison with Experiments 003 and 005

| | **003** | **005** | **006** |
|---|---|---|---|
| Start (GST) | 17:43:59 | 18:49:54 | 19:10:28 |
| Schema | legacy 4-column | dual-clock | dual-clock |
| Span | 2687.9 s (44.8 min) | 775.3 s (12.9 min) | **300.0 s (5.0 min)** |
| Heartbeats recorded / nominal | 12 / 45 = **26.7%** | 3 / 13 = **23.1%** | 6 / 6 = **100%** |
| Longest gap | **673.743 s** | **411.556 s** | **60.002 s** |
| Callbacks / elapsed second | 13.39 | 8.16 | **83.40** |
| Callbacks / awake second | not measurable | 52.73 | 83.40 |
| Share of elapsed time asleep | not measurable | **84.5%** | **0.0%** |

On its face this is a dramatic improvement: perfect heartbeat coverage, no gap beyond 60 s,
no deep sleep at all. **It does not establish that the wake lock caused it.**

## 4. Why the wake-lock question remains unanswered

**4.1 The recorded observations are too short to probe the failure the experiment
targets.** 300 s of a planned 1800 s, 16.7%, and whether the *service* ran that long is
unknown. The phenomenon at issue — a 673.7 s gap in 003, a 411.6 s gap in 005 — is
longer than the entire 006 run. A clean five minutes is not evidence about ten-minute
gaps. The 40-minute lock timeout never came near expiring, so even the documented caveat
about analysing the first interval separately does not arise.

**4.2 The sampling rate is anomalous, and it breaks comparability.** 006 delivered
**90.33, 91.63, 91.65 and 89.35 Hz** across four of its five intervals, against a nominal
`SENSOR_DELAY_GAME` target of ~50 Hz. For contrast, Experiment 002 ran at **50.00–50.03
Hz** for its first twelve intervals, and the control session 44 minutes later (`cd2206c2`,
same build, same dual-clock schema, also 5 minutes, also zero sleep) ran at **50.5–54.3
Hz**. Three candidate explanations were checked:

- *Double registration on one instance* — **ruled out by code.** `onStartCommand` wraps
  registration in `if (!running)`, so a repeated start cannot register the listener twice.
- *Double counting across service instances* — **ruled out by code.** `motionSamples` is a
  private per-instance field; `MonitoringState` holds only the published snapshot. A
  leaked listener from the aborted 19:09:31 session would increment that instance's
  counter, not this one's, and each session writes its own UUID-named file.
- *A higher actual delivery rate from the sensor* — **the remaining explanation, with at
  least three distinct candidate causes that this data cannot separate:**
  1. **another sensor client** requesting a faster rate, since the accelerometer is shared
     and the hardware delivers at the fastest rate any client has requested, so every
     listener sees the raised rate;
  2. **device-dependent sampling behaviour** — `SENSOR_DELAY_GAME` is a *hint*, not a
     contract, and a vendor HAL may choose a faster rate or change batching behaviour for
     reasons of its own;
  3. **batched delivery being flushed**, which concentrates callbacks into bursts and
     inflates a per-interval rate computed from counts alone.

A `PARTIAL_WAKE_LOCK` holds the CPU. **It has no mechanism to raise accelerometer delivery
from 54 Hz to 90 Hz**, so whatever caused the elevated rate was not the lock. Beyond that,
**this data cannot identify the cause, and screen state must not be inferred from sampling
frequency** — an earlier draft of this analysis said the rate was "plausibly" an active
screen, which was an inference the evidence does not support and is retracted here. What
the anomaly does establish is that **the sensor stack behaved differently during 006 than
during 002, 003 and 005**, which is enough to break comparability on its own. The first
interval's ordinary 54.05 Hz followed by a jump to ~90 Hz locates the change at about a
minute into the run but says nothing about its cause.

Schema v3 addresses this directly: it records screen state as a *measurement* rather than
an inference, and adds per-sample timestamp statistics so a burst can be told from a
genuinely higher rate.

**4.3 The schema cannot record the test condition.** The columns are
`timestamp,heartbeat,uptime_seconds,motion_samples,elapsed_ms,awake_ms,sleep_ms`. There is
**no column for screen state, charging state, or whether the wake lock was held**, and
`elapsed_ms` is measured from each session's own start, so it cannot detect a reboot
either. The CSV therefore cannot distinguish "the wake lock kept the CPU awake" from "the
device was awake anyway". The `Log.d("SOSwitch", "Wake lock acquired: ...")` line would
have settled it, but the logcat buffer no longer reaches 9 December.

**This is the root cause of the ambiguity, and it is the fixable part.**

## 5. What may and may not be claimed

**May be claimed.** At comparable elapsed times 006 and 005 differ sharply. In 005 deep
sleep began at roughly t = 60 s — by the first logged interval at t = 363.8 s it had
accumulated 303.8 s of sleep against only 60.0 s awake. In 006, at t = 300 s, sleep was
still exactly 0 ms. That difference is real and is in the data.

**May not be claimed.** That the partial wake lock improved background monitoring
reliability. That E1-style coverage was achieved. Any coverage, battery or detection figure
from this run. The run is 16.7% of its planned length, its sensor delivery is
unexplained and unlike every comparison run, and nothing recorded establishes the device
was in the intended locked, unplugged state.

**Experiment 006 is therefore inconclusive, and must be repeated with instrumentation that
records the test condition.** It is not a negative result either: nothing here suggests the
wake lock fails.

## 6. Incidental findings

- **Twelve sessions, six of them one row long** (`49745fa1`, `d2af8ebc`, `cb94ae92`,
  `b84679d6`, `615b1cf0`, and `1a62a6c9` reaching only three). Short aborted runs are
  normal during development, but they mean the directory is not self-describing: nothing
  in a file says which experiment it belongs to. A session-purpose label written into the
  header would remove the guesswork that this retrieval required.
- **`eecc3727` (18:34 GST, 10 rows, legacy schema) is not in the documented log.** It shows
  100% heartbeat coverage over 9 minutes at 50–76 Hz. It sits between the documented 003
  and 004 and appears to be an undocumented intermediate run.
- **002's coverage was 94.1%**, not the implied continuous delivery: 32 of 34 nominal
  heartbeats, with one 204.683 s gap at the end, during which delivery fell to 17.08 Hz.

## 7. Required before Experiment 006 is repeated

The retrieval established that the current instrumentation cannot answer the question the
experiment asks. Repeating the run unchanged would produce another unattributable result.
Minimum additions to the logger schema, each a recorded fact rather than an inference:

| Column | Why |
|---|---|
| `wake_lock_held` | the independent variable. Currently inferable only from a logcat line that no longer exists |
| `screen_on` | section 4.2's confound. Reading it requires no new permission |
| `charging` / `battery_pct` | a charging device does not deep-sleep, and battery change is a stated E2 quantity |
| `boot_id` or absolute `elapsedRealtime` | `elapsed_ms` is session-relative, so a reboot is currently invisible |
| `session_label` | section 6: nothing in a file says which experiment it belongs to |

Backwards readability must be preserved: Experiments 001-003 have four columns, 004-006
have seven, and any new schema is a third generation that the analysis script must continue
to read. `analyse.py` in the evidence archive already handles the four- and seven-column
forms by header inspection.

The repeat run also needs a stated, checkable protocol: start time, screen locked and
confirmed, unplugged and confirmed, battery at start, no interaction for the full 30
minutes, and the file identified by `session_label` rather than by inference from
modification times.