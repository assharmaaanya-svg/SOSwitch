"""
Pre-registered comparison of category structures for pooling the SCALE in M5.

Candidates were fixed BEFORE running (review item 3), and the full set is reported
whatever the outcome, so a structure is not selected merely because it looked good on
one simulation.

  C1  per bin                        168 categories, no pooling
  C2  hour-of-day                     24 categories, pools one hour across the 7 days
  C3  day-type x hour-of-day          48 categories
  C4  day-type x part-of-day           8 categories
  C5  part-of-day                      4 categories
  C6  global                           1 category

PREDICTION, recorded before running, from eval/m5/episode_dependence_ess.py: C2 and C3
should beat C4 and C5 at equal category size, because pooling one hour ACROSS DAYS
draws on separate inactivity episodes, whereas pooling adjacent hours within a
part-of-day draws repeatedly on the SAME overnight episode and is therefore worth about
a fifth of its nominal count.

Data are generated from an episode process, not from independent per-bin draws, so that
within-night dependence is present and the prediction can fail.

Scenarios (review item 3: account for UAE patterns without assuming every household
shares a schedule):
  uae_sat_sun     household rests Sat/Sun; day-type categories assume Sat/Sun  (correct)
  household_fri_sat household rests Fri/Sat; categories still assume Sat/Sun  (misspecified)
  no_weekly_pattern retired person, every day alike; day-type split is pure overhead

Metric: realised exceedance probability per armed bin, against a target of 0.01.
Also reported: relative bias of the pooled scale estimate, which is where coarse
pooling is expected to pay for its lower variance.

Pure Python 3, no dependencies. Seed fixed. Runtime about a minute.
"""
import math, random, statistics, bisect

SEED = 20261212
REPS = 300
N_WEEKS = 13
REFERENCE_DRAWS = 8000
Z99 = 2.3263478740408408
MAD_TO_SIGMA = 1.0 / 0.6744897501960817
TARGET = 0.01

# ---- generative model -------------------------------------------------------
# Rest days sleep later and longer. Active days have shorter daytime gaps.
REST_NIGHT  = dict(s_mean=-30.0, s_sd=55.0, w_mean=480.0, w_sd=75.0)
ACTIVE_NIGHT = dict(s_mean=-75.0, s_sd=40.0, w_mean=390.0, w_sd=50.0)
# daytime log-median by hour, and within-bin log sd by part of day
def day_log_median(hour, resting):
    base = math.log(22.0 if not resting else 34.0)
    if 8 <= hour < 12:  return base
    if 12 <= hour < 15: return base + 0.30      # quieter after lunch
    if 15 <= hour < 18: return base
    return base + 0.15                           # evening
def day_log_sd(hour):
    return 0.80 if hour >= 18 else 0.65

PART = lambda h: 0 if h < 6 else 1 if h < 12 else 2 if h < 18 else 3
NIGHT_HOURS = set(range(0, 8))

def rest_days(scenario):
    if scenario == "uae_sat_sun":        return {5, 6}   # Sat, Sun (Mon=0)
    if scenario == "household_fri_sat":  return {4, 5}   # Fri, Sat
    return set()                                          # no weekly pattern

def one_week(rng, scenario):
    """-> {hourOfWeek: y}. Night bins of a day share one episode."""
    rest = rest_days(scenario)
    out = {}
    for d in range(7):
        resting = d in rest
        cfg = REST_NIGHT if resting else ACTIVE_NIGHT
        S = rng.gauss(cfg["s_mean"], cfg["s_sd"])
        W = rng.gauss(cfg["w_mean"], cfg["w_sd"])
        for h in range(24):
            how = d * 24 + h
            if h in NIGHT_HOURS:
                lo, hi = h * 60.0, (h + 1) * 60.0
                if S <= lo and W >= hi:   y = hi - S
                elif lo < W < hi:         y = max(W - S, 1.0)
                elif lo < S < hi:         y = max(hi - S, 1.0)
                else:                     y = math.exp(day_log_median(h, resting)
                                                       + day_log_sd(h) * rng.gauss(0, 1))
            else:
                y = math.exp(day_log_median(h, resting) + day_log_sd(h) * rng.gauss(0, 1))
            out[how] = y
    return out

