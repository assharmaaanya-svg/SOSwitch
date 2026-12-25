#!/usr/bin/env python3
"""
Independent reference for the IMU impact features in docs/specs/imu-features-v1.md.

It is written from the specification, not translated from the Kotlin, and uses only the
standard library. It builds one synthetic signal with irregular sample timing, writes the
samples and the features it computes, and the Kotlin test ImpactGoldenVectorTest checks
that the app computes the same features to 1e-9.

The signal is synthetic. Agreement between the two implementations shows that the code
matches the specification; it says nothing about detecting real falls.

Usage:  python3 -I eval/imu/reference_features.py <output-dir>
"""
import json
import math
import os
import sys

G0 = 9.80665
SEED = 20261225

GATE_G = 2.5
PEAK_SEARCH_S = 0.5
PRE_S = 1.0
JERK_AFTER_S = 0.5
GRAV_OFFSET_S = 2.0
GRAV_WIDTH_S = 1.0
STILL_START_S = 1.0
STILL_END_S = 3.0
MAX_GAP_MS = 100.0
REACH_S = max(GRAV_OFFSET_S + GRAV_WIDTH_S, STILL_END_S, PRE_S)


def ns(seconds):
    # truncation towards zero, as Kotlin's Double.toLong does
    return int(seconds * 1e9)


class Lcg:
    # a fixed generator so the signal is identical on every machine and Python version
    def __init__(self, seed):
        self.state = seed

    def uniform(self):
        self.state = (self.state * 6364136223846793005 + 1442695040888963407) % (1 << 64)
        return (self.state >> 11) / float(1 << 53)


def build_signal():
    rng = Lcg(SEED)
    samples = []
    t = 1_000_000_000
    end = t + ns(9.0)
    impact_start = t + ns(4.0)
    while t < end:
        noise = [(rng.uniform() - 0.5) * 0.06 for _ in range(3)]
        rel = (t - impact_start) / 1e9
        if rel < -0.3:
            a = [0.0, 0.0, G0]
        elif rel < 0.0:
            a = [0.0, 0.0, 0.2 * G0]
        elif rel < 0.1:
            k = 1.0 - abs(rel - 0.05) / 0.05
            a = [1.5 * G0 * k, 0.5 * G0 * k, 0.2 * G0 + 3.5 * G0 * k]
        else:
            tilt = math.radians(70.0)
            a = [G0 * math.sin(tilt), 0.0, G0 * math.cos(tilt)]
        samples.append((t, a[0] + noise[0], a[1] + noise[1], a[2] + noise[2]))
        t += 18_000_000 + int(rng.uniform() * 6_000_000)
    return samples


def svm(s):
    return math.sqrt(s[1] ** 2 + s[2] ** 2 + s[3] ** 2)


def g(x):
    return x / G0


def window(samples, lo, hi, lo_in, hi_in):
    out = []
    for s in samples:
        t = s[0]
        if (t >= lo if lo_in else t > lo) and (t <= hi if hi_in else t < hi):
            out.append(s)
    return out


def mean_vec(ws):
    n = len(ws)
    return [sum(s[i] for s in ws) / n for i in (1, 2, 3)]


def features(samples):
    crossing = next(i for i, s in enumerate(samples) if g(svm(s)) > GATE_G)
    limit = samples[crossing][0] + ns(PEAK_SEARCH_S)
    peak = crossing
    for i in range(crossing + 1, len(samples)):
        if samples[i][0] > limit:
            break
        if svm(samples[i]) > svm(samples[peak]):
            peak = i
    tp = samples[peak][0]

    pre = window(samples, tp - ns(PRE_S), tp, True, False)
    jerk_ws = window(samples, tp - ns(PRE_S), tp + ns(JERK_AFTER_S), True, True)
    jerk = max(abs(g(svm(b)) - g(svm(a))) / ((b[0] - a[0]) / 1e9)
               for a, b in zip(jerk_ws, jerk_ws[1:]) if b[0] > a[0])

    off, wid = ns(GRAV_OFFSET_S), ns(GRAV_WIDTH_S)
    gp = mean_vec(window(samples, tp - off - wid, tp - off, True, False))
    gq = mean_vec(window(samples, tp + off, tp + off + wid, False, True))
    dot = sum(x * y for x, y in zip(gp, gq))
    cos = max(-1.0, min(1.0, dot / (math.sqrt(sum(x * x for x in gp)) * math.sqrt(sum(x * x for x in gq)))))
    angle = math.degrees(math.acos(cos))

    still = [g(svm(s)) for s in window(samples, tp + ns(STILL_START_S), tp + ns(STILL_END_S), False, True)]
    mu = sum(still) / len(still)
    std = math.sqrt(sum((v - mu) ** 2 for v in still) / len(still))

    span = window(samples, tp - ns(REACH_S), tp + ns(REACH_S), True, True)
    gap_ms = max(b[0] - a[0] for a, b in zip(span, span[1:])) / 1e6

    return {
        "peakTimestampNs": tp,
        "peakSvmG": g(svm(samples[peak])),
        "preImpactMinSvmG": min(g(svm(s)) for s in pre),
        "jerkGPerS": jerk,
        "orientationChangeDeg": angle,
        "postStillnessStdG": std,
        "maxGapMs": gap_ms,
        "valid": gap_ms <= MAX_GAP_MS,
    }


def main():
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    samples = build_signal()
    with open(os.path.join(out, "golden-samples.csv"), "w") as f:
        f.write("timestamp_ns,ax,ay,az\n")
        for s in samples:
            f.write(f"{s[0]},{s[1]!r},{s[2]!r},{s[3]!r}\n")
    feats = features(samples)
    with open(os.path.join(out, "golden-features.json"), "w") as f:
        json.dump(feats, f, indent=2)
        f.write("\n")
    print(json.dumps(feats, indent=2))


if __name__ == "__main__":
    main()
