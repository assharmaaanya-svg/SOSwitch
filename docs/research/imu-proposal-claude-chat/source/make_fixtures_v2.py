"""Build portable fixtures for SOSwitch IMU spec v2.

Encoding (schema "soswitch-imu-fixture/2"):
  * A stream is a JSON array of items in delivery order:
      {"s": [t_ns, x, y, z]}                      sample, arrival time = t_ns
      {"s": [t_ns, x, y, z], "arrival_ns": a}     sample delivered at clock time a
      {"tick": now_ns}                            monotonic timer call
  * t_ns, arrival_ns, now_ns are JSON integers (all fixtures stay below 2^53).
  * x, y, z are JSON numbers (m/s^2, shortest round-trip decimal) or one of the
    strings "NaN", "Infinity", "-Infinity" for intentionally invalid samples.
  * Expected outputs use null for undefined (NaN) feature values.
  * No file contains bare NaN/Infinity tokens (json.dump allow_nan=False).
"""
import contextlib
import io
import json
import math
import random

from imu_reference import run as run_v1, G0, NS
from imu_reference_v2 import run_v2

with contextlib.redirect_stdout(io.StringIO()):
    import make_vectors as mv   # v1 vector definitions (also rewrites v1 files; replaced below)

RMAX = 8 * G0
DT = 20_000_000
TOK = {"NaN": float("nan"), "Infinity": float("inf"), "-Infinity": float("-inf")}


def enc(v):
    if isinstance(v, float):
        if math.isnan(v):
            return "NaN"
        if math.isinf(v):
            return "Infinity" if v > 0 else "-Infinity"
    return v


def dec(v):
    return TOK[v] if isinstance(v, str) else v


def clean(o):
    if isinstance(o, float) and (math.isnan(o) or math.isinf(o)):
        return None
    if isinstance(o, dict):
        return {k: clean(v) for k, v in o.items()}
    if isinstance(o, (list, tuple)):
        return [clean(v) for v in o]
    return o


def grid(a, b, dt=DT):
    t, out = a, []
    while t < b:
        out.append(t)
        t += dt
    return out


flat = lambda t: (t, 0.0, 0.0, G0)


def to_stream(samples, ticks=None, final=None):
    """Interleave ticks before the first sample whose timestamp exceeds them."""
    ticks = sorted(ticks or [])
    out, i = [], 0
    for (t, x, y, z) in samples:
        while i < len(ticks) and ticks[i] <= t:
            out.append({"tick": ticks[i]}); i += 1
        out.append({"s": [t, enc(x), enc(y), enc(z)]})
    while i < len(ticks):
        out.append({"tick": ticks[i]}); i += 1
    if final is not None:
        out.append({"tick": final})
    return out


def run_stream_v2(stream):
    items = []
    for it in stream:
        if "s" in it:
            t, x, y, z = it["s"]
            items.append(("s", t, dec(x), dec(y), dec(z), it.get("arrival_ns")))
        else:
            items.append(("t", it["tick"]))
    return run_v2(items, RMAX)


def summarise_v2(p):
    ev = []
    for e in p.events:
        d = {"kind": e.kind, "candidate": e.candidate_id, "t_event_ns": e.t_event_ns,
             "t_deadline_ns": e.t_deadline_ns, "t_processed_ns": e.t_processed_ns,
             "value": e.value, "calibrated": e.calibrated}
        for k in ("m_peak_g", "saturated", "pre_covered", "pre_n", "m_min_pre_g", "T_ff_s", "d_drop",
                  "sigma_pre_g", "s_peak", "s_imp", "n_blocks", "n_valid", "f_valid", "f_still",
                  "sigma_vec_med_g", "block_classes", "theta_deg", "cumulative", "retraction", "by_peak_g", "m_g"):
            if k in e.features:
                d[k] = e.features[k]
        ev.append(d)
    return clean({"counts": dict(p.counts), "events": ev})


# ---------------- vector definitions ----------------
streams = {}
notes = {}

# 1. the 18 historical vectors, unchanged inputs
for name, (samples, ticks, desc) in mv.vectors.items():
    streams[name] = to_stream(samples, ticks, final=31 * NS)
    notes[name] = desc

