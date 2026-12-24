# Experiments 009 and 010: results

Run on 23 December 2026 on the Realme RMX3686 under `protocol-009-010.md`, which fixed the
pass and fail criteria before any data existed (commit `b9d8ef4`). Same APK as 007 and 008
(`lastUpdateTime` 2026-12-13 19:02:51). The battery optimisation exemption was set by
Aanya in the phone's settings before 009 and left on for both arms. No other background
setting was changed. This is still preliminary feasibility work for E1, one pair on one
phone.

Raw files stay outside Git under `~/Desktop/SOSwitch-Evidence/`:

| Folder | Contents |
|---|---|
| `2026-12-23-settings-before-exemption/` | conditions and background settings before the change |
| `2026-12-23-exp009-lock_on/` | settings after the change, conditions at arming, retrieval after the kill |
| `2026-12-23-exp010-lock_off/` | conditions at arming, conditions and retrieval at reconnection |

Every pulled file matched the phone by SHA-256 (30 files after 009, 32 after 010). The
exit history was saved first each time.

## 1. The exemption itself

| Read from the phone | Before | After |
|---|---|---|
| On the user exemption list (`cmd deviceidle whitelist`) | no | yes |
| `RUN_ANY_IN_BACKGROUND` | default (allow) | allow |
| App standby bucket | 40, rare | 5, exempted |
| `ignoring_battery_optimisations` in the heartbeat file | 0 in 007 and 008 | 1 in every row of 009 and 010 |

The first attempt at the setting did not take: the list opened on its "Not optimized"
view, where SOSwitch did not appear, and the phone still reported no exemption. The second
attempt, through "All apps", did. The change was verified from the phone before 009 was
armed, not assumed.

## 2. Results against the declared criteria

Read with `python3 -I tools/analyse_heartbeats.py <dir> --planned-minutes 30
--window-minutes 30 --exit-info <file>`, using the elapsed-time window of commit `7fd6521`.

| Criterion | Threshold | 009, lock on | 010, lock off |
|---|---|---|---|
| C1 survival | not killed before 30 min | **fail**: killed at 10.78 min | pass: still running after 28.2 h |
| C2 worst heartbeat delay | 5,000 ms or less | 40 ms while alive | **fail**: 490,730 ms |
| C3 time asleep | 1% or less | 0.00% while alive | **fail**: 86.05% at 35.9 min |
| C4 worst sensor gap | 1,000 ms or less | 30 ms while alive | **fail**: 41,521 ms |
| Verdict | | **fails on C1 only** | **fails on C2, C3 and C4** |

Both arms are valid under section 3 of the protocol. In 009 the screen and charger events
all fall in the setup period, and one unattended 10.4 s screen wake happened at 5.6 min.
In 010 the screen went off 15 s after Start and stayed off until 48.7 min, so nothing
happened inside the window at all. The exemption was recorded on in every row of both.

Further figures, for the working log:

| Measure | 009 | 010 |
|---|---|---|
| Start | 23 Dec 13:04:55 | 23 Dec 14:43:00 |
| Battery at start | 80% | 79% |
| Heartbeats with elapsed time within 30 min | 11 of 31, all before the kill | 5 of 31 |
| Asleep at the heartbeat nearest 009's death | 0.00% at 10.00 min | 85.0% at 13.36 min (heartbeat 3) |
| Callbacks per awake second | 71.4 | 72.6 |
| Termination | `reason=13` OTHER KILLS BY SYSTEM, subreason 2006, importance 125 | none; still running at reconnection |
| Kill after last screen-off | **5.05 min** | not applicable |

## 3. What the pair shows

**The exemption does not stop the kill.** 009 died exactly as 008 did, with the same reason
code, and again 5.05 minutes after the screen last went off. That is now three sessions,
diag-001, 008 and 009, killed at 5.05 minutes after screen-off while holding the lock on
battery, and none of the four sessions without the lock or on power was killed. Under the
outcome table declared in section 4 of the protocol, this is the row "fails on C1": the
hypothesis that ColorOS kills a lock holder survives, and the exemption from Android's own
battery optimisation does not reach it.

**The exemption does not keep the phone awake either.** 010 was about as asleep as 007,
86% against 80%, and its heartbeats stalled in the same way. The phone did not enter Doze
until an hour in, so the sleep in the window is ordinary CPU suspend, which no exemption
prevents. An exemption relaxes what Doze restricts (alarms, jobs, network); it does not
stop the processor sleeping when nothing is holding it awake.

**Why the heartbeat stalls.** The awake clock in 010 rises by almost exactly 60 s per row
(60,019, 120,057, 180,072 ms and so on) while real time jumps by five to eight minutes. The
heartbeat is scheduled with `Handler.postDelayed`, and Android measures that delay on
`SystemClock.uptimeMillis()`, the clock that stops while the CPU sleeps. So the service's
heartbeat counts 60 seconds of awake time, not 60 seconds of real time, and the dual clock
shows that directly. This is documented Android behaviour rather than a fault in the phone,
and it means no setting can make the current heartbeat run every real minute while the
phone is allowed to sleep. It also explains why the sensor gaps track the sleep: the
accelerometer is not a wake-up sensor, so its events wait while the CPU sleeps.

## 4. Readiness for E1

**Not ready.** The declared outcome points to the two remaining options from
`007-008-results.md`:

1. **ColorOS's own background and auto-launch permissions.** These may be what governs the
   five minute kill. Only Aanya can change them on the phone, and the change would need its
   own declared pair.
2. **A heartbeat on the real-time clock.** An `AlarmManager` alarm on
   `ELAPSED_REALTIME_WAKEUP` fires in real time and wakes the CPU briefly, so the watchdog
   would see every real minute without holding a lock the whole time. This changes the
   monitoring service and needs a decision record first. It answers the heartbeat problem,
   not continuous motion sensing, which would still need either a lock that survives or a
   wake-up sensor and batching design under Part VIII.

The evidence so far separates two needs that the architecture's E1 target joins: proving
the service is alive every minute, and sampling motion continuously. The first looks
solvable with an alarm heartbeat. The second is blocked on this phone by the kill, and that
is the harder question for E1 across three brands.

## 5. Deviations and anomalies

1. 009 was reconnected at 14:42, an hour after the planned 13:36. It had been killed at
   13:15, so nothing was lost.
2. 010 was reconnected the next day at 18:57 instead of at 15:14 because the phone was not
   available. The first 30 minutes are complete and untouched; the remaining 27.7 hours are
   described below and are not part of the measurement.
3. An app process (pid 12875) started at the 009 retrieval with no service and no session.
   010's service later ran in that process. The cause is unknown; it did not affect either
   window.
4. The unattended screen wakes of about 10.5 s continued in both arms. In 009 one of them
   at 5.6 min reset the screen-off time from which the kill was measured.

## 6. The rest of 010, described only

Over 28.2 hours the session recorded 159 heartbeats of 1,695 nominal (9.4%), was asleep
90.7% of the time, reported Doze in 144 of 159 heartbeats, had a longest heartbeat gap of
7,670 s (2.1 hours), and used 33 battery points with no charger. The lock-off service was
not killed in that time, the same as `15e1f85b` over 89 hours. Screen wakes during this
period were not controlled, so these figures describe the phone left alone, not a protocol
measurement.

## 7. AI assistance

Aanya changed the setting and handled the phone, following step by step instructions. The
protocol, the analysis tool change, the commands, retrieval, checksums and this write-up
were done with Claude.
