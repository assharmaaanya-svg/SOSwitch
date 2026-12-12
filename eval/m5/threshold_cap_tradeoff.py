"""
Does the proposed upper threshold cap help or hurt? (Review item 6.)

The specification proposed clamping the estimated threshold at sanityCapMinutes so that
a contaminated or heavy-tailed estimate cannot silently disable the inactivity safety
net. The reviewer's objection is correct: a cap cuts detection delay but, by overriding
a legitimately large statistical estimate, it also raises the check-in burden. Both
consequences must be measured, not assumed.

Reported per distribution family, capped versus uncapped:
  realised exceedance    per-observation probability that an hourly observation exceeds
                         the threshold. The burden driver.
  detection delay        the threshold itself, in minutes. An inactivity episode that
                         begins at time t triggers when the elapsed gap passes T, so T
                         IS the delay, by construction.
  cap bind rate          how often the cap actually overrides the estimate.
  burden per week        expected number of exceeding hourly categories per week if all
                         168 were armed, = 168 x exceedance. NOT check-ins per week:
                         see review item 7 and specification section 7.

Distribution families, all on the log scale with the same true median and scale where
meaningful:
  normal      the shape the estimator assumes
  t3          heavy tailed
  laplace     heavy tailed
  uniform     light tailed, bounded
  bimodal     mixture: ordinary days plus occasional long lie-ins
  drift       behaviour changes halfway through the record; truth is the NEW regime

Pure Python 3, no dependencies. Seed fixed.
"""
import math, random, statistics, bisect

SEED = 20261212
REPS = 6000
N = 13                      # weeks of history for the bin
MEDIAN_MIN = 25.0           # ordinary daytime gap
SIGMA = 0.75
CAP = 480.0                 # the proposed sanityCapMinutes, 8 h
FLOOR = 60.0                # absoluteFloorMinutes, retained from v1
Z99 = 2.3263478740408408
MAD_TO_SIGMA = 1.0 / 0.6744897501960817
TARGET = 0.01

def t3(rng):
    z = rng.gauss(0, 1); chi = sum(rng.gauss(0, 1) ** 2 for _ in range(3))
    return (z / math.sqrt(chi / 3)) / math.sqrt(3.0)
def laplace(rng):
    u = rng.random() - 0.5
    return -math.copysign(math.log(1 - 2 * abs(u)), u) / math.sqrt(2.0)
def uniform(rng):
    return (rng.random() - 0.5) * math.sqrt(12.0)
def normal(rng):
    return rng.gauss(0, 1)
def bimodal(rng):
    # 88% ordinary, 12% long lie-in centred 2.2 log-units higher
    return rng.gauss(0, 0.55) if rng.random() > 0.12 else rng.gauss(2.2, 0.55)

FAMILIES = {"normal": normal, "t3": t3, "laplace": laplace,
            "uniform": uniform, "bimodal": bimodal}

def draw_history(rng, fam, drift):
    """n log-observations. Under drift the first half comes from the OLD regime."""
    f = FAMILIES[fam]
    base = math.log(MEDIAN_MIN)
    if not drift:
        return [base + SIGMA * f(rng) for _ in range(N)]
    old = base - 0.55          # she used to be more active
    half = N // 2
    return ([old + SIGMA * f(rng) for _ in range(half)] +
            [base + SIGMA * f(rng) for _ in range(N - half)])

def truth_sample(fam, drift, draws=120000):
    """Large sample of the TRUE current-regime marginal, in minutes."""
    rng = random.Random(SEED + 5)
    f = FAMILIES[fam]; base = math.log(MEDIAN_MIN)
    s = sorted(math.exp(base + SIGMA * f(rng)) for _ in range(draws))
    return s

def exceed(ref, T):
    return 1.0 - bisect.bisect_right(ref, T) / len(ref)

print(f"Seed {SEED}; {REPS} replications; n = {N} weeks; cap = {CAP:.0f} min; "
      f"floor = {FLOOR:.0f} min; target exceedance {TARGET}")
print("Detection delay IS the threshold: an episode triggers when the elapsed gap "
      "passes T.\n")
hdr = (f"{'family':<9} {'drift':<6} | {'variant':<9} | {'exc med':>8} {'exc p90':>8} "
       f"{'xtgt':>6} | {'delay med':>9} {'delay p90':>9} | {'cap binds':>9} | {'burden/wk':>9}")
