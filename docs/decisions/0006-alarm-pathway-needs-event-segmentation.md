# 0006 — The alarm pathway needs beep-event segmentation, not frame counting

- **Date:** 12 December 2026
- **Status:** Accepted. Design pending; parameters provisional until E6.
- **Approved by:** Aanya, 12 December 2026

## Problem

Architecture Part IV.2 requires, beyond the classifier score, "at least N repetitions
within a 10 s window (illustrative: N = 3)" and warns explicitly that "a single beep
from the TV should not count".

`AlarmPatternDetector` counts **distinct exact millisecond timestamps**. It has no
notion of a physical beep: no minimum temporal separation, no onset or offset, no
merging of consecutive positive classifier frames. It diverges from the requirement in
both directions, and both are now pinned in
`app/src/test/java/com/soswitch/app/AlarmSegmentationCharacterisationTest.kt`:

- **One beep can satisfy the rule.** A 0.96 s YAMNet patch advanced by a 10 ms hop
  produces many consecutive positive frames for a single beep. Three timestamps 10 ms
  apart pass today. A real residential smoke alarm's T3 pattern beeps roughly once a
  second, so genuine beeps are hundreds of milliseconds apart — but the current rule
  returns true for both cases and cannot tell them apart.
- **Genuine beeps can be rejected.** Two observations landing on the same millisecond
  collapse under `distinct()`, so three real detections can count as two.

CLAUDE.md records the same gap: "predictions for one physical beep may be counted
multiple times".

## Decision

**Replace timestamp counting with explicit beep-event segmentation before the alarm
pathway is used for anything beyond synthetic tests.**

A positive classifier prediction is a *frame observation*, not a beep. The design must
define, and name as provisional:

1. **Frame-to-event grouping.** Consecutive positive frames separated by less than a
   gap parameter belong to one beep event. Onset is the first frame of a run; offset is
   the first frame after it that falls below the score threshold for longer than a
   hangover parameter.
2. **Minimum event duration and maximum event duration.** A beep has physical
   duration; a one-frame blip and a thirty-second continuous tone are both not-a-beep
   and must be rejected or handled separately.
3. **Minimum separation between successive events**, so that one sound cannot produce
   two events.
4. **Idempotent event identity**, so the same physical beep observed twice by a
   retried or overlapping analysis window is not two events. The existing
   `lastConsumedAlarmBeepMs` watermark in `DetectionController` operates on timestamps;
   it must operate on event identities instead.
5. **Bounded storage.** The beep-time list is currently passed in whole by the caller
   with no bound. A ring buffer sized from the window is required.

Every numeric parameter above is **provisional and uncalibrated** until measured
against representative alarm recordings in E6 (test button and recorded playback at
2 / 5 / 8 m, TV on and off, safe volume; target: >= 95% of 10 s alarm episodes detected
at <= 5 m, no TV false positives in 24 h). A plausible starting separation is of the
order of 200 ms, from the T3 pattern's roughly 1 Hz beep rate — but that is reasoning
from the pattern specification, not a measurement, and must not be reported as one.

## Also recorded

- The window is **inclusive at both ends**, so it spans 10001 ms rather than the 10 s
  of Part IV.2. Harmless, but it should be stated rather than discovered.
- `DetectionResult.decision` reports the fusion label while the alarm path sets the
  state to `CHECK_IN` independently of the fusion threshold, so the returned decision
  can read `CONTINUE_MONITORING` during an alarm-triggered check-in. The fix is to
  surface the reason and the action taken, not to bend the fusion label.
- **No smoke or fire detection is claimed.** The pathway recognises an alarm *sound*
  that already exists. Part I is explicit: "Alarm (alarm must exist)".

## Revisit

When E6 runs. Until then the alarm pathway's parameters carry no validated meaning.
