# 0003 — One uncalibrated check-in threshold of 2.5 everywhere

- **Date:** 12 December 2026
- **Status:** Accepted
- **Approved by:** Aanya, 12 December 2026

## Problem

The codebase held two different check-in thresholds, and which one applied depended on
the caller.

- `DecisionConfig` defaulted to `checkInThreshold = 5.0`, used by any call to
  `DecisionEngine.evaluate(score)` without an explicit config, including three tests.
- `DetectionController` restated the numbers and passed `checkInThreshold = 2.5`.

So identical evidence produced different decisions depending on the entry point. The
architecture's illustrative value (Part VI.5) is 2.5. Nothing in the document supports
5.0; it appears to be a leftover from early standalone work.

## Decision

**`DecisionConfig` defaults to `observationThreshold = 2.0` and
`checkInThreshold = 2.5`. `DetectionController` uses those defaults rather than
restating them. The parameter stays constructor-injectable.**

Three boundary tests in `DecisionEngineTest` were migrated from 4.999999 / 5.0 /
5.000001 to 2.499999 / 2.5 / 2.500001, preserving their intent — the behaviour exactly
at and either side of the default threshold.

Two tests were added: one pinning the default values, one asserting that a standalone
evaluation and the controller reach the same decision for the same score, so the drift
cannot silently return.

## Explicitly recorded as uncalibrated

2.5 is a **development value with no measured meaning**. It is the number the
architecture used to demonstrate arithmetic in Part VI.5, nothing more. Specifically:

- No sensitivity claim attaches to it.
- No false-check-in rate attaches to it.
- Wald's SPRT bounds (A = 4.50, B = -2.29 at alpha = 0.01, beta = 0.10) are starting
  values only. Part VI.2 is explicit that Wald's guarantees assume independent, exact
  LLRs, and ours are neither: the correlation discount and the temporal decay both
  break those assumptions.
- The lambda values fed into the score are synthetic likelihood-inspired numbers, not
  calibrated LLRs from fitted models. Until Part V calibration exists, the score is not
  on a true log-odds scale, so no threshold on it can carry a probabilistic meaning.

The real value comes from Part VI.6 step 3: on validation data, take the highest theta
that still meets the sensitivity target on simulated positives, then confirm false
check-ins per day stay inside the burden budget users set in interviews. If both cannot
be met, report the trade-off curve rather than hiding it.

## What is deliberately preserved

**The distinction between starting a check-in and notifying contacts.** `Decision` has
no "alert contacts" value, and it must never gain one. Part VI.3's invariant is that no
path reaches the circle without passing through a check-in or a cancel window; contact
notification is decided by `VerificationGate` from the person's response or silence.

A higher score must never be able to alert anybody. That is the whole reason the
architecture's two-stage design exists, given the field's measured false-alarm rates
(Bagalà 2012: 3-85 per day; Palmerini 2020: 0.56 per hour). Lowering theta_check makes
the system more talkative to its own user, which Part VI.2 argues is cheap. It must not
make the system more talkative to the family.

`OBSERVE_MORE_CLOSELY` at 2.0 remains a prototype label of ours, not an architecture
state, and triggers nothing.

## Revisit if

Part VI.6 step 3 is run on validation data. At that point replace the default and cite
the data.
