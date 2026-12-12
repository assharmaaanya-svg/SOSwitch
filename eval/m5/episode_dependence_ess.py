"""
Effective sample size of a pooled-scale estimate when observations come from
inactivity EPISODES rather than from independent hourly draws.

Reviewer's point (M5 review item 4): one seven-hour sleeping episode contributes an
observation to seven hourly categories without representing seven independent
behavioural events. This quantifies the cost.

ANALYTIC EXPECTATION, stated before running so the simulation can refute it.

Let an episode begin at S (the moment activity last stopped) and end at W. For an hour
bin k lying ENTIRELY inside [S, W], the largest elapsed gap reached within that hour is
attained at the hour's end:

    y_k = (end of hour k) - S

Across nights (end of hour k) is a CONSTANT, so y_k varies only through S. For two
fully covered bins j, k:

    Var(y_j) = Var(y_k) = Var(S)    Cov(y_j, y_k) = Var(S)    corr = 1

The hourly observations from one night are a deterministic affine function of ONE random
quantity. A dispersion estimate pooled across B such bins should therefore show no
variance reduction over a single bin, giving

    effective independent observations = number of NIGHTS, not nights x B.

METHOD. Two generating processes with IDENTICAL per-bin marginals, differing only in
dependence:

  episode   one (S, W) per night, shared by every bin that night covers
  control   an independent (S, W) drawn separately for each bin

Same marginals means the pooled estimator has the same expectation in both arms, so the
difference in spread isolates the dependence. Comparison uses the RELATIVE spread
sd/mean, which is scale-free, so arms whose true sigma differs (night versus daytime)
stay comparable. Since the standard error of a dispersion estimate scales as
1 / sqrt(total observations),

    N_eff = (n x B) x ( relsd_control / relsd_arm )^2

A fully dependent night gives sd_episode / sd_control = sqrt(B), hence N_eff = n.

Pure Python 3, no dependencies. Seed fixed.
"""
import math, random, statistics

SEED = 20261212
REPS = 4000
MAD_TO_SIGMA = 1.0 / 0.6744897501960817

S_MEAN, S_SD = -60.0, 45.0        # last activity about 23:00
W_MEAN, W_SD = 420.0, 60.0        # wake about 07:00
NIGHT_BINS = list(range(0, 7))    # 00:00-01:00 .. 06:00-07:00
B = len(NIGHT_BINS)
DAY_MEDIAN, DAY_SIGMA = 25.0, 0.75

def mad_sigma(v):
    c = statistics.median(v)
    return statistics.median([abs(x - c) for x in v]) * MAD_TO_SIGMA

def covered(k, S, W):
    """y for bin k under episode (S, W), or None if the episode misses the bin."""
    lo, hi = k * 60.0, (k + 1) * 60.0
    if S <= lo and W >= hi:   return hi - S
    if lo < W < hi:           return max(W - S, 1.0)
    if lo < S < hi:           return max(hi - S, 1.0)
    return None

def night(rng):
    S, W = rng.gauss(S_MEAN, S_SD), rng.gauss(W_MEAN, W_SD)
    return {k: y for k in NIGHT_BINS if (y := covered(k, S, W)) is not None}

def night_independent(rng):
    """Same marginal per bin, but a fresh episode for each bin."""
    out = {}
    for k in NIGHT_BINS:
        S, W = rng.gauss(S_MEAN, S_SD), rng.gauss(W_MEAN, W_SD)
        y = covered(k, S, W)
        if y is not None: out[k] = y
    return out

def day(rng):
    return {k: math.exp(math.log(DAY_MEDIAN) + DAY_SIGMA * rng.gauss(0, 1))
            for k in NIGHT_BINS}

def pooled(per_bin):
    est = [mad_sigma(v) for v in per_bin.values() if len(v) >= 2]
    return statistics.mean(est) if est else None

def spread(n, gen):
    rng = random.Random(SEED)
    vals = []
    for _ in range(REPS):
        per_bin = {k: [] for k in NIGHT_BINS}
        for _ in range(n):
            for k, y in gen(rng).items():
                per_bin[k].append(math.log(y))
        p = pooled(per_bin)
        if p is not None and p > 0: vals.append(p)
    return statistics.mean(vals), statistics.stdev(vals)

print(f"Seed {SEED}, {REPS} replications, {B} night bins (00:00-07:00).")
print("Pooled estimator: mean over bins of MAD(log y)/0.6745.\n")

print("A. Correlation between hourly observations WITHIN one night")
print("   (paired by night; a night counts only if it covers both bins)")
rng = random.Random(SEED + 1)
nights = [night(rng) for _ in range(6000)]
for a, b in ((2, 3), (1, 5), (0, 6), (3, 4)):
    xy = [(d[a], d[b]) for d in nights if a in d and b in d]
    xs, ys = [p[0] for p in xy], [p[1] for p in xy]
    mx, my = statistics.mean(xs), statistics.mean(ys)
    cov = sum((x - mx) * (y - my) for x, y in xy) / (len(xy) - 1)
    r = cov / (statistics.stdev(xs) * statistics.stdev(ys))
    print(f"   corr(bin {a}, bin {b}) = {r:+.4f}   over {len(xy)} shared nights")
print()

print("B. Does pooling across night bins reduce the spread of the sigma estimate?")
hdr = (f"{'nights':>6} | {'generation':<22} | {'obs':>5} | {'mean s':>7} | "
       f"{'sd of s':>8} | {'rel sd':>7} | {'N_eff':>6} | {'per bin':>7}")
print(hdr); print("-" * len(hdr))
for n in (13, 26, 52):
    m_c, s_c = spread(n, night_independent)      # control
    m_e, s_e = spread(n, night)                  # episode
    m_d, s_d = spread(n, day)                    # daytime, separate episodes per bin
    for label, m, s in (("episode: 1 night -> 7 bins", m_e, s_e),
                        ("control: independent", m_c, s_c),
                        ("daytime short episodes", m_d, s_d)):
        neff = (n * B) * ((s_c / m_c) / (s / m)) ** 2
        print(f"{n:>6} | {label:<22} | {n*B:>5} | {m:7.4f} | {s:8.5f} | "
              f"{s/m:7.4f} | {neff:6.1f} | {neff/B:7.1f}")
    print("-" * len(hdr))
print("N_eff = equivalent number of INDEPENDENT bin-observations, calibrated so the")
print("control arm reads its nominal n x B. 'per bin' divides by B for comparison with n.")
