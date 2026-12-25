"""Compare Claude Chat's IMU proposal with the 249e5c4 baseline on the proposal's fixtures.

    python3 -I eval/imu/proposal_comparison.py <proposal folder> [--json out.json]

Two things happen here, and neither changes any Kotlin.

1. The 249e5c4 baseline, as defined in docs/specs/imu-features-v1.md and implemented in
   eval/imu/reference_features.py, is run on every synthetic stream of the proposal so the
   two sets of features can be read side by side.
2. The proposal's v1 per candidate features are recomputed from the definitions in its
   report, written here without reading imu_reference.py or imu_reference_v2.py, and checked
   against expected_v1_historical.json at the proposal's own peak time. Agreement means two
   readings of the text give the same numbers; disagreement points at a definition that
   needs to be stated more precisely.

Everything here is synthetic. Nothing measures fall detection.
"""
import argparse
import importlib.util
import json
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("ref", os.path.join(HERE, "reference_features.py"))
ref = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ref)

G0 = 9.80665
NS = 1_000_000_000
TOKENS = {"NaN": float("nan"), "Infinity": float("inf"), "-Infinity": float("-inf")}


def decode(v):
    return TOKENS.get(v, v) if isinstance(v, str) else v


def samples_of(stream):
    out = []
    for item in stream:
        if "s" in item:
            t, x, y, z = item["s"]
            out.append((int(t), decode(x), decode(y), decode(z)))
    return out


# the baseline drops samples the Kotlin GravityFilter and detector would not use: non finite
# values and timestamps that do not move forward
def baseline_clean(samples):
    out = []
    for s in samples:
        if not all(math.isfinite(v) for v in s[1:]):
            continue
        if out and s[0] <= out[-1][0]:
            continue
        out.append(s)
    return out


def baseline(samples):
    clean = baseline_clean(samples)
    if not any(ref.g(ref.svm(s)) > ref.GATE_G for s in clean):
        return {"candidate": False}
    # the reference was written for one golden signal and has no reach check, so the reach rule
    # of ImpactFeatureExtractor is applied here first, as the Kotlin would apply it
    crossing = next(i for i, s in enumerate(clean) if ref.g(ref.svm(s)) > ref.GATE_G)
    limit = clean[crossing][0] + ref.ns(ref.PEAK_SEARCH_S)
    peak = max((s for s in clean[crossing:] if s[0] <= limit), key=lambda s: ref.svm(s))
    reach, slack = ref.ns(ref.REACH_S), ref.ns(ref.MAX_GAP_MS / 1000)
    if clean[0][0] > peak[0] - reach + slack:
        return {"candidate": True, "invalid": "signal does not reach 3 s before the impact"}
    if clean[-1][0] < peak[0] + reach - slack:
        return {"candidate": True, "invalid": "signal does not reach 3 s after the impact"}
    try:
        f = ref.features(clean)
    except (ValueError, ZeroDivisionError, StopIteration) as e:
        return {"candidate": True, "error": type(e).__name__}
    f["candidate"] = True
    return f


def m(s):
    return math.sqrt(s[1] ** 2 + s[2] ** 2 + s[3] ** 2) / G0


def between(samples, lo, hi):
    return [s for s in samples if lo <= s[0] < hi]


def pop_std(values):
    mu = sum(values) / len(values)
    return math.sqrt(sum((v - mu) ** 2 for v in values) / len(values))


def ramp(x, a, b):
    return min(1.0, max(0.0, (x - a) / (b - a)))


