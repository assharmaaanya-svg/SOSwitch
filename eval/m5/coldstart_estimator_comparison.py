"""
M5 cold-start estimator comparison.

Question: given n WEEKS of data (so n independent observations per hour-of-week bin),
which estimator of a per-bin upper inactivity threshold behaves best?

Synthetic generative model, stated as an assumption, not a measurement:
  inactivity-gap maxima within a bin are lognormal.
  For bin b in a category: log y ~ Normal(mu_b, sigma), mu_b ~ Normal(mu0, tau).
Positive inactivity durations with a long right tail are plausibly lognormal, but this
has NOT been checked against real routine data. Every number below is therefore a
property of this assumed model, not of any person.

Metric that matters: the REALISED exceedance probability. If the estimated threshold is
T and the truth is lognormal(mu_b, sigma), the real per-observation false-check-in
probability is 1 - Phi((ln T - mu_b)/sigma). We aim at 0.01 and report what we get.
"""
import math, random, statistics

SEED = 20261212
REPS = 5000
BINS_PER_CATEGORY = 6          # e.g. the six weekday morning hours
MU0, TAU, SIGMA = math.log(25.0), 0.35, 0.75   # median gap ~25 min, bin-to-bin spread, within-bin spread
TARGET = 0.01
Z99 = 2.3263478740408408       # Phi^-1(0.99)
MAD_TO_SIGMA = 1.0 / 0.6744897501960817

def phi(x):
    return 0.5 * (1.0 + math.erf(x / math.sqrt(2.0)))

def pctl_linear(v, p):
    """The estimator actually in ResponseTimeCalibration.percentile."""
    s = sorted(v); h = p * (len(s) - 1)
    i = math.floor(h); j = math.ceil(h)
    return s[i] + (h - i) * (s[j] - s[i])

def mad(v, centre):
    return statistics.median([abs(x - centre) for x in v])

def run(n):
    rng = random.Random(SEED + n)
    out = {k: [] for k in ("empirical", "robust_perbin", "robust_pooled_sigma", "shrunk_pooled")}
    for _ in range(REPS):
        mus = [rng.gauss(MU0, TAU) for _ in range(BINS_PER_CATEGORY)]
        logs = [[rng.gauss(m, SIGMA) for _ in range(n)] for m in mus]
        raw  = [[math.exp(x) for x in col] for col in logs]

        # category-level pooled quantities
        centres = [statistics.median(col) for col in logs]
        pooled_sigma = statistics.mean(
            [mad(col, c) * MAD_TO_SIGMA for col, c in zip(logs, centres)]
        ) if n >= 2 else SIGMA
        grand = statistics.mean(centres)
        # empirical-Bayes shrinkage weight: tau^2 / (tau^2 + sigma^2/n)
        within = (pooled_sigma ** 2) / n
        between = max(statistics.variance(centres) - within, 1e-9) if BINS_PER_CATEGORY > 1 else TAU ** 2
        w = between / (between + within)

        for b in range(BINS_PER_CATEGORY):
            mu_b, col_log, col_raw, c = mus[b], logs[b], raw[b], centres[b]

            # 1. empirical P99, exactly as implemented today
            t1 = pctl_linear(col_raw, 0.99)

            # 2. robust log-scale, per bin, no pooling
            s_b = mad(col_log, c) * MAD_TO_SIGMA if n >= 2 else pooled_sigma
            s_b = max(s_b, 1e-6)
            t2 = math.exp(c + Z99 * s_b)

            # 3. robust log-scale, sigma pooled across the category
            t3 = math.exp(c + Z99 * pooled_sigma)

            # 4. shrink the centre towards the category mean, pooled sigma
            t4 = math.exp(w * c + (1 - w) * grand + Z99 * pooled_sigma)

            for key, T in (("empirical", t1), ("robust_perbin", t2),
                           ("robust_pooled_sigma", t3), ("shrunk_pooled", t4)):
                out[key].append(1.0 - phi((math.log(T) - mu_b) / SIGMA))
    return out

print(f"Assumed model: log y ~ N(mu_b, {SIGMA}), mu_b ~ N(ln 25, {TAU}); "
      f"{BINS_PER_CATEGORY} bins/category; {REPS} replications; seed {SEED}")
print(f"Target realised exceedance probability: {TARGET}  (i.e. 1 false check-in per 100 observations)\n")
hdr = f"{'n (weeks)':>9} | {'estimator':<21} | {'median':>8} {'p10':>8} {'p90':>8} | {'x target':>8} | {'P(>3x target)':>13}"
print(hdr); print("-" * len(hdr))
for n in (4, 8, 13, 26, 52, 100):
    res = run(n)
    for key in ("empirical", "robust_perbin", "robust_pooled_sigma", "shrunk_pooled"):
        v = sorted(res[key]); L = len(v)
        med = v[L // 2]; p10 = v[L // 10]; p90 = v[(9 * L) // 10]
        bad = sum(1 for x in v if x > 3 * TARGET) / L
        print(f"{n:>9} | {key:<21} | {med:8.4f} {p10:8.4f} {p90:8.4f} | {med/TARGET:8.2f} | {bad:13.1%}")
    print("-" * len(hdr))
