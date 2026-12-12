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
