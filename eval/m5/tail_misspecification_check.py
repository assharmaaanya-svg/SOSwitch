"""
Misspecification check for the M5 robust log-scale estimator.

The robust estimator exp(median(log y) + z99 * sigma_hat) EXTRAPOLATES into the tail,
which is its advantage over the empirical percentile (it is not bounded by the sample
maximum) and also its risk: if the real tail is heavier or lighter than lognormal, the
extrapolation is wrong in a way more data will not fix.

Here the ESTIMATOR still assumes lognormal, but the DATA come from heavier- and
lighter-tailed laws on the log scale. n = 13 weeks (one quarter) and n = 26 weeks.
"""
import math, random, statistics

SEED = 20261212
REPS = 4000
BINS = 6
MU0, TAU, SIGMA = math.log(25.0), 0.35, 0.75
TARGET = 0.01
Z99 = 2.3263478740408408
MAD_TO_SIGMA = 1.0 / 0.6744897501960817

def pctl_linear(v, p):
    s = sorted(v); h = p * (len(s) - 1)
    i = math.floor(h); j = math.ceil(h)
    return s[i] + (h - i) * (s[j] - s[i])

def mad(v, c):
    return statistics.median([abs(x - c) for x in v])

def student_t(rng, df):
    """Standardised Student-t: heavier tails than normal."""
    z = rng.gauss(0.0, 1.0)
    chi = sum(rng.gauss(0.0, 1.0) ** 2 for _ in range(df))
    t = z / math.sqrt(chi / df)
    return t / math.sqrt(df / (df - 2.0))      # unit variance

def laplace(rng):
    u = rng.random() - 0.5
    return -math.copysign(math.log(1 - 2 * abs(u)), u) / math.sqrt(2.0)

def uniform_light(rng):
    return (rng.random() - 0.5) * math.sqrt(12.0)   # unit variance, bounded tails

LAWS = {
    "normal (correct)":      (lambda rng: rng.gauss(0.0, 1.0), lambda p: 2.3263478740408408),
    "Student-t df=3 (heavy)": (lambda rng: student_t(rng, 3), None),
    "Laplace (heavy)":        (laplace, None),
    "uniform (light)":        (uniform_light, None),
}

def true_q99(draw, rng):
    """Monte-Carlo the true 0.99 quantile of the standardised law."""
    s = sorted(draw(rng) for _ in range(400000))
    return s[int(0.99 * len(s))]

def run(n, name, draw, q99_true):
    rng = random.Random(SEED + n)
    exceed = {"empirical": [], "robust_pooled_sigma": []}
    for _ in range(REPS):
        mus = [rng.gauss(MU0, TAU) for _ in range(BINS)]
        logs = [[m + SIGMA * draw(rng) for _ in range(n)] for m in mus]
        raw = [[math.exp(x) for x in col] for col in logs]
        centres = [statistics.median(c) for c in logs]
        pooled = statistics.mean([mad(c, m) * MAD_TO_SIGMA for c, m in zip(logs, centres)])
        for b in range(BINS):
            mu_b = mus[b]
            t_emp = pctl_linear(raw[b], 0.99)
            t_rob = math.exp(centres[b] + Z99 * pooled)
            for key, T in (("empirical", t_emp), ("robust_pooled_sigma", t_rob)):
                # realised exceedance = P(log y > log T) under the TRUE law
                z = (math.log(T) - mu_b) / SIGMA
                exceed[key].append(1.0 - frac_below(z, name))
    return exceed

# precompute standardised-law CDFs by simulation, once
_rng = random.Random(7)
_TABLES = {}
for nm, (dr, _) in LAWS.items():
    _TABLES[nm] = sorted(dr(_rng) for _ in range(200000))

def frac_below(z, name):
    tab = _TABLES[name]
    lo, hi = 0, len(tab)
    while lo < hi:
        mid = (lo + hi) // 2
        if tab[mid] < z: lo = mid + 1
        else: hi = mid
    return lo / len(tab)

print(f"Estimator always assumes lognormal. Data law varies. {REPS} reps, seed {SEED}.")
print(f"True 0.99 quantile of each standardised law (simulated):")
for nm in LAWS:
    tab = _TABLES[nm]; print(f"  {nm:<24} z0.99 = {tab[int(0.99*len(tab))]:.3f}")
print()
hdr = f"{'n':>4} | {'data law':<24} | {'estimator':<20} | {'median exc':>10} {'p90 exc':>9} | {'x target':>8}"
print(hdr); print("-" * len(hdr))
for n in (13, 26):
    for nm, (dr, _) in LAWS.items():
        ex = run(n, nm, dr, None)
        for key in ("empirical", "robust_pooled_sigma"):
            v = sorted(ex[key]); L = len(v)
            med = v[L//2]; p90 = v[(9*L)//10]
            print(f"{n:>4} | {nm:<24} | {key:<20} | {med:10.4f} {p90:9.4f} | {med/TARGET:8.2f}")
    print("-" * len(hdr))
