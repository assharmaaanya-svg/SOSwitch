# M5 estimator experiments

Reproducible simulation studies behind `docs/specs/m5-routine-model-v2.md` and
`docs/decisions/0001-m5-routine-data-contract-is-inadequate.md`.

These are **simulations on assumed distributions**, not measurements of any person.
No real routine data exists yet. Their purpose is to compare estimators against each
other under stated assumptions, so the choice of estimator is argued rather than
guessed. Nothing here is evidence about SOSwitch's real-world false-alarm rate.

## Running them

Pure Python 3, no dependencies. From the repository root:

```bash
python3 -I eval/m5/coldstart_estimator_comparison.py
```

```bash
python3 -I eval/m5/tail_misspecification_check.py
```

Both fix `SEED = 20261212`, so results are reproducible. Each takes well under a
minute. Runtimes and outputs recorded 12 December 2026.

## What each one answers

**`coldstart_estimator_comparison.py`** — given *n* weeks of data, which estimator of a
per-bin inactivity threshold delivers a realised exceedance probability closest to the
0.01 we aim at, and with what spread? Compares the currently implemented empirical
P99 against three robust log-scale alternatives, including empirical-Bayes shrinkage.
Data are generated from the lognormal model the estimators assume.

**`tail_misspecification_check.py`** — the robust estimator extrapolates into the tail,
so what happens when the real tail is not lognormal? The estimator keeps assuming
lognormal while the data come from Student-t (df 3), Laplace and uniform laws on the
log scale. This measures model bias as distinct from sampling variance, by checking
whether the error shrinks as *n* grows. It does not.

**`episode_dependence_ess.py`** — one sleeping episode contributes an observation to
every hour it spans, and those observations are a near-deterministic function of a
single quantity: when activity last stopped. This measures the resulting loss of
effective sample size by comparing two generating processes with identical per-bin
marginals that differ only in dependence. Added after review item 4.

**`category_structure_comparison.py`** — six pre-registered category structures for
pooling the scale, under three household schedules including one where the assumed
weekend is wrong. Added after review item 3. Candidates were fixed before running and
all are reported.

**`threshold_cap_tradeoff.py`** — does the proposed upper threshold cap help or hurt?
Reports realised exceedance, detection delay and burden, capped against uncapped, over
six distribution families including bimodal and drifting behaviour. Parts C and D add
the tail-resolution limit and what happens when a resolvable quantile is targeted
instead. Added after review item 6.

## Headline results

See the specification for the full tables and the conclusions drawn from them. In
short: pooling the *scale* across related hours is where the variance reduction comes
from, shrinking the *location* adds little, and no estimator supports claiming a
calibrated 1% false-alarm probability at any realistic amount of data.

## `cap_paired_verification.py` — targeted verification, not a study

Added 12 December 2026 for review correction D. Revision 2 of the specification claimed
the capped and uncapped estimators were "identical on every metric in every family". That
was wrong: if the cap binds in 0.2-5.6% of replications then the thresholds differ in at
least those cases, and unchanged aggregate medians establish nothing.

This script does three things and stops. It confirms with a forced-binding control that
`max(raw, FLOOR)` and `min(max(raw, FLOOR), CAP)` are genuinely separate calculation
paths; it counts how many thresholds change and by how much from unrounded paired
differences; and it reports the paired difference in realised exceedance.

Result: 13 to 337 thresholds change per family. Where the cap binds it removes a median
93-193 minutes of detection delay, and up to 2781 minutes, for at most 0.0017 added
exceedance and exactly zero under the bounded family. The corrected conclusion is that the
cap is rarely active and highly consequential when active -- the opposite of "inert".

Same generators, parameters and seed as `threshold_cap_tradeoff.py`, so the numbers line
up with that script's table.

## Standing caveat

Every script here is a simulation on assumed distributions. Each argues that one estimator
or structure beats another under stated assumptions. None says anything about SOSwitch's
real-world false-alarm rate, because no real routine data exists yet.
