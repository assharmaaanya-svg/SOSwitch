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

## Headline results

See the specification for the full tables and the conclusions drawn from them. In
short: pooling the *scale* across related hours is where the variance reduction comes
from, shrinking the *location* adds little, and no estimator supports claiming a
calibrated 1% false-alarm probability at any realistic amount of data.