# the proposal's v1 per candidate features, from the report's text, evaluated at a given tp.
# the trigger, clustering and emission timing are not reproduced here, only the features
def proposal_v1_features(samples, tp):
    clean = baseline_clean(samples)
    peak = next(s for s in clean if s[0] == tp)
    pre = between(clean, tp - NS, tp)
    out = {"m_peak_g": m(peak), "m_min_pre_g": min((m(s) for s in pre), default=None)}

    # free fall: longest run of consecutive pre samples below 0.35 g, a gap over 0.10 s breaks
    # the run, and its length is taken as last minus first timestamp of the run
    best = 0
    run_start = None
    prev = None
    for s in pre:
        low = m(s) < 0.35
        broken = prev is not None and s[0] - prev[0] > NS // 10
        if low and (run_start is None or broken):
            run_start = s
        elif not low:
            run_start = None
        if run_start is not None:
            best = max(best, s[0] - run_start[0])
        prev = s
    out["T_ff_s"] = best / NS
    out["d_drop"] = ramp(best / NS, 0.10, 0.25)

    spre = between(clean, tp - 3 * NS, tp - NS)
    out["sigma_pre_g"] = pop_std([m(s) for s in spre]) if len(spre) >= 10 else None

    u_w = between(clean, tp - 2 * NS, tp - NS)
    v_w = between(clean, tp + 2 * NS, tp + 4 * NS)
    theta = None
    if len(u_w) >= 5 and len(v_w) >= 5:
        u = [sum(s[i] for s in u_w) / len(u_w) for i in (1, 2, 3)]
        v = [sum(s[i] for s in v_w) / len(v_w) for i in (1, 2, 3)]
        nu = math.sqrt(sum(c * c for c in u))
        nv = math.sqrt(sum(c * c for c in v))
        if nu >= 0.5 * G0 and nv >= 0.5 * G0:
            cross = (u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0])
            theta = math.degrees(math.atan2(math.sqrt(sum(c * c for c in cross)),
                                            sum(a * b for a, b in zip(u, v))))
    out["theta_deg"] = theta

    jw = [s for s in clean if tp - NS // 2 <= s[0] <= tp + NS // 2]
    jerks = []
    for a, b in zip(jw, jw[1:]):
        dt = (b[0] - a[0]) / NS
        if 0.005 <= dt <= 0.10:
            d = math.sqrt(sum((b[i] - a[i]) ** 2 for i in (1, 2, 3)))
            jerks.append(d / (G0 * dt))
    out["jerk_peak_g_per_s"] = max(jerks) if jerks else None

    stds = []
    classes = ""
    valid = 0
    still = 0
    for k in range(18):
        lo = tp + (2 + k) * NS
        hi = lo + NS
        blk = between(clean, lo, hi)
        edges = [lo] + [s[0] for s in blk] + [hi]
        gap = max(b - a for a, b in zip(edges, edges[1:]))
        if len(blk) >= 10 and gap <= NS // 4:
            sd = pop_std([m(s) for s in blk])
            stds.append(sd)
            valid += 1
            c = "S" if sd < 0.03 else ("A" if sd >= 0.15 else "M")
            still += c == "S"
            classes += c
        else:
            classes += "-"
    out["f_valid"] = valid / 18
    out["f_still"] = still / valid if valid else None
    s_sorted = sorted(stds)
    out["sigma_post_med_g"] = (None if not s_sorted else
                               (s_sorted[len(s_sorted) // 2] if len(s_sorted) % 2 else
                                (s_sorted[len(s_sorted) // 2 - 1] + s_sorted[len(s_sorted) // 2]) / 2))
    out["block_classes"] = classes
    return out


FIELDS = ["m_peak_g", "m_min_pre_g", "T_ff_s", "d_drop", "sigma_pre_g", "theta_deg",
          "jerk_peak_g_per_s", "f_valid", "f_still", "sigma_post_med_g", "block_classes"]


def close(a, b, rel=1e-9, ab=1e-9):
    if a is None or b is None:
        return a is None and b is None
    if isinstance(a, str) or isinstance(b, str):
        return a == b
    if isinstance(a, float) and math.isnan(a):
        return b is None
    return abs(a - b) <= max(ab, rel * max(abs(a), abs(b)))


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("folder")
    ap.add_argument("--json")
    args = ap.parse_args(argv)
    with open(os.path.join(args.folder, "fixtures_inputs_v2.json")) as fh:
        streams = json.load(fh)["streams"]
    with open(os.path.join(args.folder, "expected_v1_historical.json")) as fh:
        v1 = json.load(fh)["results"]
    with open(os.path.join(args.folder, "expected_v2.json")) as fh:
        v2 = json.load(fh)["results"]

    rows = []
    agree = {f: [0, 0] for f in FIELDS}
    mismatches = []
    for name, body in streams.items():
        samples = samples_of(body["stream"])
        mine = baseline(samples)
        v2_impacts = [e for e in v2.get(name, {}).get("events", []) if e["kind"] == "IMPACT"]
        v1_impacts = [e for e in v1.get(name, {}).get("events", []) if e["kind"] == "IMPACT"]
        row = {"stream": name, "baseline": mine,
               "v2_impact_tp_ns": [e["t_event_ns"] for e in v2_impacts],
               "v1_impact_tp_ns": [e["t_event_ns"] for e in v1_impacts]}
        for e in v1_impacts:
            mine_v1 = proposal_v1_features(samples, e["t_event_ns"])
            row.setdefault("v1_recomputed", []).append(mine_v1)
            row.setdefault("v1_expected", []).append({f: e.get(f) for f in FIELDS})
            for f in FIELDS:
                agree[f][1] += 1
                if close(mine_v1[f], e.get(f)):
                    agree[f][0] += 1
                else:
                    mismatches.append((name, f, e.get(f), mine_v1[f]))
        rows.append(row)

    print("== baseline 249e5c4 on the proposal's streams")
    print("%-38s %-9s %-14s %-9s %-9s %-10s %-9s %-11s %-6s | v1 tp, v2 tp" %
          ("stream", "cand", "tp_s", "peak_g", "premin_g", "jerk_g/s", "angle", "still_std", "valid"))
    for r in rows:
        b = r["baseline"]
        if not b["candidate"]:
            cells = ("no", "", "", "", "", "", "", "")
        elif "invalid" in b:
            cells = ("yes", "invalid", "", "", "", "", "", b["invalid"][:30])
        elif "error" in b:
            cells = ("yes", "error " + b["error"], "", "", "", "", "", "")
        else:
            cells = ("yes", "%.3f" % (b["peakTimestampNs"] / NS), "%.4f" % b["peakSvmG"],
                     "%.4f" % b["preImpactMinSvmG"], "%.3f" % b["jerkGPerS"],
                     "%.2f" % b["orientationChangeDeg"], "%.6f" % b["postStillnessStdG"],
                     str(b["valid"]))
        print("%-38s %-9s %-14s %-9s %-9s %-10s %-9s %-11s %-6s | %s, %s" % (
            (r["stream"],) + cells + ([t / NS for t in r["v1_impact_tp_ns"]],
                                      [t / NS for t in r["v2_impact_tp_ns"]])))

    print("\n== proposal v1 features recomputed from the report's text, at the expected tp")
    for f in FIELDS:
        print("%-20s %d of %d agree" % (f, agree[f][0], agree[f][1]))
    if mismatches:
        print("\nmismatches (stream, field, expected, recomputed):")
        for mm in mismatches:
            print("  %s %s %r %r" % mm)
    if args.json:
        with open(args.json, "w") as fh:
            json.dump({"rows": rows, "agreement": agree,
                       "mismatches": [list(x) for x in mismatches]}, fh, indent=1, default=str)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
