# Experiments 007 and 008: results

Run on 22 December 2026 on the Realme RMX3686, Android 13 (SDK 33), with the schema v4 APK
installed on 13 December 2026 (`lastUpdateTime` 19:02:51). The protocol is
`repeat-protocol-007-008.md`, including Amendment A, and its deviation log (section 10)
was filled in from the device records. This is preliminary feasibility work for E1. It
is one pair on one device on one evening, so nothing here is a causal result.

The raw files stay outside Git under `~/Desktop/SOSwitch-Evidence/`:

| Folder | Contents |
|---|---|
| `2026-12-22-reconnect/` | everything on the phone before 007, with exit history, listing and device SHA-256 |
| `2026-12-22-exp007-lock_off/` | conditions at arming, retrieval while running, and a second retrieval after Stop |
| `2026-12-22-exp008-lock_on/` | conditions at arming and retrieval after the kill |

Every pulled file matched the phone by SHA-256 on every retrieval (24, 26, 26 and 28 files).
The exit history was saved before anything else on each occasion.

## 1. Results

The declared measures, read from the heartbeat files with
`python3 -I tools/analyse_heartbeats.py <dir> --planned-minutes 30 --exit-info <file>`.

| Measure | 007, lock off | 008, lock on |
|---|---|---|
| Lock requested / held | 0 / held in 0 of 12 rows | 1 / held in 10 of 10 rows |
| Survival (Amendment A) | **stopped, at least 42.86 min** | **killed by the system at 10.72 min** |
| Heartbeats within the planned 30 min | 7 of 31 (22.6%) | 11 of 31 (35.5%), all before the kill |
| Heartbeats while the service was alive | 13 over 42.8 min, about 43 expected | 11 of 11 |
| Longest heartbeat interval | 550.3 s | 60.014 s |
| Median heartbeat interval | 203.2 s in the first ten intervals | 60.012 s |
| Scheduling delay, median / p95 / max | 143 / 453 / 490 s | 12 / 14 / 14 ms |
| Asleep, over the planned 30 min | 79.7% at heartbeat 7 (29.5 min) | not applicable, dead after 10.7 min |
| Asleep, over 008's lifetime | 73.1% at heartbeat 4 (11.2 min) | **0.0%** over 10.0 min |
| Callbacks per elapsed second | 15.7 | 85.3 |
| Callbacks per awake second, median | 64.3 | 91.7 |
| Largest gap between sensor events | 42.2 s | 30 ms |
| Battery | 80% to 78% over 40 min | 92% to 91% over 10 min |

## 2. What the numbers mean

**Without the lock the service lives but does not run.** 007 was never killed, but the
phone spent about four fifths of the planned half hour in deep sleep. Heartbeats arrived
up to nine minutes late and sensor events stopped for up to 42 seconds at a time. Only
seven of the 31 heartbeats the protocol counts arrived inside the window.

**With the lock the service runs but does not live.** 008 never slept, every heartbeat was
on time to within 14 ms, and sensor events never paused for more than 30 ms. Then the
system killed it at 10.72 minutes with `reason=13 OTHER KILLS BY SYSTEM`, subreason 2006,
while it was a foreground service (importance 125).

**The kill came 5.05 minutes after the last screen-off.** That is the same figure, to the
hundredth of a minute, as diag-001 on 12 December, which also held the lock on battery.
The two sessions that ran without the lock on battery were not killed: 007 survived until
it was stopped, and session `15e1f85b` (below) ran for 89 hours. diag-002c held the lock
for 16.5 minutes after screen-off but was on USB power, and was not killed. Every session
we have that held the lock, on battery, with the screen off, was killed about five minutes
after the screen went off, and no other session was.

This pattern suggests that ColorOS's power management kills an app that holds a partial
wake lock for about five minutes with the screen off and no charger. It is a hypothesis
drawn from two measured sessions with the lock state recorded (006 and `cd2206c2` died at
about 5.1 minutes too, but their schema does not record whether the lock was held). It
would explain why the wake lock seemed to "fail" in 006: it did not fail to keep the CPU
awake; it may be what got the service killed.

**Battery cannot be compared.** The gauge reports whole percentage points and both arms
moved by one or two, so the difference is within the measurement's resolution. The
protocol's battery comparison is unanswerable at this run length.

## 3. Anomalies and how they were checked

