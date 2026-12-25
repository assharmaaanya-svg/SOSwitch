# Experiments 011 and 012: ColorOS background activity permission

Declared on 24 December 2026, before any 011 or 012 data existed, and committed before the
first session started. Approved by Aanya on the same day ("Proceed with option 1").

## 1. Why this pair

009 and 010 showed that Android's battery optimisation exemption changes neither failure:
the lock-on arm is still killed 5.05 minutes after the last screen-off, and the lock-off
arm still sleeps about 86% of the time (`009-010-results.md`). The kill carries
`reason=13` OTHER KILLS BY SYSTEM, which Android uses for kills it did not make through
its own memory or battery rules, so the next suspect is ColorOS's own per-app power
controls. Realme phones show these on the app's "Battery usage" page as separate switches,
usually "Allow background activity", "Allow foreground activity" and "Allow auto launch".

This pair changes **one** of them, background activity, and nothing else. Auto-launch is
left as it is, so that any change can be attributed to the one switch. Auto-launch governs
whether the app may be started by the system or other apps, so it is the more likely
candidate for restarts than for kills, and it is the natural next single change if this
pair does not help.

## 2. What changes and what is held constant

| | 009 and 010 | 011 and 012 |
|---|---|---|
| APK | 2026-12-13 19:02:51 | same |
| Battery optimisation exemption | on | **on, unchanged** |
| ColorOS "Allow background activity" | as found | **on** |
| ColorOS "Allow auto launch" | as found | **as found, unchanged** |
| Any other ColorOS switch | as found | as found, unchanged |
| Arm order | lock on, then lock off | same order |

The order is kept the same as 009 and 010, not reversed, so that 011 differs from 009 and
012 from 010 in the background setting alone. 009 and 010 already reversed the order of
007 and 008, so an order effect has been checked once.

**How the setting is verified.** ColorOS keeps these switches in private storage that
`adb` cannot read; the system services `athenaservice`, `oplus_freeze`, `hans`,
`OPLUSExService`, `oplus_accesscontrol` and `power_monitor` were searched on 24 December
and none reports SOSwitch. So the state of every switch on the Battery usage page is
recorded by screenshot before the change and again after it, and again after 012. The
screenshots are evidence and stay outside Git with the rest.

## 3. Pass and fail criteria, fixed before the data

The same four criteria as `protocol-009-010.md`, read with `--window-minutes 30` and the
elapsed-time window of `7fd6521`:

| # | Criterion | Threshold |
|---|---|---|
| C1 | Service survival | not killed by the system before 30 min |
| C2 | Worst heartbeat delay | 5,000 ms or less |
| C3 | Time asleep at the window row | 1% or less |
| C4 | Worst gap between sensor events | 1,000 ms or less |

An arm passes only if all four hold. The rules for an invalid arm are the same as in
section 3 of `protocol-009-010.md`, with one addition: an arm is invalid if the after
screenshots show any switch other than background activity changed.

Because the heartbeat is scheduled on `Handler.postDelayed`, which stops while the CPU
sleeps (`009-010-results.md` section 3), a lock-off arm can only pass C2 to C4 if the
phone stops sleeping. That is not expected from a permission change. 012 is run anyway,
because a lock-off arm is the only way to see whether the switch changes how much the
phone sleeps, and to check that it does not make anything worse.

## 4. What each outcome would mean

| 011, lock on | 012, lock off | Reading |
|---|---|---|
| passes | any | the background switch stops the kill; the lock-on configuration becomes the candidate for E1 preparation, after a repeat |
| fails C1, killed about 5 min after screen-off | fails | the switch does not stop the kill; auto-launch is the next single change, then the alarm heartbeat |
| fails C1, killed at a clearly different time | any | the switch changes the kill policy without removing it; report the new timing and repeat before reading more into it |
| survives but fails C2 to C4 | any | something new is happening; investigate before any further change |

"About five minutes" means 4.5 to 5.5 minutes after the last screen-off, declared here so the
reading cannot be stretched afterwards. One pair is not causal proof; a pass in 011 is
repeated before E1 is built on it.

## 5. Conditions

As in sections 2 and 4 of `protocol-009-010.md`: phone charged to at least 40% before
011, both arms within 10 battery points of each other, Start pressed as soon as the arm is
received, cable out and screen locked straight after, phone face up on the same still
table, no interaction until reconnection, and at least 10 minutes between arms. 011 is
reconnected at 30 minutes or later; 012 should be reconnected close to 30 minutes.

## 6. Deviation log

| Field | 011 | 012 |
|---|---|---|
| Date and start time (GST) | 25 December 2026, 10:47:25 | 25 December 2026, 11:39:25 |
| Stop time (GST) | 11:27:33, Stop pressed after reconnection | still running at reconnection, 12:36 |
| Battery at start / end | 91% / 90% | 100% / 100% |
| Exemption recorded on in every row? | yes, 30 of 30 in the window | yes, every row |
| Battery usage switches before (screenshot) | foreground on, background off, auto launch off | as after 011 |
| Battery usage switches after (screenshot) | foreground on, background on, auto launch off | not re-captured yet |
| Screen locked from (elapsed) | 0.26 min | 0.42 min |
| USB disconnected from (elapsed) | 0.24 min | 0.39 min |
| Any interaction during the run | none, confirmed by Aanya | none in the log; Aanya's account to be recorded |
| Unattended screen wakes | 10.5 s at 9.5 and 13.9 min | 10.5 s at 24.9 and 32.4 min |
| Survival status and time | stopped, at least 40.1 min | unknown, at least 56.3 min |
| Kill after last screen-off | none; still running 26 min after the last screen-off in the window | not applicable |
| C1 / C2 / C3 / C4 | pass / pass / pass / pass | pass / fail / fail / fail |
| Session UUID | 440cb49b-7d4a-4b01-82bc-e76a4f67e847 | 3c9d8482-74e7-4f42-8e16-d3cde6d78704 |
| SHA-256 verified on retrieval? | yes, 34 files, twice | yes, 36 files |
| Other deviations | reconnected 8 min late; armed twice because the first arming reached a background task | reconnected 26 min late; battery read 100% after 91% eleven minutes earlier; armed once |

An empty cell is a missing measurement, not a zero.
