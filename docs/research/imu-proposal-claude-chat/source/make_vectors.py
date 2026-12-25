"""Generate synthetic test vectors for the SOSwitch IMU spec v1.
Synthetic signals only. None of these represent recorded human falls."""
import json
import math
import random

from imu_reference import run, G0, NS, Welford, ramp, angle_deg

RMAX_8G = 8 * G0   # assumed sensor maxRange for vectors (78.4532 m/s^2)
DT = 20_000_000    # 20 ms nominal


def still(t0_ns, dur_s, vec=(0.0, 0.0, G0), dt=DT):
    n = int(round(dur_s * NS / dt))
    return [(t0_ns + i * dt, *vec) for i in range(n)]


def seq_times(t_start, t_end, dt=DT):
    t = t_start
    out = []
    while t < t_end:
        out.append(t)
        t += dt
    return out


def flat(t):
    return (t, 0.0, 0.0, G0)


def summarise(p):
    evs = []
    for e in p.events:
        d = {"kind": e.kind, "candidate": e.candidate_id, "t_event_s": e.t_event_ns / NS,
             "t_emit_s": e.t_emit_ns / NS, "value": e.value, "calibrated": e.calibrated}
        keep = ["m_peak_g", "saturated", "m_min_pre_g", "T_ff_s", "d_drop", "sigma_pre_g", "theta_deg",
                "jerk_peak_g_per_s", "f_valid", "f_still", "sigma_post_med_g", "block_classes", "s_peak",
                "s_imp", "s_still", "pre_n"]
        for k in keep:
            if k in e.features:
                v = e.features[k]
                if isinstance(v, float) and math.isnan(v):
                    v = None
                d[k] = v
        evs.append(d)
    return {"counts": dict(p.counts), "events": evs}


vectors = {}

# TV01 stationary, exact
s = [flat(t) for t in seq_times(0, 30 * NS)]
vectors["TV01_stationary_exact"] = (s, None, "Phone flat and still for 30 s, no noise. Expect no candidate; every magnitude exactly 1.0 g.")

# TV02 stationary with noise (seed 1)
rng = random.Random(1)
s = [(t, rng.gauss(0, 0.05), rng.gauss(0, 0.05), G0 + rng.gauss(0, 0.05)) for t in seq_times(0, 30 * NS)]
vectors["TV02_stationary_noise"] = (s, None, "Flat, Gaussian noise sigma 0.05 m/s^2 per axis, seed 1. Expect no candidate.")

# TV03 constant motion below trigger: |a| = g*(1 + 0.3 sin(2 pi 2 t)) along z
s = [(t, 0.0, 0.0, G0 * (1 + 0.3 * math.sin(2 * math.pi * 2 * t / NS))) for t in seq_times(0, 30 * NS)]
vectors["TV03_periodic_below_trigger"] = (s, None, "Periodic motion, magnitude 0.7-1.3 g at 2 Hz. Expect no candidate.")

# TV04 idealised impulse: one sample of 3.0 g at t=5.000 s, else flat
s = []
for t in seq_times(0, 30 * NS):
    if t == 5 * NS:
        s.append((t, 0.0, 0.0, 3.0 * G0))
    else:
        s.append(flat(t))
vectors["TV04_single_impulse"] = (s, None, "Single 3.0 g sample at 5.000 s, flat and still otherwise. Expect one candidate, IMPACT and STILLNESS emitted at 25.000 s.")

# TV05 synthetic phone drop from ~0.75 m: flat, free fall 0.39 s, saturated spike, lands face down
s = []
for t in seq_times(0, 30 * NS):
    ts = t / NS
    if ts < 5.0:
        s.append(flat(t))
    elif ts < 5.39:
        s.append((t, 0.0, 0.0, 0.2))          # ~0.02 g: free fall
    elif abs(ts - 5.40) < 1e-9:
        s.append((t, 0.0, 0.0, -8.0 * G0))    # saturated impact
    else:
        s.append((t, 0.0, 0.0, -G0))          # face down, still
vectors["TV05_phone_drop_then_still"] = (s, None, "Synthetic drop: 0.39 s free fall, one saturated sample, then still face down. Expect drop-like T_ff, saturation flag, theta 180 deg.")

# TV06 drop then picked up and walked (periodic 0.5 g at 2 Hz from t_p+3 s)
s = []
for t in seq_times(0, 30 * NS):
    ts = t / NS
    if ts < 5.0:
        s.append(flat(t))
    elif ts < 5.39:
        s.append((t, 0.0, 0.0, 0.2))
    elif abs(ts - 5.40) < 1e-9:
        s.append((t, 0.0, 0.0, -8.0 * G0))
    elif ts < 8.40:
        s.append((t, 0.0, 0.0, -G0))
    else:
        s.append((t, 0.0, 0.0, G0 * (1 + 0.5 * math.sin(2 * math.pi * 2 * (ts - 8.40)))))
