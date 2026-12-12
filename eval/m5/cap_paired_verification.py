"""
Targeted verification of the threshold cap. NOT another simulation study.

Review correction D: if the cap binds in 0.2-5.6% of replications then the capped and
uncapped thresholds DIFFER in at least those cases, and reporting them as "identical on
every metric" was wrong. Unchanged aggregate medians and percentiles do not establish
equivalence.

This script does three things and stops:
  1. verifies the two calculation paths are genuinely separate, by construction and by
     a deliberate control that forces the cap to bind in every case;
  2. counts how many thresholds actually change and by how much, from UNROUNDED paired
     differences;
  3. reports the paired difference in realised exceedance, which is the quantity the
     aggregate statistics were hiding.

Same generators, parameters and seed as threshold_cap_tradeoff.py, so the numbers line
up with that script's table.
"""
import math, random, statistics, bisect

SEED = 20261212
REPS = 6000
N = 13
MEDIAN_MIN, SIGMA = 25.0, 0.75
CAP, FLOOR = 480.0, 60.0
Z99 = 2.3263478740408408
MAD_TO_SIGMA = 1.0 / 0.6744897501960817

def t3(r):
    z = r.gauss(0, 1); c = sum(r.gauss(0, 1) ** 2 for _ in range(3))
    return (z / math.sqrt(c / 3)) / math.sqrt(3.0)
def laplace(r):
    u = r.random() - 0.5
    return -math.copysign(math.log(1 - 2 * abs(u)), u) / math.sqrt(2.0)
def uniform(r):  return (r.random() - 0.5) * math.sqrt(12.0)
def normal(r):   return r.gauss(0, 1)
def bimodal(r):  return r.gauss(0, 0.55) if r.random() > 0.12 else r.gauss(2.2, 0.55)
FAMILIES = {"normal": normal, "t3": t3, "laplace": laplace,
            "uniform": uniform, "bimodal": bimodal}

def uncapped(raw):  return max(raw, FLOOR)                 # path A
def capped(raw):    return min(max(raw, FLOOR), CAP)       # path B

def truth(fam, draws=200000):
    r = random.Random(SEED + 5); f = FAMILIES[fam]; b = math.log(MEDIAN_MIN)
    return sorted(math.exp(b + SIGMA * f(r)) for _ in range(draws))
def exceed(ref, T):
    return 1.0 - bisect.bisect_right(ref, T) / len(ref)

print("1. ARE THE TWO PATHS SEPARATE?")
print("   uncapped(raw) = max(raw, FLOOR)")
print("   capped(raw)   = min(max(raw, FLOOR), CAP)")
print("   Control: force the cap to bind by feeding raw values above CAP.")
for raw in (600.0, 1000.0, 5000.0):
    print(f"     raw={raw:7.1f} -> uncapped={uncapped(raw):8.1f}  capped={capped(raw):7.1f}  "
          f"differ={uncapped(raw) != capped(raw)}")
print("   Control: raw values below CAP must be untouched.")
for raw in (30.0, 143.1, 479.9):
    print(f"     raw={raw:7.1f} -> uncapped={uncapped(raw):8.1f}  capped={capped(raw):7.1f}  "
          f"differ={uncapped(raw) != capped(raw)}")
print("   => the paths are distinct expressions and the control confirms they diverge.\n")

print("2. and 3. PAIRED DIFFERENCES OVER THE ACTUAL REPLICATIONS")
hdr = (f"{'family':<9} {'drift':<6} | {'changed':>8} {'rate':>6} | {'median |dT|':>11} "
       f"{'max |dT|':>9} | {'mean dExc':>10} {'max dExc':>9} | {'agg med exc same':>16}")
print(hdr); print("-" * len(hdr))
for fam in FAMILIES:
    for drift in (False, True):
        ref = truth(fam)
        rng = random.Random(SEED)
        dT, dE, eu, ec = [], [], [], []
        for _ in range(REPS):
            f = FAMILIES[fam]; base = math.log(MEDIAN_MIN)
            if drift:
                half = N // 2
                h = ([base - 0.55 + SIGMA * f(rng) for _ in range(half)] +
                     [base + SIGMA * f(rng) for _ in range(N - half)])
            else:
                h = [base + SIGMA * f(rng) for _ in range(N)]
            c = statistics.median(h)
            s = max(statistics.median([abs(x - c) for x in h]) * MAD_TO_SIGMA, 1e-6)
            raw = math.exp(c + Z99 * s)
            a, b = uncapped(raw), capped(raw)
            ea, eb = exceed(ref, a), exceed(ref, b)
            eu.append(ea); ec.append(eb)
            if a != b:
                dT.append(a - b); dE.append(eb - ea)
        eu.sort(); ec.sort(); L = REPS
        same = "yes" if eu[L // 2] == ec[L // 2] else "NO"
        if dT:
            print(f"{fam:<9} {str(drift):<6} | {len(dT):>8} {len(dT)/REPS:>5.1%} | "
                  f"{statistics.median(dT):>11.1f} {max(dT):>9.1f} | "
                  f"{statistics.mean(dE):>10.2e} {max(dE):>9.2e} | {same:>16}")
        else:
            print(f"{fam:<9} {str(drift):<6} | {0:>8} {0.0:>5.1%} | {'-':>11} {'-':>9} | "
                  f"{'-':>10} {'-':>9} | {same:>16}")
print("-" * len(hdr))
print("changed  = replications where capped != uncapped (unrounded comparison)")
print("|dT|     = uncapped minus capped, in minutes; how much shorter the delay becomes")
print("dExc     = capped minus uncapped realised exceedance; the burden the cap adds")
print("agg med exc same = whether the AGGREGATE median exceedance is unchanged despite")
print("           the per-case differences above. That it is unchanged is exactly why the")
print("           earlier 'identical on every metric' claim was wrong.")