print(hdr); print("-" * len(hdr))

for fam in FAMILIES:
    for drift in (False, True):
        ref = truth_sample(fam, drift)
        rng = random.Random(SEED)
        rows = {"uncapped": {"e": [], "d": [], "b": 0}, "capped": {"e": [], "d": [], "b": 0}}
        for _ in range(REPS):
            h = draw_history(rng, fam, drift)
            c = statistics.median(h)
            s = max(statistics.median([abs(x - c) for x in h]) * MAD_TO_SIGMA, 1e-6)
            raw = math.exp(c + Z99 * s)
            unc = max(raw, FLOOR)
            cap = min(max(raw, FLOOR), CAP)
            if unc > CAP: rows["capped"]["b"] += 1
            for k, T in (("uncapped", unc), ("capped", cap)):
                rows[k]["e"].append(exceed(ref, T)); rows[k]["d"].append(T)
        for k in ("uncapped", "capped"):
            e = sorted(rows[k]["e"]); d = sorted(rows[k]["d"]); L = len(e)
            em, e9 = e[L // 2], e[(9 * L) // 10]
            dm, d9 = d[L // 2], d[(9 * L) // 10]
            bind = rows["capped"]["b"] / REPS if k == "capped" else 0.0
            print(f"{fam:<9} {str(drift):<6} | {k:<9} | {em:8.4f} {e9:8.4f} {em/TARGET:6.2f} | "
                  f"{dm:9.1f} {d9:9.1f} | {bind:9.1%} | {168*em:9.2f}")
        print("-" * len(hdr))

# =====================================================================
# Part C -- tail resolution. Why neither a cap nor a better estimator
# can deliver a 1% target from a quarter of data.
# =====================================================================
print()
print("C. Tail resolution: the smallest exceedance probability n observations can")
print("   resolve without a shape assumption is about 1/(n+1).")
print()
print(f"   {'n (weeks)':>9} | {'1/(n+1)':>9} | {'vs 1% target':>13}")
print("   " + "-" * 37)
for n in (13, 26, 52, 100, 200):
    r = 1.0 / (n + 1)
    print(f"   {n:>9} | {r:9.4f} | {r/TARGET:12.1f}x")
print()
print("   At n = 13 the finest resolvable rate is 7.1%, seven times the 1% target.")
print("   Any 1% threshold from 13 observations is therefore EXTRAPOLATION, and the")
print("   shape assumption it rests on cannot be checked from 13 points.")
print()
print("D. Targeting a RESOLVABLE quantile instead. Same estimator, lower z.")
print("   Realised exceedance against the quantile actually aimed at.")
print()
hdr2 = (f"   {'family':<9} | {'target p':>8} {'z':>6} | {'realised med':>12} "
        f"{'realised p90':>12} | {'ratio med':>9} | {'delay med':>9}")
print(hdr2); print("   " + "-" * (len(hdr2) - 3))
for fam in ("normal", "t3", "laplace", "bimodal"):
    ref = truth_sample(fam, False)
    for p, z in ((0.99, 2.3263478740408408), (0.95, 1.6448536269514722),
                 (0.90, 1.2815515655446004)):
        rng = random.Random(SEED)
        es, ds = [], []
        for _ in range(REPS):
            h = draw_history(rng, fam, False)
            c = statistics.median(h)
            s = max(statistics.median([abs(x - c) for x in h]) * MAD_TO_SIGMA, 1e-6)
            T = max(math.exp(c + z * s), FLOOR)
            es.append(exceed(ref, T)); ds.append(T)
        es.sort(); ds.sort(); L = len(es)
        tgt = 1.0 - p
        print(f"   {fam:<9} | {p:8.2f} {z:6.3f} | {es[L//2]:12.4f} {es[(9*L)//10]:12.4f} | "
              f"{es[L//2]/tgt:9.2f} | {ds[L//2]:9.1f}")
    print("   " + "-" * (len(hdr2) - 3))
print("   'ratio med' is realised exceedance divided by the nominal (1 - p).")
print("   A lower target is both more stable and reached with a shorter delay, at the")
print("   cost of a larger check-in burden. That trade is a product decision, and it")
print("   must be made on measured burden from trials, not on these simulations.")