vectors["TV06_drop_then_movement"] = (s, None, "Same drop, then periodic movement from 8.40 s. Expect rejection (no IMPACT/STILLNESS), diagnostic only.")

# TV07 slow orientation change, no impact (lying down normally)
s = []
for t in seq_times(0, 30 * NS):
    ts = t / NS
    if ts < 5.0:
        ang = 0.0
    elif ts < 7.0:
        ang = (ts - 5.0) / 2.0 * (math.pi / 2)
    else:
        ang = math.pi / 2
    s.append((t, G0 * math.sin(ang), 0.0, G0 * math.cos(ang)))
vectors["TV07_slow_rotation_no_impact"] = (s, None, "Gravity rotates 90 deg over 2 s with no impact. Expect no candidate: lying down without impact is not an IMU event in v1.")

# TV08 impulse with irregular sampling (seed 2): dt uniform 10-40 ms
rng = random.Random(2)
s = []
t = 0
while t < 30 * NS:
    s.append(flat(t))
    t += int(rng.uniform(0.010, 0.040) * NS)
# insert the impulse sample at exactly 5.000 s (replacing nothing; times stay increasing)
s = [x for x in s if x[0] != 5 * NS] + [(5 * NS, 0.0, 0.0, 3.0 * G0)]
s.sort(key=lambda x: x[0])
vectors["TV08_impulse_irregular_sampling"] = (s, None, "TV04 with irregular timestamps (10-40 ms, seed 2). Expect the same events and values as TV04.")

# TV09 impulse then a 7 s sensor gap in the observation window
s = []
for t in seq_times(0, 30 * NS):
    ts = t / NS
    if 10.0 < ts < 17.0:
        continue
    s.append((t, 0.0, 0.0, 3.0 * G0) if t == 5 * NS else flat(t))
vectors["TV09_missing_data_gap"] = (s, None, "TV04 with no samples between 10.0 and 17.0 s. Expect IMPACT, no STILLNESS, DIAG_POST_COVERAGE_LOW: missing data is not stillness.")

# TV10 duplicate timestamps: every 10th sample repeated with garbage values
s = []
for i, t in enumerate(seq_times(0, 30 * NS)):
    x = (t, 0.0, 0.0, 3.0 * G0) if t == 5 * NS else flat(t)
    s.append(x)
    if i % 10 == 0:
        s.append((t, 50.0, 50.0, 50.0))
vectors["TV10_duplicate_timestamps"] = (s, None, "TV04 with every 10th timestamp repeated (second copy has large values). Expect duplicates dropped, events identical to TV04.")

# TV11 out-of-order: sample at 4.98 delivered after 5.00 (dropped)
base = [((t, 0.0, 0.0, 3.0 * G0) if t == 5 * NS else flat(t)) for t in seq_times(0, 30 * NS)]
i498 = [k for k, x in enumerate(base) if x[0] == 4_980_000_000][0]
s = base[:i498] + [base[i498 + 1], base[i498]] + base[i498 + 2:]
vectors["TV11_out_of_order"] = (s, None, "TV04 with the 4.98 s sample delivered after the 5.00 s sample. Expect that sample dropped, out_of_order count 1, events as TV04.")

# TV12 saturation: impulse at exactly 0.98*maxRange on one axis
s = [((t, 0.0, 0.0, 0.98 * RMAX_8G) if t == 5 * NS else flat(t)) for t in seq_times(0, 30 * NS)]
vectors["TV12_saturation_flag"] = (s, None, "Impulse with z = 0.98 x maxRange (7.84 g). Expect saturated = true.")

# TV13 invalid values: NaN and Inf samples inside the pre-window
s = []
for t in seq_times(0, 30 * NS):
    s.append((t, 0.0, 0.0, 3.0 * G0) if t == 5 * NS else flat(t))
    if t == 4_500_000_000:
        s.append((t + 1_000_000, float("nan"), 0.0, G0))
        s.append((t + 2_000_000, 0.0, float("inf"), G0))
vectors["TV13_invalid_values"] = (s, None, "TV04 plus one NaN and one Inf sample before the impulse. Expect invalid count 2, events as TV04.")

# TV14 startup: impulse 0.5 s after the stream starts
s = [((t, 0.0, 0.0, 3.0 * G0) if t == 500_000_000 else flat(t)) for t in seq_times(0, 30 * NS)]
vectors["TV14_startup_short_history"] = (s, None, "Impulse at 0.50 s. Expect sigma_pre and theta undefined (null), pre_n 25, events still emitted.")

# TV15 repeated impacts within the cluster window (bounces)
peaks = {5_000_000_000: 3.0, 5_200_000_000: 4.0, 5_600_000_000: 2.0}
s = [((t, 0.0, 0.0, peaks[t] * G0) if t in peaks else flat(t)) for t in seq_times(0, 30 * NS)]
vectors["TV15_bounces_one_candidate"] = (s, None, "Peaks 3.0, 4.0, 2.0 g at 5.00, 5.20, 5.60 s. Expect one candidate, t_p = 5.20 s, m_peak 4.0 g.")

