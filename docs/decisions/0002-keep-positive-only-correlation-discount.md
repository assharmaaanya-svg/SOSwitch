# 0002 — Keep the architecture's positive-only correlation discount for now

- **Date:** 12 December 2026
- **Status:** Accepted. The underlying question is open and assigned to calibration.
- **Approved by:** Aanya, 12 December 2026

## Context

`FusionEngine` applies the correlation discount kappa to co-firing **positive**
evidence within a group, and sums **negative** evidence at full weight.

This is faithful to the Part VI.4 reference sketch, where `combine()` filters
`e.lambda > 0` and a separate `sum(negatives(t))` adds the rest raw. That sketch is
labelled UNTESTED in the architecture.

The asymmetry is questionable because Part VI.1 defines `G_response` as "Unlock,
screen use, steps, normal speech" — several signals that one physical act produces at
once, grouped *because* they are correlated. The stated reason for grouping, that
evidence from one physical event must not be counted twice, applies to reassuring
evidence exactly as it applies to worrying evidence.

Measured on synthetic values, with kappa = 0.30 for `G_response`:

| One unlock event observed by three sources | Score contribution |
|---|---|
| Current rule, raw sum of (-3.0, -1.0, -1.0) | **-5.00** |
| Symmetric rule, -3.0 + 0.30 x (-2.0) | **-3.60** |
| Extra suppression from the asymmetry | **1.40 log-odds** |

And the asymmetry can decide an outcome. Taking Part VI.5 Example 1 at t = 45 s, which
scores 2.943859, and adding three weak correlated `G_response` signals of -0.2 each:

| | Score at t = 45 s | Decision at theta_check = 2.5 |
|---|---|---|
| Current rule (subtracts 0.60) | 2.343859 | no check-in |
| Symmetric rule (subtracts 0.32) | 2.623859 | check-in |

theta_check sits between them.

**The direction matters.** Over-weighting "the person is fine" suppresses check-ins,
and a suppressed check-in is a missed emergency. Part VI.2 fixes the cost ordering as
C_falseCheckIn << C_falseAlert << C_miss, so an error that biases towards silence is
the expensive kind.

## Decision

**Keep the positive-only discount unchanged.** Do not introduce symmetric discounting.

Instead:

1. Record the asymmetry in characterisation tests, so it is visible and measured
   rather than accidental, and so that any future change to it fails loudly.
   `app/src/test/java/com/soswitch/app/NegativeEvidenceCorrelationTest.kt`.
2. Carry it as a named empirical research question into calibration (Part VI.6 step 2)
   and the ablations (Part VI.8).

## Why not fix it now

- **It moves the operating point.** As the table shows, it changes real decisions. Any
  change must be re-validated against theta_check, which is itself uncalibrated
  (0003).
- **kappa is not measured yet.** Part VI.6 step 2 estimates kappa by comparing the LLR
  of a joint pattern against the sum of individual LLRs on safe simulated events. We
  have no such data. Applying an unmeasured kappa to negatives would replace a
  documented asymmetry with an undocumented guess.
- **Negative dependence may genuinely differ.** It is not obvious that unlock, screen
  use and steps are as redundant as an IMU impact and its sound. They might be more
  redundant, or less. This is measurable, so it should be measured.
- **Faithfulness is worth something.** Matching the specification keeps the code
  reviewable against the document. Deviating silently is how a project stops being
  defensible.

## How it gets resolved

Add to the Part VI.8 ablation set, reported on the same data:

- (a) single sensor
- (b) naive addition, kappa = 1
- (c) no check-in gate
- (d) the full design, positive-only discount — **current**
- (e) the full design, symmetric discount — **new arm**

Report sensitivity and false contact alerts per 30 days for each, with Wilson 95%
intervals. If (e) is better, change the rule and supersede this record with the
evidence. If it is not, report that too.

## Risks accepted

Until the ablation runs, a cluster of correlated reassuring signals can suppress a
check-in that the architecture's own worked example would have started. On synthetic
evidence this is a 1.40 log-odds effect for one unlock. The prototype is labelled
experimental and is not in protective use, so the risk is to the evaluation rather
than to a person. It must be resolved before any household trial.

## Revisit if

The ablation shows a difference, or calibration produces a measured kappa for
negative-dependence within `G_response`.