1. **The comparison window rule breaks when heartbeats stall.** Amendment A cuts the
   common window by heartbeat number, so that a few milliseconds of lateness cannot drop
   the boundary row. That correction assumes heartbeats are roughly on time. In 007 they
   were not: heartbeat 11 arrived at 40.8 minutes, so the analyser's "10 minute window"
   for 007 actually covers 40.8 minutes. The table above therefore reports 007 at the
   heartbeat nearest the end of 008's life (heartbeat 4, 11.2 minutes) and labels it so.
   No value was interpolated between heartbeats, because sleep is only measured at a
   heartbeat. The rule needs an amendment before the next pair: cut the window on
   nominal time, take the first heartbeat at or after it, and report its actual time.
   This is a defect in the analysis rule I wrote, found by the data, and it does not
   change any measured value.
2. **Sensor delivery doubled with the lock and the screen off.** 008 ran at 87 to 100
   callbacks per awake second against a requested 50 Hz, as 006 did. 007 ran near 64.
   The cause is still unidentified, and the rate is a hint, never something to infer
   the screen state from.
3. **Two 10.5 second screen wakes in 008 with no interaction reported**, at 1.75 and 5.49
   minutes, and many identical 10.5 second wakes in `15e1f85b`. The identical length
   suggests the phone's own notification lighting rather than a person. They are recorded
   in the deviation log. They matter because the last one moved the screen-off time that
   the five minute pattern is measured from.
4. **A 79 Hz awake stretch at the end of 007**, about two minutes before reconnection with
   the screen still off and no lock held. Something else on the phone woke it. These
   files cannot say what.
5. **Battery start differed by 12 points**, outside the declared 10 point band, because
   the phone kept charging between arming and Start. It is recorded as a deviation.
   Nothing suggests the battery level drives the kill, but a repeat should start both
   arms inside the band.
6. **007 was reconnected at 40.3 minutes rather than 30.** This sits outside the planned
   window and does not affect it.

## 4. Session 15e1f85b, an unplanned long observation

The original 007 attempt of 13 December was never retrieved because the phone became
unavailable. It kept running, lock off, from 13 December 22:39 until the battery ran out
about 89 hours later (battery 100% to 1%, and the boot identifier changed, so the phone
switched off rather than the app being killed). It was not a protocol run: the phone was
used and charged during those days. As a description only:

| Measure | Value |
|---|---|
| Span | 321,698 s, 89.4 hours |
| Heartbeats | 596 of 5,362 nominal (11.1%) |
| Asleep | 88.9% of elapsed time |
| Longest heartbeat gap | 8,342 s, 2.3 hours |
| Device reported idle (Doze) | 461 of 596 heartbeats |
| Termination | unknown, almost certainly the battery dying |

It shows on a much longer scale what 007 showed in half an hour. Without the lock the
service is not killed, but the phone spends most of its time asleep and the 60 second
heartbeat can stop for hours.

## 5. Is the project ready for the 72 hour E1 experiment?

**No.** E1's target is at least 99% heartbeat coverage after onboarding (Part XVII,
page 49 to 50). Neither configuration comes close:

| Configuration | Coverage seen | What stops it |
|---|---|---|
| Lock off | 22.6% (007, 30 min); 11.1% (`15e1f85b`, 89 h) | deep sleep and Doze delay the heartbeat and the sensor |
| Lock on, battery | 100% while alive, but dead after about five minutes of screen-off | the system kills the service |

Running E1 now would measure a known failure for three days. The next step is to find a
configuration that survives and stays awake, and that is a decision for Aanya, because
each candidate changes a device setting or the architecture's monitoring design:

1. **Exempt SOSwitch from battery optimisation** (`ignoring_battery_optimisations`, already
   recorded in the schema) and repeat the pair. Part VIII expects onboarding to ask for
   this, so it is in scope. It changes a device setting and must apply to both arms.
2. **ColorOS's own background and auto-launch permissions** for the app, which `adb`
   cannot reach and only Aanya can set on the phone.
3. **A wake-up heartbeat alarm** (`setExactAndAllowWhileIdle`) instead of the handler, so
   the watchdog survives Doze without a continuous lock. This is a code change to the
   monitoring service and needs its own decision record.

A second pair with the arm order reversed is still needed before the five minute pattern
is treated as real, and it can run alongside option 1.

## 6. AI assistance

The experiment was run by Aanya on her phone, following instructions given step by step.
The commands, retrieval, checksums, analysis and this write-up were done with Claude.