imp = lambda t: (t, 0.0, 0.0, 3.0 * G0) if t == 5 * NS else flat(t)

# 2. reviewer scenarios A-G
s = [imp(t) for t in grid(0, 30 * NS) if not (9_760_000_000 < t < 10_240_000_000)]
streams["ADV_A_gap_straddles_block_edge"] = to_stream(s, final=31 * NS)
notes["ADV_A_gap_straddles_block_edge"] = "480 ms gap (9.76-10.24 s) across the 10.0 s block edge. v2: both blocks invalid."

s = []
for t in grid(0, 30 * NS):
    if t == 5 * NS:
        s.append((t, 0.0, 0.0, 3 * G0))
    elif t >= 5_500_000_000:
        s.append((t, 0.0, 0.0, RMAX))
    else:
        s.append(flat(t))
streams["ADV_B_constant_saturation"] = to_stream(s, final=31 * NS)
notes["ADV_B_constant_saturation"] = "Readings stuck at maxRange after the impact. v2: blocks saturated -> no POST."

pk = {5 * NS: 3.0, 12 * NS: 7.0}
s = [((t, 0.0, 0.0, pk[t] * G0) if t in pk else flat(t)) for t in grid(0, 40 * NS)]
streams["ADV_C_second_larger_impact"] = to_stream(s, final=41 * NS)
notes["ADV_C_second_larger_impact"] = "3 g at 5 s, 7 g at 12 s. v2: candidate 1 superseded and retracted (-2.0); candidate 2 at t_p = 12 s."

s = [((t, 0.0, 0.0, 3 * G0) if t == 0 else flat(t)) for t in grid(0, 30 * NS)]
streams["ADV_D_no_pre_history"] = to_stream(s, final=31 * NS)
notes["ADV_D_no_pre_history"] = "Impact is the first sample. v2: T_ff and d_drop undefined (null), not 0."

s = []
for t in grid(4_800_000_000, 35 * NS):
    s.append((t, 0.0, 0.0, 0.2) if t < 5 * NS else ((t, 0.0, 0.0, 3 * G0) if t == 5 * NS else flat(t)))
streams["ADV_D2_stream_starts_in_free_fall"] = to_stream(s, final=36 * NS)
notes["ADV_D2_stream_starts_in_free_fall"] = "Stream starts 0.2 s before impact, already in free fall. v2 refuses to estimate T_ff (trade-off)."

s = [imp(t) for t in grid(0, 8 * NS)]
streams["ADV_E_late_final_timer"] = to_stream(s, ticks=[40 * NS])
notes["ADV_E_late_final_timer"] = "Samples stop at 7.98 s; one timer call at 40 s. v2: t_processed = 40 s, t_deadline = 15 s and 25 s."

s = []
for t in grid(0, 30 * NS):
    ts = t / NS
    if t == 5 * NS:
        s.append((t, 0.0, 0.0, 3 * G0))
    elif ts > 5.0:
        th = 1.0 * (ts - 5.0)
        s.append((t, G0 * math.sin(th), 0.0, G0 * math.cos(th)))
    else:
        s.append(flat(t))
streams["ADV_F_rotation_constant_magnitude"] = to_stream(s, final=31 * NS)
notes["ADV_F_rotation_constant_magnitude"] = "Gravity rotates at 1 rad/s after impact, |a| = 1 g. v2: sigma_vec ~0.284 g -> active -> rejected."

# G: batch 12.0-14.0 s delivered at clock 15.0 s after a timer call at 14.5 s
st = [{"s": [t, *[enc(v) for v in imp(t)[1:]]]} for t in grid(0, 12 * NS)]
st.append({"tick": 14_500_000_000})
for t in grid(12 * NS, 14 * NS):
    st.append({"s": [t, *[enc(v) for v in imp(t)[1:]]], "arrival_ns": 15 * NS})
for t in grid(14 * NS, 30 * NS):
    st.append({"s": [t, *[enc(v) for v in imp(t)[1:]]]})
