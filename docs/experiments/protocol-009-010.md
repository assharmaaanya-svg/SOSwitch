# Experiments 009 and 010: the reversed pair, with a battery optimisation exemption

Declared on 23 December 2026, before any 009 or 010 data existed, and committed before the
first session started. Approved by Aanya on the same day.

## 1. Why this pair

007 and 008 (`007-008-results.md`) showed two failures. Without the wake lock the service
survived but the phone slept about 80% of the time. With the wake lock the phone never
slept, but the system killed the service about five minutes after the screen went off.
Part VIII expects onboarding to ask the person to exempt SOSwitch from battery
optimisation, so the first thing to test is whether that exemption removes either failure.

The arm order is reversed so that a result cannot be explained only by which arm ran
first, for example by the phone's temperature, battery level or background activity
building up over the evening.

| Session | Label | Wake lock | Exemption |
|---|---|---|---|
| 009 | `exp009-lock_on` | requested | on |
| 010 | `exp010-lock_off` | not requested | on |

## 2. Held constant from 007 and 008

Everything in sections 2 to 7 of `repeat-protocol-007-008.md` still applies, including
Amendment A on survival time, with these differences only:

1. **Battery optimisation exemption on for both arms**, set once by Aanya in the phone's
   settings before 009 and left on until 010 is finished. The heartbeat file records it in
   `ignoring_battery_optimisations` on every row, so it is verified from the data rather
   than assumed.
2. **No other background setting changes.** ColorOS's own auto-launch and background
   activity permissions stay as they are. Their state is photographed or written down
   before 009 only so a later change can be noticed; it is not altered.
3. **Same APK**, `lastUpdateTime` 2026-12-13 19:02:51, checked before each arm.
4. **Both arms start within 10 battery points of each other and at 40% or more.** The phone
   is unplugged only after Start, so the start level is read from the first heartbeat row.
   If the phone is charging between arming and Start, Start is pressed as soon as the arm
   is received, so the level cannot drift as it did in 008.
5. **The comparison window is cut on elapsed time** (commit `7fd6521`): it ends at the first
   heartbeat at or after the cut, and the analyser prints how far past the cut that was.
   This replaces Amendment A's rule of counting heartbeats, which broke in 007.

The planned length is 30 minutes per arm with a 60 second heartbeat, and the denominator is
31 heartbeats, as before. The setup period runs from Start until the screen goes off with
the cable out; the retrieval period runs from reconnection. Neither counts as a deviation.

## 3. Pass and fail criteria, fixed before the data

An arm **passes** only if all four hold over its first 30 minutes of elapsed time, read
with `--window-minutes 30`:

| # | Criterion | Threshold | Why this number |
|---|---|---|---|
| C1 | Service survival | not killed by the system before 30 min | a killed service monitors nothing |
| C2 | Worst heartbeat delay | 5,000 ms or less | E1 asks for 99% heartbeat coverage; a heartbeat more than 5 s late on a 60 s cycle is a missed slot for that purpose |
| C3 | Time asleep at the window row | 1% or less | the dual clock is the primary outcome, and 1% of 30 min is 18 s |
| C4 | Worst gap between sensor events | 1,000 ms or less | M1 looks at six second windows of motion, and a one second hole would corrupt the features around an impact |

An arm **fails** if any criterion is missed. A failure is reported with the criteria it
missed and the measured values, not as a single word.

An arm is **invalid**, which is different from failing, if any of these happen inside the
measurement window: the screen is on outside setup and retrieval with interaction reported,
the phone is on power, the exemption is not recorded as on in every row after the first,
battery saver is on, or the lock state does not match the arm. An invalid arm supports no
claim and is repeated.

Screen wakes that light the screen for about 10.5 seconds with no interaction reported, as
seen in 008, are recorded but do not by themselves invalidate an arm.

These thresholds are engineering choices for a preliminary gate. They are not the E1
targets, and passing them on one phone in one half hour says nothing about 72 hours or
other brands.

## 4. What each outcome would mean

| 009, lock on | 010, lock off | Reading |
|---|---|---|
| passes | passes | the exemption alone may be enough; the lock is not needed, and E1 can be prepared with the exemption and without the lock |
| passes | fails | the exemption stops the kill, and the lock is still needed to stay awake; E1 can be prepared with both |
| fails on C1 | any | the exemption does not stop the five minute kill; the hypothesis that ColorOS kills a lock holder survives, and ColorOS's own settings or an alarm heartbeat are next |
| fails on C2 to C4 | fails | the exemption changes nothing that matters; neither configuration is ready |

Whatever the outcome, this is still one pair on one phone, and the five minute pattern is
only treated as established if 009 is killed at about five minutes after screen off again
or, with the exemption, clearly is not.

## 5. Commands

```bash
tools/device/session.sh check <evidence-folder>      # before each arm
tools/device/session.sh arm exp009                   # or exp010
tools/device/session.sh verify-arm
tools/device/session.sh retrieve <evidence-folder>   # after reconnection, exit history first
python3 -I tools/analyse_heartbeats.py <dir> --planned-minutes 30 --window-minutes 30 --exit-info <exit-info.txt>
```

## 6. Deviation log

| Field | 009 | 010 |
|---|---|---|
| Date and start time (GST) | 23 December 2026, 13:04:55 | 23 December 2026, 14:43:00 |
| Stop time (GST) | none, killed by the system at 13:15:42 | still running at reconnection, 24 December 18:57 |
| Battery at start / end | 80% / 81% at the last heartbeat | 79% / 78% at the window row (46% at reconnection) |
| Exemption recorded on in every row? | yes, 10 of 10 after the first | yes, every row |
| Battery saver on? | no | no |
| Screen locked from (elapsed) | 1.75 min, after setup | 0.26 min |
| USB disconnected from (elapsed) | 1.07 min | 0.16 min |
| Any interaction during the run | none reported | none recorded in the window; Aanya's account still to be confirmed |
| Unattended screen wakes | one, 10.4 s at 5.56 min | none in the window; the first at 48.7 min |
| Survival status and time | killed at 10.78 min, 5.05 min after the last screen-off | unknown, at least 1,694 min |
| `exit-info` result | record at 13:15:42.063, pid 4466, reason 13, subreason 2006, importance 125 | no record |
| C1 / C2 / C3 / C4 | fail / pass / pass / pass | pass / fail / fail / fail |
| Session UUID | 6affc71d-5bef-42ee-90d3-1f67f2249790 | 14ea6ad2-0fe0-49d7-b2da-33aa7318bda4 |
| SHA-256 verified on retrieval? | yes, 30 files | yes, 32 files |
| Other deviations | reconnected at 14:42, after the kill; the first exemption attempt did not take and was redone before arming | reconnected the next day because the phone was unavailable; the window is unaffected |

An empty cell is a missing measurement, not a zero.