# TV16 sitting-down-like: 1.8 g peak then still with thigh horizontal (gravity along +y)
s = []
for t in seq_times(0, 30 * NS):
    ts = t / NS
    if ts < 5.0:
        s.append((t, 0.0, G0, 0.0))             # thigh vertical: gravity along y in this synthetic frame
    elif t == 5 * NS:
        s.append((t, 0.0, 0.0, 1.8 * G0))
    else:
        s.append((t, 0.0, 0.0, G0))             # thigh horizontal
vectors["TV16_sit_like_low_peak"] = (s, None, "Synthetic sit-down: 1.8 g peak, 90 deg change, then still. Shows the heuristic gives evidence for sitting; the check-in exists for this.")

# TV17 impulse with post-impact sensor noise (seed 3), sigma 0.05 m/s^2 per axis
rng = random.Random(3)
s = []
for t in seq_times(0, 30 * NS):
    if t == 5 * NS:
        s.append((t, 0.0, 0.0, 3.0 * G0))
    else:
        s.append((t, rng.gauss(0, 0.05), rng.gauss(0, 0.05), G0 + rng.gauss(0, 0.05)))
vectors["TV17_impulse_with_noise"] = (s, None, "TV04 with Gaussian noise 0.05 m/s^2 per axis, seed 3. Expect all post blocks still.")

# TV18 data stops entirely after impact; only the monotonic timer runs
s = [((t, 0.0, 0.0, 3.0 * G0) if t == 5 * NS else flat(t)) for t in seq_times(0, 8 * NS)]
ticks = [k * NS for k in range(8, 31)]
vectors["TV18_stream_stops_timer_only"] = (s, ticks, "Samples stop at 7.98 s; 1 Hz timer ticks continue to 30 s. Expect IMPACT, DIAG_POST_COVERAGE_LOW, no STILLNESS.")

results = {}
for name, (samples, ticks, desc) in vectors.items():
    p = run(samples, RMAX_8G, end_tick_ns=31 * NS, ticks=ticks)
    results[name] = {"description": desc, "n_input": len(samples), **summarise(p)}

# unit-level vectors
unit = {}
xs = [1.0, 1.01, 0.99, 1.02, 0.98]
w = Welford()
for x in xs:
    w.add(x)
mean = sum(xs) / len(xs)
two_pass = math.sqrt(sum((x - mean) ** 2 for x in xs) / len(xs))
unit["welford_pop_std"] = {"input": xs, "welford": w.pop_std(), "two_pass": two_pass}
big = [1e9 + v for v in xs]
w2 = Welford()
for x in big:
    w2.add(x)
naive = math.sqrt(max(sum(x * x for x in big) / len(big) - (sum(big) / len(big)) ** 2, 0.0))
unit["welford_large_offset"] = {"input_offset": 1e9, "welford": w2.pop_std(), "naive_sumsq": naive,
                                "note": "naive E[x^2]-E[x]^2 loses precision; Welford keeps it"}
unit["ramp"] = {"(1.4,1.4,3.0)": ramp(1.4, 1.4, 3.0), "(2.2,1.4,3.0)": ramp(2.2, 1.4, 3.0), "(5,1.4,3.0)": ramp(5, 1.4, 3.0)}
unit["angle_deg"] = {"z_to_x": angle_deg([0, 0, 1], [1, 0, 0]), "z_to_minus_z": angle_deg([0, 0, 1], [0, 0, -1]),
                     "tiny": angle_deg([0, 0, 1], [1e-8, 0, 1])}
unit["freefall_time"] = {f"h={h}m": math.sqrt(2 * h / G0) for h in (0.05, 0.306, 0.45, 0.75, 1.0)}

out = {"spec": "SOSwitch IMU spec v1", "maxRange_ms2": RMAX_8G, "results": results, "unit": unit}


def clean(o):
    if isinstance(o, float) and (math.isnan(o) or math.isinf(o)):
        return None
    if isinstance(o, dict):
        return {k: clean(v) for k, v in o.items()}
    if isinstance(o, list):
        return [clean(v) for v in o]
    return o


json.dump(clean(out), open("expected_outputs.json", "w"), indent=1)
# also dump inputs as CSV-like JSON for the Kotlin tests
json.dump({k: {"samples": [[t, ax, ay, az] for (t, ax, ay, az) in v[0]], "ticks": v[1] or []}
           for k, v in vectors.items()}, open("inputs.json", "w"))

for name, r in results.items():
    print(name, r["counts"])
    for e in r["events"]:
        print("   ", {k: (round(v, 6) if isinstance(v, float) else v) for k, v in e.items()})
print(json.dumps(clean(unit), indent=1))