st.append({"tick": 31 * NS})
streams["ADV_G_late_batch_watermark"] = st
notes["ADV_G_late_batch_watermark"] = "Timer at 14.5 s (watermark 14.3 s) runs before a delayed batch 12.0-14.0 s. v2: 115 late samples counted (12.00-14.28 s, all before the 14.3 s watermark); blocks [11,12) [12,13) [13,14) invalid because they were finalised before the batch arrived."

# 3. boundary tests
def single(peaks, t_end=30 * NS, start=0):
    return [((t, 0.0, 0.0, peaks[t] * G0) if t in peaks else flat(t)) for t in grid(start, t_end)]

streams["BND_trigger_just_below"] = to_stream(single({5 * NS: 1.3999}), final=31 * NS)
notes["BND_trigger_just_below"] = "Peak 1.3999 g: no candidate."
streams["BND_trigger_just_above"] = to_stream(single({5 * NS: 1.4001}), final=31 * NS)
notes["BND_trigger_just_above"] = "Peak 1.4001 g: candidate; s_peak = 0.0000625."
streams["BND_cluster_edge_inclusive"] = to_stream(single({5 * NS: 2.0, 5_740_000_000: 2.5}), final=31 * NS)
notes["BND_cluster_edge_inclusive"] = "Second peak at t0+0.74 s joins the cluster: t_p = 5.74 s, one candidate."
streams["BND_cluster_edge_exact"] = to_stream([(t, 0, 0, G0) for t in grid(0, 30 * NS)][:250] +
                                              [(5 * NS, 0.0, 0.0, 2.0 * G0), (5_750_000_000, 0.0, 0.0, 2.5 * G0)] +
                                              [(t, 0.0, 0.0, G0) for t in grid(5_760_000_000, 30 * NS)], final=31 * NS)
notes["BND_cluster_edge_exact"] = "Samples at exactly t0 and t0+0.75 s (no samples between): the second joins the cluster (closed window)."
streams["BND_after_cluster_larger_supersedes"] = to_stream(single({5 * NS: 2.0, 5_760_000_000: 2.5}), final=31 * NS)
notes["BND_after_cluster_larger_supersedes"] = "Larger peak 0.76 s after t0 (cluster closed): supersedes; two candidates."
streams["BND_tie_earliest"] = to_stream(single({5 * NS: 2.0, 5_200_000_000: 2.0}), final=31 * NS)
notes["BND_tie_earliest"] = "Equal peaks: t_p is the earlier (5.00 s)."
streams["BND_equal_peak_no_supersede"] = to_stream(single({5 * NS: 2.0, 9 * NS: 2.0}), final=31 * NS)
notes["BND_equal_peak_no_supersede"] = "Equal later peak during observation does not supersede (strict >)."

def gap_case(gap_ns):
    # gap inside block [10, 11): last sample 10.30, next 10.30+gap
    a = 10_300_000_000
    s = [imp(t) for t in grid(0, a + 1)]
    s += [imp(t) for t in grid(a + gap_ns, 30 * NS)] if gap_ns % DT == 0 else \
         [imp(a + gap_ns)] + [imp(t) for t in grid(a + gap_ns + DT, 30 * NS)]
    return s
streams["BND_gap_exactly_limit"] = to_stream(gap_case(250_000_000), final=31 * NS)
notes["BND_gap_exactly_limit"] = "A 0.250 s gap inside one block: block valid (<= limit)."
streams["BND_gap_limit_plus_1ns"] = to_stream(gap_case(250_000_001), final=31 * NS)
notes["BND_gap_limit_plus_1ns"] = "A 0.250000001 s gap: that block invalid."
streams["BND_saturation_equality"] = to_stream(single({5 * NS: 0.98 * RMAX / G0}), final=31 * NS)
notes["BND_saturation_equality"] = "Component exactly 0.98 x maxRange: saturated = true."