# ---- category maps ----------------------------------------------------------
def cat_maps(scenario_assumed_rest={5, 6}):
    m = {}
    m["C1 per bin"]              = lambda how: how
    m["C2 hour-of-day"]          = lambda how: how % 24
    m["C3 daytype x hour"]       = lambda how: (how % 24, (how // 24) in scenario_assumed_rest)
    m["C4 daytype x part-of-day"] = lambda how: (PART(how % 24), (how // 24) in scenario_assumed_rest)
    m["C5 part-of-day"]          = lambda how: PART(how % 24)
    m["C6 global"]               = lambda how: 0
    return m

# ---- true marginals, for realised exceedance --------------------------------
def reference(scenario):
    rng = random.Random(SEED + 99)
    cols = {how: [] for how in range(168)}
    for _ in range(REFERENCE_DRAWS):
        for how, y in one_week(rng, scenario).items():
            cols[how].append(y)
    for how in cols: cols[how].sort()
    return cols

def exceedance(ref_col, T):
    i = bisect.bisect_right(ref_col, T)
    return 1.0 - i / len(ref_col)

# ---- run --------------------------------------------------------------------
print(f"Seed {SEED}; {REPS} replications; n = {N_WEEKS} weeks; target exceedance {TARGET}")
print(f"Reference marginals from {REFERENCE_DRAWS} simulated weeks per scenario.")
print("Estimator: threshold_b = exp( median(log y_b) + z99 * pooled_sigma(category(b)) )\n")

for scenario in ("uae_sat_sun", "household_fri_sat", "no_weekly_pattern"):
    ref = reference(scenario)
    true_sigma = {how: statistics.stdev([math.log(v) for v in ref[how][::8]])
                  for how in range(168)}
    maps = cat_maps()
    acc = {name: [] for name in maps}
    sbias = {name: [] for name in maps}
    rng = random.Random(SEED)
    for _ in range(REPS):
        weeks = [one_week(rng, scenario) for _ in range(N_WEEKS)]
        logs = {how: [math.log(w[how]) for w in weeks] for how in range(168)}
        centre = {how: statistics.median(logs[how]) for how in range(168)}
        per_bin_sigma = {}
        for how in range(168):
            c = centre[how]
            per_bin_sigma[how] = statistics.median(
                [abs(x - c) for x in logs[how]]) * MAD_TO_SIGMA
        for name, f in maps.items():
            buckets = {}
            for how in range(168):
                buckets.setdefault(f(how), []).append(per_bin_sigma[how])
            pooled = {k: statistics.mean(v) for k, v in buckets.items()}
            for how in range(168):
                s = max(pooled[f(how)], 1e-6)
                T = math.exp(centre[how] + Z99 * s)
                acc[name].append(exceedance(ref[how], T))
                sbias[name].append(s / true_sigma[how] - 1.0)
    print(f"--- scenario: {scenario} ---")
    hdr = (f"  {'structure':<24} | {'cats':>4} | {'median exc':>10} {'p90 exc':>8} | "
           f"{'x target':>8} | {'scale bias':>10}")
    print(hdr); print("  " + "-" * (len(hdr) - 2))
    for name in maps:
        v = sorted(acc[name]); L = len(v)
        med, p90 = v[L // 2], v[(9 * L) // 10]
        ncat = len({cat_maps()[name](h) for h in range(168)})
        print(f"  {name:<24} | {ncat:>4} | {med:10.4f} {p90:8.4f} | {med/TARGET:8.2f} | "
              f"{statistics.mean(sbias[name]):+10.3f}")
    print()
