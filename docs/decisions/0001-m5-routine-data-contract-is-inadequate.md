# 0001 — M5's routine data contract is statistically inadequate and will be redesigned

- **Date:** 12 December 2026
- **Status:** Accepted. Redesign specified in `docs/specs/m5-routine-model-v2.md`;
  **not implemented**, awaiting approval of that specification.
- **Approved by:** Aanya, 12 December 2026
- **Architecture refs:** Part I F5 · Part V M5, D10 · Part VI.5 Example 5 · Part VI.6

## Decision

`RoutineModel` v1 is **not** extended with a full test suite. Its data contract is
replaced first.

Instead of an exhaustive suite, v1 received **targeted characterisation tests** that
separate behaviour expected to survive the redesign from behaviour the redesign is
required to break:
`app/src/test/java/com/soswitch/app/RoutineModelCharacterisationTest.kt`, 16 tests,
split into Part A (stable) and Part B (inadequate, expected to fail after the
redesign). v1 source is untouched.

## Why not write the full suite first

A thorough suite over the current types would have pinned a contract that cannot
express the quantity F5 asks for. The cost of writing it is small; the cost of having
written it is that the redesign then looks like a regression, and there is pressure to
preserve behaviour that should not be preserved. Tests are cheap, lock-in is not.

## The defect

`RoutineObservation(hourOfWeek, inactivityMinutes)` carries **no day or session
identity**. Consequences, each demonstrated by a characterisation test:

| Consequence | Test |
|---|---|
| 100 readings from a single inactivity episode are accepted as a full history, and the "personal 99th percentile" of 218.01 min describes that one episode | `inadequate_oneInactivityEpisodeCanSupplyTheEntireHistory` |
| `minimumSamples = 100` counts readings, so at a one-per-minute cadence the gate opens after ~1.67 weeks — about two Tuesdays — while reporting a sample count of 100 | `inadequate_sampleCountIsReadingsNotDistinctObservationDays` |
| A missing activity anchor must be encoded as `0.0`, which makes the gap 0 forever and silently disables the safety net | `inadequate_aMissingAnchorMustBeEncodedAsZeroWhichSuppressesDetection` |
| Away from home, unknown home context and lost coverage all collapse to one status, so no caller can act correctly on any of them | `inadequate_awayUnknownAndNoCoverageAllCollapseToOneStatus` |
| The history gate is checked first, so context facts are masked | `inadequate_insufficientHistoryMasksAnUnavailableContext` |
| `percentileProbability = 0.0` and `minimumSamples = 1` are accepted | `inadequate_configAcceptsDegenerateSafetyParameters` |

Readings taken a minute apart inside one episode differ by one minute by construction,
so the effective sample size is near one per episode, not sixty. No test suite over
these types fixes that.

## Estimator findings that shaped the redesign

From `eval/m5/`, seed 20261212. Simulations on assumed distributions, not measurements.

1. **The v1 estimator is biased, not merely noisy.** A linear-interpolated empirical
   0.99 quantile is bounded above by the sample maximum, and the maximum of *n* draws
   sits near the `1 − 1/(n+1)` quantile. At 13 weeks of data it delivers **5.7× the
   intended false-check-in rate**; at 100 weeks, still 1.65×.
2. **Per-bin data accrues at one observation per week**, so 100 independent
   observations would take **100 weeks**. Unusable against a May 2027 submission. This
   is why borrowing strength across related hours is mandatory, not an optimisation.
3. **Pooling the scale beats shrinking the location.** Averaging the MAD-based σ across
   a category cuts the p90 realised rate at 13 weeks from 0.1195 to 0.0547.
   Empirical-Bayes shrinkage of the centre on top of that moves the median not at all
   (1.49 vs 1.48 × target) and the p90 only to 0.0508. A median is already well
   estimated from 13 points; a spread is not. This was contrary to expectation and is
   the reason the proposed estimator pools σ and treats shrinkage as optional.
4. **Robust extrapolation trades sampling variance for model bias.** Under a
   Student-t(3) tail the robust estimator sits at 4.17× target at 13 weeks and 4.06× at
   26: the error **does not shrink with more data**. Under a light tail its realised
   exceedance is **zero** — the safety net never fires. Hence the new
   `sanityCapMinutes` upper clamp, and hence §7 of the specification.

## Consequently: no probability claim

**The estimated threshold does not carry a 1% false-alarm probability, or any
probability.** The realised rate is 1.5–6× nominal depending on estimator and sample
size, and under misspecification the error is structural. `z` is a tuning constant, not
a quantile of anything we have verified.

Permitted phrasing is "longer than this person's usual range for this time of week",
plus check-in rates actually measured in trials with Wilson intervals (Part XIV.4).

## Risks accepted

- The routine pathway stays **unarmed for about 13 weeks** per person. It reports
  `INSUFFICIENT_HISTORY` honestly rather than inventing a baseline. For the competition
  this means F5 is demonstrated by replay against synthetic history (Part XIV.2 lists
  exactly that: "Replay of logged activity with an injected gap"), not by a 13-week
  live trial.
- v2 is slower to arm than v1. Deliberate: v1's speed came from counting correlated
  readings as independent observations, which is not speed but error.

## Revisit if

Real routine data shows the lognormal shape assumption is wrong — in which case §6.4 of
the specification says what breaks — or the category structure proves to pool unlike
hours.