# checkpoint telescoping with partial stillness then movement after 10 s (no rejection)
s = []
for t in grid(0, 30 * NS):
    ts = t / NS
    if t == 5 * NS:
        s.append((t, 0.0, 0.0, 3 * G0))
    elif 15.0 <= ts < 18.0:
        s.append((t, 0.0, 0.0, G0 * (1 + 0.3 * math.sin(2 * math.pi * 2 * (ts - 15.0)))))
    else:
        s.append(flat(t))
streams["BND_checkpoints_telescope"] = to_stream(s, final=31 * NS)
notes["BND_checkpoints_telescope"] = "Still until 15 s, active 15-18 s, still after. POST at 15 s (+1.5) then at 25 s (cumulative 1.5*ramp(15/18)); sum of POST values = final cumulative."

# rejection after a positive checkpoint -> retraction
s = []
for t in grid(0, 30 * NS):
    ts = t / NS
    if t == 5 * NS:
        s.append((t, 0.0, 0.0, 3 * G0))
    elif ts >= 15.0:
        s.append((t, 0.0, 0.0, G0 * (1 + 0.3 * math.sin(2 * math.pi * 2 * (ts - 15.0)))))
    else:
        s.append(flat(t))
streams["BND_reject_after_checkpoint_retracts"] = to_stream(s, final=31 * NS)
notes["BND_reject_after_checkpoint_retracts"] = "Still until 15 s, then sustained movement: POST +1.5 at 15 s, rejection at 19 s with RETRACT -3.5 (impact 2.0 + post 1.5)."

# ---------------- run and write ----------------
def build_and_write():
    inputs = {"schema": "soswitch-imu-fixture/2", "maxRange_ms2": RMAX,
              "encoding": "see make_fixtures_v2.py docstring", "streams": {}}
    exp_v2 = {"schema": "soswitch-imu-expected/2", "reference": "imu_reference_v2.py", "results": {}}
    exp_v1 = {"schema": "soswitch-imu-expected/1-historical", "reference": "imu_reference.py (v1)", "results": {}}

    for name, st in streams.items():
        inputs["streams"][name] = {"note": notes[name], "stream": st}
        p = run_stream_v2(st)
        exp_v2["results"][name] = summarise_v2(p)

    for name, (samples, ticks, desc) in mv.vectors.items():
        p = run_v1(samples, RMAX, end_tick_ns=31 * NS, ticks=ticks)
        ev = []
        for e in p.events:
            d = {"kind": e.kind, "candidate": e.candidate_id, "t_event_ns": e.t_event_ns, "t_emit_ns": e.t_emit_ns,
                 "value": e.value, "calibrated": e.calibrated}
            for k in ("m_peak_g", "saturated", "m_min_pre_g", "T_ff_s", "d_drop", "sigma_pre_g", "theta_deg",
                      "jerk_peak_g_per_s", "f_valid", "f_still", "sigma_post_med_g", "block_classes", "s_peak",
                      "s_imp", "s_still", "pre_n"):
                if k in e.features:
                    d[k] = e.features[k]
            ev.append(d)
        exp_v1["results"][name] = clean({"counts": dict(p.counts), "events": ev})

    with open("fixtures_inputs_v2.json", "w") as f:
        json.dump(inputs, f, allow_nan=False)
    with open("expected_v2.json", "w") as f:
        json.dump(exp_v2, f, allow_nan=False, indent=1)
    with open("expected_v1_historical.json", "w") as f:
        json.dump(exp_v1, f, allow_nan=False, indent=1)

    return exp_v2

if __name__ == "__main__":
    exp_v2 = build_and_write()
    for name, r in exp_v2["results"].items():
        print(name, r["counts"])
        for e in r["events"]:
            short = {k: (round(v, 6) if isinstance(v, float) else v) for k, v in e.items()
                     if k in ("kind", "candidate", "t_event_ns", "t_deadline_ns", "t_processed_ns", "value", "m_g",
                              "m_peak_g", "pre_covered", "T_ff_s", "d_drop", "f_valid", "f_still", "block_classes",
                              "cumulative", "theta_deg", "sigma_vec_med_g")}
            for k in ("t_event_ns", "t_deadline_ns", "t_processed_ns"):
                if k in short and short[k] is not None:
                    short[k] = short[k] / NS
            print("   ", short)
