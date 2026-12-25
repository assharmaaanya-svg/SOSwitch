# Experiments 011 and 012: results

Run on 25 December 2026 on the Realme RMX3686 under `protocol-011-012.md`, which fixed the
criteria before any data existed (commit `be42ccd`). Same APK as 007 to 010
(`lastUpdateTime` 2026-12-13 19:02:51). The battery optimisation exemption stayed on. The
one change from 009 and 010 was ColorOS's "Allow background activity" switch, turned on by
Aanya on the app's Battery usage page before 011. This is preliminary feasibility work for
E1: one pair on one phone, not a causal result.

Raw files stay outside Git under `~/Desktop/SOSwitch-Evidence/`:

| Folder | Contents |
|---|---|
| `2026-12-24-settings-before-011/` | all readable settings, and the Battery usage page as screenshot and screen text before and after the change |
| `2026-12-25-exp011-lock_on/` | conditions at arming, retrieval while running, retrieval after Stop |
| `2026-12-25-exp012-lock_off/` | conditions at arming, conditions and retrieval at reconnection |

Every pulled file matched the phone by SHA-256 (34, 34 and 36 files). The exit history was
saved first each time.

## 1. The change

| Battery usage switch | Before (001 to 010) | After (011 and 012) |
|---|---|---|
| Allow foreground activity | on | on |
| **Allow background activity** | **off** | **on** |
| Allow auto launch | off | off |

Android's own records did not move: `RUN_ANY_IN_BACKGROUND` stayed `allow`, the standby
bucket stayed 5 and the exemption stayed on. ColorOS keeps this switch in private storage,
which is why the screenshots and screen text are the record of it.

## 2. Results against the declared criteria

| Criterion | Threshold | 011, lock on | 012, lock off |
|---|---|---|---|
| C1 survival | not killed before 30 min | **pass**: stopped by Aanya at 40.1 min, never killed | pass: still running at 56 min |
| C2 worst heartbeat delay | 5,000 ms or less | **pass**: 19 ms | fail: 662,379 ms |
| C3 time asleep | 1% or less | **pass**: 0.00% at 30.006 min | fail: 88.25% at 34.0 min |
| C4 worst sensor gap | 1,000 ms or less | **pass**: 30.1 ms | fail: 33,737 ms |
| Verdict | | **passes** | fails on C2, C3 and C4 |

Both arms are valid. Nobody touched the phone during 011 (Aanya's account and the log
agree); for 012 the log shows no interaction and Aanya's account is still to be recorded.
The screen-on rows in both come from the familiar unattended wakes of about 10.5 seconds,
at 9.5 and 13.9 minutes in 011 and at 24.9 and 32.4 minutes in 012, which the protocol
records without invalidating the arm.

## 3. All six controlled sessions together

Every figure is over the first 30 minutes of elapsed time, taken at the first heartbeat at
or after the cut.

| | 007 | 008 | 009 | 010 | **011** | 012 |
|---|---|---|---|---|---|---|
| Wake lock | off | on | on | off | **on** | off |
| Exemption | off | off | on | on | **on** | on |
| ColorOS background activity | off | off | off | off | **on** | on |
| Survival | ≥ 42.9 min | killed 10.72 min | killed 10.78 min | ≥ 29.5 h | **≥ 40.1 min** | ≥ 56 min |
| Kill after last screen-off | | 5.05 min | 5.05 min | | **none; ran 16+ min past it** | |
| Heartbeats by 30 min, of 31 | 7 | 11, then dead | 11, then dead | 5 | **31** | 5 |
| Worst heartbeat delay | 490 s | 0.014 s | 0.040 s | 491 s | **0.019 s** | 662 s |
| Asleep | 81.2% | 0.0% until dead | 0.0% until dead | 86.1% | **0.0%** | 88.3% |
| Worst sensor gap | 42.2 s | 0.030 s | 0.030 s | 41.5 s | **0.030 s** | 33.7 s |
| Battery at start | 80% | 92% | 80% | 79% | 91% | 100% |

## 4. What the pair shows

**The background switch removed the kill.** Every earlier session that held the lock on
battery was killed 5.05 minutes after its last screen-off. In 011 the last screen-off
inside the window was at 14.0 minutes, and the service was still running, with every
heartbeat on time, 26 minutes after that. This is the outcome row "011 passes" declared in
section 4 of the protocol, and it is the first time a lock-on session has survived on
battery with the screen off.

It also fits the explanation in `009-010-results.md`. The kill was ColorOS acting on its
own restriction of background apps, which Android's battery exemption does not reach and
which reports itself to Android only as `reason=13` OTHER KILLS BY SYSTEM.

**The switch does not stop the phone sleeping.** 012 was asleep 88% of the time, the same
as 007 (81%) and 010 (86%), with the same stalled heartbeat. That was expected, because
the heartbeat is scheduled on a clock that stops while the CPU sleeps; no permission
changes that.

**What this means for E1.** The configuration that passed is: wake lock held, Android
battery exemption on, ColorOS background activity allowed. It is a candidate, not a
result. Before the 72 hour test is built on it:

1. **Repeat 011** with the same settings, so a single run is not carrying the conclusion.
2. **Measure the battery cost.** The gauge did not move enough in 30 minutes to say
   anything, and a lock held for 72 hours is exactly what E2's 8% per day target is about.
   The current lock is acquired with a 40 minute timeout, so the code as it stands would
   also release it partway through any longer run; that is a property of the experiment
   build, not something to change without a decision.
3. **Onboarding has to ask for two settings, not one.** The exemption is a standard
   Android request. The ColorOS switch is not; the person would have to be sent to the app's
   Battery usage page and shown which switch to turn on. Other brands will have their own
   equivalents, which is part of why E1 asks for three brands.

## 5. Deviations and anomalies

1. 011 was reconnected at 11:26, eight minutes after the planned 11:18. Its window was
   complete by then and it was still running.
2. 012 was reconnected at 12:36, 26 minutes after the planned 12:10. Its window was
   complete and it was still running.
3. The battery read 91% when 011 was stopped and 100% at 012's arming eleven minutes
   later, a faster rise than charging normally gives. It stayed at 100% throughout 012.
   Both starts were within the 10 point band.
4. The leftover app process from 23 December (pid 12875) was killed by the system at 03:34
   on 25 December, with no session running in it.
5. Both arms had to be armed twice, because the first arming reached a task in the
   background. The second arming was delivered both times and the label was verified from
   the file.

## 6. AI assistance

Aanya changed the setting, handled the phone and confirmed there was no interaction during
011, following step by step instructions. The protocol, settings records, commands,
retrieval, checksums, analysis and this write-up were done with Claude.
