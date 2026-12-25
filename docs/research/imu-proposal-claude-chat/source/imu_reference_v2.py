"""
SOSwitch IMU specification v2 - Python reference implementation.

Changes from v1 (see the v2 changelog for reasons):
  * Watermark-based finalisation; three timestamps per item (event, deadline, processed).
  * Late samples are counted and never change finalised state or open candidates.
  * Coverage rule uses real inter-sample gaps, including gaps that straddle a block edge.
  * Stillness uses the vector spread sigma_vec = sqrt(var_x+var_y+var_z)/g0, a
    plausible-mean check |mean m - 1| <= STILL_MEAN_TOL, and saturated samples
    invalidate a block.
  * A larger impact during observation supersedes the current candidate.
  * Triggers need a rising edge (previous on-time sample below T_TRIG), so a
    sensor stuck above the trigger cannot open candidate after candidate.
  * A late sample at or above T_TRIG is counted and reported (DIAG_LATE_TRIGGER).
  * Pre-impact features are undefined (NaN) unless their window is covered.
  * Sequential evidence: IMPACT at cluster close, POST increments at checkpoints;
    POST items telescope so their running sum equals the current cumulative target.
    A rejected or superseded candidate gets one RETRACT item that returns its total to 0.
  * Jerk replaced by a fixed-lag difference J_tau (logged only).

Not a validated detector. Synthetic test signals are not human falls.
Units: timestamps int ns; acceleration input m/s^2; magnitudes in g (g0 = 9.80665).
Population statistics. Half-open windows [a, b) unless stated.
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field
from typing import List, Optional

G0 = 9.80665
NS = 1_000_000_000

PARAMS_V2 = {
    "T_TRIG_G": 1.4,
    "W_CLUSTER_S": 0.75,
    "PRE_PEAK_S": 1.0,
    "PRE_ACT_FROM_S": 3.0,
    "PRE_ACT_TO_S": 1.0,
    "PRE_ACT_MIN_N": 10,
    "FF_THR_G": 0.35,
    "G_FF_S": 0.10,           # max gap for the pre-peak window and free-fall runs
    "FF_RAMP_LO_S": 0.10,
    "FF_RAMP_HI_S": 0.25,
    "SETTLE_S": 2.0,
    "T_OBS_S": 20.0,
    "BLOCK_S": 1.0,
    "BLOCK_MIN_N": 10,
    "G_BLOCK_S": 0.25,        # max inter-sample gap overlapping a block or the pre-activity window
    "SIG_STILL_G": 0.03,      # on sigma_vec
    "SIG_ACT_G": 0.15,        # on sigma_vec
    "STILL_MEAN_TOL_G": 0.10, # |mean m - 1| above this -> block uninterpretable (invalid)
    "REJ_WIN": 5,
    "REJ_ACT": 4,
    "F_VALID_MIN": 0.8,
    "SAT_FRAC": 0.98,
    "CHECKPOINTS_S": (10.0, 20.0),   # after t_p; last must equal T_OBS_S
    "ORI_PRE_FROM_S": 2.0, "ORI_PRE_TO_S": 1.0,
    "ORI_POST_FROM_S": 2.0, "ORI_POST_TO_S": 4.0,
    "ORI_MIN_N": 5, "ORI_MIN_NORM_G": 0.5,
    "JTAU_S": 0.05,           # fixed-lag difference (logged only)
    "LATENCY_S": 0.0,         # maxReportLatency configured for the listener
    "MARGIN_S": 0.2,          # watermark margin
    # milestone-1 heuristic (UNVALIDATED; not a probability, not an LLR)
    "PEAK_LO_G": 1.4, "PEAK_HI_G": 3.0, "DROP_PENALTY": 0.5,
    "STILL_LO": 0.5, "STILL_HI": 0.9,
    "W_IMP_MAX": 2.0, "W_POST_MAX": 1.5,
}


def ramp(x, lo, hi):
    if x is None or (isinstance(x, float) and math.isnan(x)):
        return float("nan")
    if x <= lo:
        return 0.0
    if x >= hi:
        return 1.0
    return (x - lo) / (hi - lo)


class Welford:
    __slots__ = ("n", "mean", "m2")

    def __init__(self):
        self.n, self.mean, self.m2 = 0, 0.0, 0.0

    def add(self, x):
        self.n += 1
        d = x - self.mean
        self.mean += d / self.n
        self.m2 += d * (x - self.mean)

    def var(self):
        return max(self.m2, 0.0) / self.n if self.n else float("nan")


@dataclass
class Sample:
    t: int
    ax: float
    ay: float
    az: float
    m: float
    sat: bool


@dataclass
class Event:
    kind: str            # IMPACT | POST | RETRACT | DIAG_SUPERSEDED | DIAG_REJECTED_ACTIVE | DIAG_POST_COVERAGE_LOW | DIAG_LATE_TRIGGER
    candidate_id: int
    t_event_ns: int      # physical event time (t_p)
    t_deadline_ns: int   # data-time the item refers to (cluster end or checkpoint)
    t_processed_ns: int  # clock/arrival time at which it was produced
    value: Optional[float]
    calibrated: bool
    features: dict
    hypothesis: str = "H_fall_not_up"   # evidence is about H, never about E (needs help)


def angle_deg(u, v):
    cx = u[1] * v[2] - u[2] * v[1]
    cy = u[2] * v[0] - u[0] * v[2]
    cz = u[0] * v[1] - u[1] * v[0]
    return math.degrees(math.atan2(math.sqrt(cx * cx + cy * cy + cz * cz),
                                   u[0] * v[0] + u[1] * v[1] + u[2] * v[2]))


def clip_cumulative(lam_imp, post_increments, lo, hi):
    """Cumulative clipping (milestone 2). Returns the emitted items such that
    their running sum always equals clip(cumulative raw sum)."""
    out = []
    emitted = 0.0
    raw = 0.0
    for v in [lam_imp] + list(post_increments):
        raw += v
        target = min(max(raw, lo), hi)
        out.append(target - emitted)
        emitted = target
    return out


class ImuPipelineV2:
    def __init__(self, max_range_ms2, params=PARAMS_V2):
        self.P = dict(params)
        assert abs(self.P["CHECKPOINTS_S"][-1] - self.P["T_OBS_S"]) < 1e-12
        self.rmax = max_range_ms2
        self.hist: List[Sample] = []
        self.last_t: Optional[int] = None
        self.W: Optional[int] = None          # watermark
        self.counts = {"invalid": 0, "duplicate": 0, "out_of_order": 0, "late": 0, "late_trigger": 0, "accepted": 0}
        self.prev_m: Optional[float] = None   # magnitude of the previous on-time accepted sample
        self.events: List[Event] = []
        self.cand_id = 0
        self.state = "IDLE"
        self._clear_candidate()

    # ---------- helpers ----------
    def s(self, k):
        return int(round(self.P[k] * NS))

    def _clear_candidate(self):
        self.t0 = self.tp = self.mpeak = None
        self.sat_cluster = False
        self.blocks = []
        self.next_block = 0
        self.cp_blocks = []
        self.next_cp = 0
        self.post_cum = 0.0
        self.imp_value = 0.0
        self.impact_feats = None

    def _prev_sample(self, t):
        prev = None
        for x in self.hist:
            if x.t < t:
                prev = x
            else:
                break
        return prev

    def _next_sample(self, t):
        for x in self.hist:
            if x.t >= t:
                return x
        return None

    def _covered(self, a, b, gmax):
        """True iff every inter-sample interval overlapping [a, b) is <= gmax.
        The interval before the first sample uses the previous sample (or a if none);
        the interval after the last sample in the window uses the next sample (or the watermark)."""
        inside = [x for x in self.hist if a <= x.t < b]
        if not inside:
            return False, 0
        prev = self._prev_sample(a)
        nxt = self._next_sample(b)
        start = prev.t if prev is not None else a
        times = [start] + [x.t for x in inside]
        end = nxt.t if nxt is not None else max(self.W if self.W is not None else b, b)
        times.append(end)
        mg = max(times[i + 1] - times[i] for i in range(len(times) - 1))
        return mg <= self.s_val(gmax), mg

    def s_val(self, seconds):
        return int(round(seconds * NS))

    def _emit(self, kind, t_deadline, proc, value=None, feats=None):
        self.events.append(Event(kind, self.cand_id, self.tp, t_deadline, proc, value, False, feats or {}))

    # ---------- input ----------
    def deliver(self, t, ax, ay, az, arrival=None):
        if arrival is None:
            arrival = t
        vals = (ax, ay, az)
        if not all(isinstance(v, (int, float)) and math.isfinite(v) for v in vals):
            self.counts["invalid"] += 1
            return
        if self.last_t is not None:
            if t == self.last_t:
                self.counts["duplicate"] += 1
                return
            if t < self.last_t:
                self.counts["out_of_order"] += 1
                return
        late = self.W is not None and t < self.W
        sat = any(abs(v) >= self.P["SAT_FRAC"] * self.rmax for v in vals)
        m = math.sqrt(ax * ax + ay * ay + az * az) / G0
        smp = Sample(t, float(ax), float(ay), float(az), m, sat)
        self.hist.append(smp)
        self.last_t = t
        self.counts["accepted"] += 1
        if late:
            self.counts["late"] += 1
            if m >= self.P["T_TRIG_G"]:
                self.counts["late_trigger"] += 1
                self.events.append(Event("DIAG_LATE_TRIGGER", self.cand_id, t, self.W, arrival, None, False,
                                         {"m_g": m}))
            return
        self._advance(t, arrival)
        rising = self.prev_m is None or self.prev_m < self.P["T_TRIG_G"]
        self.prev_m = m
        self._on_sample(smp, arrival, rising)

    def tick(self, now):
        wm = now - self.s("LATENCY_S") - self.s("MARGIN_S")
        self._advance(wm, now)

    def _advance(self, w, proc):
        if self.W is None or w > self.W:
            self.W = w
        W = self.W
        if self.state == "CLUSTER" and W > self.t0 + self.s("W_CLUSTER_S"):
            self._close_cluster(proc)
        if self.state == "OBSERVING":
            while self.next_block < len(self.blocks) and self.blocks[self.next_block]["end"] <= W:
                self._finalise_block(self.blocks[self.next_block])
                self.next_block += 1
                if self._check_reject(proc):
                    return
                if self.next_cp < len(self.cp_blocks) and self.next_block == self.cp_blocks[self.next_cp]:
                    self._checkpoint(proc)
                    self.next_cp += 1
            if self.state == "OBSERVING" and self.next_block >= len(self.blocks):
                self._reset()

    # ---------- state machine ----------
    def _open(self, x):
        self.cand_id += 1
        self.t0 = x.t
        self.tp = x.t
        self.mpeak = x.m
        self.sat_cluster = x.sat
        self.state = "CLUSTER"

    def _on_sample(self, x, proc, rising=True):
        if self.state == "IDLE":
            if x.m >= self.P["T_TRIG_G"] and rising:
                self._open(x)
        elif self.state == "CLUSTER":
            if x.m > self.mpeak:
                self.mpeak = x.m
                self.tp = x.t
            self.sat_cluster = self.sat_cluster or x.sat
        elif self.state == "OBSERVING":
            if x.m >= self.P["T_TRIG_G"] and rising and x.m > self.mpeak:
                self._emit("DIAG_SUPERSEDED", x.t, proc, None, {"by_peak_g": x.m})
                self._retract(x.t, proc)
                self._reset()
                self._open(x)

    def _close_cluster(self, proc):
        P = self.P
        nb = int(round((P["T_OBS_S"] - P["SETTLE_S"]) / P["BLOCK_S"]))
        st = self.tp + self.s("SETTLE_S")
        bl = self.s("BLOCK_S")
        self.blocks = [{"i": i, "start": st + i * bl, "end": st + (i + 1) * bl} for i in range(nb)]
        self.cp_blocks = [int(round((c - P["SETTLE_S"]) / P["BLOCK_S"])) for c in P["CHECKPOINTS_S"]]
        self.next_block = 0
        self.next_cp = 0
        self.post_cum = 0.0
        self.state = "OBSERVING"
        f = self._impact_features()
        d_eff = 0.0 if math.isnan(f["d_drop"]) else f["d_drop"]
        s_peak = ramp(f["m_peak_g"], P["PEAK_LO_G"], P["PEAK_HI_G"])
        f["s_peak"] = s_peak
        f["s_imp"] = s_peak * (1.0 - P["DROP_PENALTY"] * d_eff)
        self.impact_feats = f
        self.imp_value = P["W_IMP_MAX"] * f["s_imp"]
        self._emit("IMPACT", self.t0 + self.s("W_CLUSTER_S"), proc, self.imp_value, dict(f))

    def _impact_features(self):
        P = self.P
        tp = self.tp
        f = {"m_peak_g": self.mpeak, "saturated": self.sat_cluster}
        a, b = tp - self.s("PRE_PEAK_S"), tp
        ok, mg = self._covered(a, b, P["G_FF_S"])
        pre = [x for x in self.hist if a <= x.t < b]
        f["pre_n"] = len(pre)
        f["pre_covered"] = ok
        if ok:
            f["m_min_pre_g"] = min(x.m for x in pre)
            f["T_ff_s"] = self._ff([x for x in self.hist if a <= x.t <= b])
            f["d_drop"] = ramp(f["T_ff_s"], P["FF_RAMP_LO_S"], P["FF_RAMP_HI_S"])
        else:
            f["m_min_pre_g"] = float("nan")
            f["T_ff_s"] = float("nan")
            f["d_drop"] = float("nan")
        a2, b2 = tp - self.s("PRE_ACT_FROM_S"), tp - self.s("PRE_ACT_TO_S")
        ok2, _ = self._covered(a2, b2, P["G_BLOCK_S"])
        pa = [x for x in self.hist if a2 <= x.t < b2]
        if ok2 and len(pa) >= P["PRE_ACT_MIN_N"]:
            w = Welford()
            for x in pa:
                w.add(x.m)
            f["sigma_pre_g"] = math.sqrt(w.var())
        else:
            f["sigma_pre_g"] = float("nan")
        return f

    def _ff(self, s):
        thr = self.P["FF_THR_G"]
        g = self.s("G_FF_S")
        best, i, n = 0, 0, len(s)
        while i < n:
            if s[i].m < thr:
                j = k = i
                while k + 1 < n and s[k + 1].m < thr and s[k + 1].t - s[k].t <= g:
                    k += 1
                d = (s[k + 1].t - s[j].t) if (k + 1 < n and s[k + 1].t - s[k].t <= g) else (s[k].t - s[j].t)
                best = max(best, d)
                i = k + 1
            else:
                i += 1
        return best / NS

    def _finalise_block(self, b):
        P = self.P
        inside = [x for x in self.hist if b["start"] <= x.t < b["end"]]
        b["n"] = len(inside)
        ok, mg = self._covered(b["start"], b["end"], P["G_BLOCK_S"])
        b["max_gap_s"] = mg / NS
        b["sigma_vec_g"] = b["sigma_m_g"] = b["mean_m_g"] = float("nan")
        if len(inside) < P["BLOCK_MIN_N"] or not ok:
            b["cls"] = "invalid"
            return
        if any(x.sat for x in inside):
            b["cls"] = "saturated"
            return
        wx, wy, wz, wm = Welford(), Welford(), Welford(), Welford()
        for x in inside:
            wx.add(x.ax); wy.add(x.ay); wz.add(x.az); wm.add(x.m)
        b["sigma_vec_g"] = math.sqrt(wx.var() + wy.var() + wz.var()) / G0
        b["sigma_m_g"] = math.sqrt(wm.var())
        b["mean_m_g"] = wm.mean
        if abs(wm.mean - 1.0) > P["STILL_MEAN_TOL_G"]:
            b["cls"] = "implausible"
            return
        if b["sigma_vec_g"] < P["SIG_STILL_G"]:
            b["cls"] = "still"
        elif b["sigma_vec_g"] >= P["SIG_ACT_G"]:
            b["cls"] = "active"
        else:
            b["cls"] = "mid"

    def _check_reject(self, proc):
        done = self.blocks[: self.next_block]
        P = self.P
        if len(done) < P["REJ_WIN"]:
            return False
        last = done[-P["REJ_WIN"]:]
        if sum(1 for b in last if b["cls"] == "active") >= P["REJ_ACT"]:
            self._emit("DIAG_REJECTED_ACTIVE", last[-1]["end"], proc, None, {"blocks_finalised": len(done)})
            self._retract(last[-1]["end"], proc)
            self._reset()
            return True
        return False

    def _post_features(self, k):
        done = self.blocks[:k]
        valid = [b for b in done if b["cls"] in ("still", "mid", "active")]
        f = {"n_blocks": k, "n_valid": len(valid), "f_valid": len(valid) / k,
             "f_still": (sum(1 for b in valid if b["cls"] == "still") / len(valid)) if valid else float("nan")}
        sv = sorted(b["sigma_vec_g"] for b in valid)
        if sv:
            n = len(sv)
            f["sigma_vec_med_g"] = sv[n // 2] if n % 2 else 0.5 * (sv[n // 2 - 1] + sv[n // 2])
        else:
            f["sigma_vec_med_g"] = float("nan")
        code = {"still": "S", "mid": "M", "active": "A", "invalid": "-", "saturated": "X", "implausible": "?"}
        f["block_classes"] = "".join(code[b["cls"]] for b in done)
        f["block_n"] = [b["n"] for b in done]
        f["theta_deg"] = self._theta()
        return f

    def _theta(self):
        P = self.P
        tp = self.tp
        a = [x for x in self.hist if tp - self.s("ORI_PRE_FROM_S") <= x.t < tp - self.s("ORI_PRE_TO_S")]
        b = [x for x in self.hist if tp + self.s("ORI_POST_FROM_S") <= x.t < tp + self.s("ORI_POST_TO_S")]
        if len(a) < P["ORI_MIN_N"] or len(b) < P["ORI_MIN_N"]:
            return float("nan")
        u = [sum(x.ax for x in a) / len(a), sum(x.ay for x in a) / len(a), sum(x.az for x in a) / len(a)]
        v = [sum(x.ax for x in b) / len(b), sum(x.ay for x in b) / len(b), sum(x.az for x in b) / len(b)]
        if math.sqrt(sum(c * c for c in u)) / G0 < P["ORI_MIN_NORM_G"] or math.sqrt(sum(c * c for c in v)) / G0 < P["ORI_MIN_NORM_G"]:
            return float("nan")
        return angle_deg(u, v)

    def _checkpoint(self, proc):
        P = self.P
        k = self.cp_blocks[self.next_cp]
        cp_time = self.tp + self.s_val(P["CHECKPOINTS_S"][self.next_cp])
        f = self._post_features(k)
        if f["f_valid"] >= P["F_VALID_MIN"]:
            target = P["W_POST_MAX"] * ramp(f["f_still"], P["STILL_LO"], P["STILL_HI"])
            f["cumulative"] = target
            self._emit("POST", cp_time, proc, target - self.post_cum, f)
            self.post_cum = target
        else:
            self._emit("DIAG_POST_COVERAGE_LOW", cp_time, proc, None, f)

    def _retract(self, t_deadline, proc):
        """Cancel everything this candidate has emitted, so its running total returns to 0
        (same net effect as v1, where rejected candidates emitted nothing)."""
        total = self.imp_value + self.post_cum
        self._emit("RETRACT", t_deadline, proc, -total, {"cumulative": 0.0})

    def _reset(self):
        self.state = "IDLE"
        self._clear_candidate()


def fixed_lag_jerk(samples, tp, tau_s=0.05, half_window_s=0.5, gmax_s=0.10):
    """Logged feature J_tau [g/s]: max over samples t_k in [tp-h, tp+h] of
    |a(t_k) - a_lin(t_k - tau)| / (g0 * tau), a_lin linear interpolation between the
    accepted samples bracketing t_k - tau, used only if that bracket is <= gmax."""
    tau = int(round(tau_s * NS)); h = int(round(half_window_s * NS)); g = int(round(gmax_s * NS))
    best = float("nan")
    ts = [x.t for x in samples]
    for i, x in enumerate(samples):
        if not (tp - h <= x.t <= tp + h):
            continue
        q = x.t - tau
        j = None
        for k in range(len(ts) - 1):
            if ts[k] <= q <= ts[k + 1]:
                j = k
                break
        if j is None or ts[j + 1] - ts[j] > g:
            continue
        a0, a1 = samples[j], samples[j + 1]
        w = (q - a0.t) / (a1.t - a0.t) if a1.t != a0.t else 0.0
        ix = a0.ax + w * (a1.ax - a0.ax); iy = a0.ay + w * (a1.ay - a0.ay); iz = a0.az + w * (a1.az - a0.az)
        d = math.sqrt((x.ax - ix) ** 2 + (x.ay - iy) ** 2 + (x.az - iz) ** 2) / G0 / tau_s
        best = d if math.isnan(best) else max(best, d)
    return best


def run_v2(stream, max_range, params=PARAMS_V2, final_tick=None):
    """stream: list of ('s', t, ax, ay, az[, arrival]) or ('t', now) items, in delivery order."""
    p = ImuPipelineV2(max_range, params)
    for it in stream:
        if it[0] == "s":
            p.deliver(it[1], it[2], it[3], it[4], it[5] if len(it) > 5 else None)
        else:
            p.tick(it[1])
    if final_tick is not None:
        p.tick(final_tick)
    return p
