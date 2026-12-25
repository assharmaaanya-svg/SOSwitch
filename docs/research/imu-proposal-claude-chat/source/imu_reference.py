"""
SOSwitch IMU specification v1 - Python reference implementation.

Purpose: an independent, causal reference for the IMU feature extraction and
candidate-event model in "SOSwitch IMU mathematics: research report and
specification v1". It is used to generate test vectors for the Kotlin
implementation. It is NOT a validated fall detector. Synthetic signals used
with it are NOT representative of human falls.

Conventions
- Timestamps: integer nanoseconds (SensorEvent.timestamp, elapsedRealtimeNanos base).
- Accelerometer input: m/s^2 in the device frame, as Android TYPE_ACCELEROMETER
  reports it (specific force: reads +g upward when at rest).
- Internally, magnitudes are in units of standard gravity g0 = 9.80665 m/s^2.
- All statistics are population statistics (divide by n).
- Windows are half-open [start, end) unless stated.
"""
from __future__ import annotations

import json
import math
from dataclasses import dataclass, field, asdict
from typing import List, Optional

G0 = 9.80665  # m/s^2, standard gravity (exact by definition)
NS = 1_000_000_000

PARAMS = {
    "T_TRIG_G": 1.4,          # candidate trigger on magnitude [g]
    "W_CLUSTER_S": 0.75,      # impact cluster window after first trigger [s]
    "PRE_PEAK_S": 1.0,        # pre-peak window for min and free-fall [s]
    "PRE_ACT_FROM_S": 3.0,    # pre-activity window starts t_p - 3.0 s
    "PRE_ACT_TO_S": 1.0,      # ... and ends t_p - 1.0 s
    "FF_THR_G": 0.35,         # free-fall threshold on magnitude [g]
    "FF_MAX_GAP_S": 0.10,     # a gap longer than this breaks a free-fall run [s]
    "FF_RAMP_LO_S": 0.10,     # drop-likeness ramp start [s]
    "FF_RAMP_HI_S": 0.25,     # drop-likeness ramp end [s]
    "SETTLE_S": 2.0,          # post-peak settling, excluded from stillness [s]
    "T_OBS_S": 20.0,          # observation horizon after the peak [s]
    "BLOCK_S": 1.0,           # stillness block length [s]
    "BLOCK_MIN_N": 10,        # minimum samples for a valid block
    "BLOCK_MAX_GAP_S": 0.25,  # maximum gap inside a valid block (incl. edges) [s]
    "SIG_STILL_G": 0.03,      # block std below this -> still [g]
    "SIG_ACT_G": 0.15,        # block std at or above this -> active [g]
    "REJ_WIN": 5,             # look at the last 5 finalised blocks
    "REJ_ACT": 4,             # reject if >= 4 of them are active
    "F_VALID_MIN": 0.8,       # minimum fraction of valid blocks to emit stillness
    "SAT_FRAC": 0.98,         # |component| >= 0.98 * maxRange -> saturated
    "ORI_PRE_FROM_S": 2.0,    # orientation pre window [t_p-2.0, t_p-1.0)
    "ORI_PRE_TO_S": 1.0,
    "ORI_POST_FROM_S": 2.0,   # orientation post window [t_p+2.0, t_p+4.0)
    "ORI_POST_TO_S": 4.0,
    "ORI_MIN_N": 5,
    "ORI_MIN_NORM_G": 0.5,
    "JERK_DT_MIN_S": 0.005,
    "JERK_DT_MAX_S": 0.10,
    "PRE_ACT_MIN_N": 10,
    # Milestone-1 heuristic (UNVALIDATED; not a probability, not an LLR)
    "PEAK_LO_G": 1.4,
    "PEAK_HI_G": 3.0,
    "DROP_PENALTY": 0.5,
    "STILL_LO": 0.5,
    "STILL_HI": 0.9,
    "LAMBDA_IMP_MAX": 2.0,
    "LAMBDA_STILL_MAX": 1.5,
}


def ramp(x: float, lo: float, hi: float) -> float:
    """clamp((x-lo)/(hi-lo), 0, 1); NaN in -> NaN out."""
    if x is None or (isinstance(x, float) and math.isnan(x)):
        return float("nan")
    if x <= lo:
        return 0.0
    if x >= hi:
        return 1.0
    return (x - lo) / (hi - lo)


class Welford:
    """Numerically stable running mean/variance (population)."""
    __slots__ = ("n", "mean", "m2")

    def __init__(self):
        self.n = 0
        self.mean = 0.0
        self.m2 = 0.0

    def add(self, x: float):
        self.n += 1
        d = x - self.mean
        self.mean += d / self.n
        self.m2 += d * (x - self.mean)

    def pop_std(self) -> float:
        if self.n == 0:
            return float("nan")
        return math.sqrt(max(self.m2, 0.0) / self.n)


@dataclass
class Sample:
    t: int          # ns
    ax: float       # m/s^2
    ay: float
    az: float
    m: float        # g
    sat: bool


@dataclass
class Block:
    start: int
    end: int
    n: int = 0
    first_t: Optional[int] = None
    last_t: Optional[int] = None
    max_gap: int = 0          # ns, internal gaps only (edges added at finalise)
    w: Welford = field(default_factory=Welford)
    valid: Optional[bool] = None
    std_g: float = float("nan")
    cls: str = ""             # "still" | "mid" | "active" | "invalid"


@dataclass
class Event:
    kind: str                 # IMPACT | STILLNESS | DIAG_REJECTED_ACTIVE | DIAG_POST_COVERAGE_LOW
    candidate_id: int
    t_event_ns: int
    t_emit_ns: int
    value: Optional[float]    # heuristic weight (milestone 1); None for diagnostics
    calibrated: bool
    features: dict


def angle_deg(u, v) -> float:
    cx = u[1] * v[2] - u[2] * v[1]
    cy = u[2] * v[0] - u[0] * v[2]
    cz = u[0] * v[1] - u[1] * v[0]
    cross = math.sqrt(cx * cx + cy * cy + cz * cz)
    dot = u[0] * v[0] + u[1] * v[1] + u[2] * v[2]
    return math.degrees(math.atan2(cross, dot))


class ImuPipeline:
    def __init__(self, max_range_ms2: float, params: dict = PARAMS):
        self.P = dict(params)
        self.rmax = max_range_ms2
        self.hist: List[Sample] = []   # reference keeps full history; only past samples are read
        self.last_t: Optional[int] = None
        self.counts = {"invalid": 0, "duplicate": 0, "out_of_order": 0, "accepted": 0}
        self.state = "IDLE"
        self.events: List[Event] = []
        self.cand_id = 0
        # candidate fields
        self.t0 = None
        self.tp = None
        self.mpeak = None
        self.sat_cluster = False
        self.blocks: List[Block] = []
        self.next_block = 0

    # ---------- helpers ----------
    def s(self, key) -> int:
        return int(round(self.P[key] * NS))

    def window(self, a: int, b: int) -> List[Sample]:
        return [x for x in self.hist if a <= x.t < b]

    # ---------- input ----------
    def push(self, t_ns: int, ax: float, ay: float, az: float):
        vals = (ax, ay, az)
        if not all(isinstance(v, (int, float)) and math.isfinite(v) for v in vals):
            self.counts["invalid"] += 1
            return
        if self.last_t is not None:
            if t_ns == self.last_t:
                self.counts["duplicate"] += 1
                return
            if t_ns < self.last_t:
                self.counts["out_of_order"] += 1
                return
        # time has advanced to t_ns: finalise anything that ended at or before it
        self.tick(t_ns)
        sat = any(abs(v) >= self.P["SAT_FRAC"] * self.rmax for v in vals)
        m = math.sqrt(ax * ax + ay * ay + az * az) / G0
        smp = Sample(t_ns, float(ax), float(ay), float(az), m, sat)
        self.hist.append(smp)
        self.last_t = t_ns
        self.counts["accepted"] += 1
        self._on_sample(smp)

    def tick(self, now_ns: int):
        """Called on every accepted sample (before it is added) and by a
        monotonic timer. Finalises cluster and blocks whose end <= now."""
        if self.state == "CLUSTER" and now_ns > self.t0 + self.s("W_CLUSTER_S"):
            self._close_cluster()
        if self.state == "OBSERVING":
            while self.next_block < len(self.blocks) and self.blocks[self.next_block].end <= now_ns:
                self._finalise_block(self.blocks[self.next_block])
                self.next_block += 1
                if self.state != "OBSERVING":
                    return
                if self._check_reject():
                    return
            if self.next_block >= len(self.blocks):
                self._complete()

    # ---------- state machine ----------
    def _on_sample(self, x: Sample):
        if self.state == "IDLE":
            if x.m >= self.P["T_TRIG_G"]:
                self.cand_id += 1
                self.t0 = x.t
                self.tp = x.t
                self.mpeak = x.m
                self.sat_cluster = x.sat
                self.state = "CLUSTER"
        elif self.state == "CLUSTER":
            # x.t <= t0 + W_CLUSTER here (otherwise tick() closed the cluster)
            if x.m > self.mpeak:
                self.mpeak = x.m
                self.tp = x.t
            self.sat_cluster = self.sat_cluster or x.sat
        elif self.state == "OBSERVING":
            if self.next_block < len(self.blocks):
                b = self.blocks[self.next_block]
                if b.start <= x.t < b.end:
                    self._add_to_block(b, x)

    def _close_cluster(self):
        nb = int(round((self.P["T_OBS_S"] - self.P["SETTLE_S"]) / self.P["BLOCK_S"]))
        st = self.tp + self.s("SETTLE_S")
        bl = self.s("BLOCK_S")
        self.blocks = [Block(st + i * bl, st + (i + 1) * bl) for i in range(nb)]
        self.next_block = 0
        self.state = "OBSERVING"
        # Samples already received that fall inside blocks (possible if the
        # cluster closed late) are added now; they are past samples.
        for x in self.hist:
            for b in self.blocks:
                if b.start <= x.t < b.end:
                    self._add_to_block(b, x)

    def _add_to_block(self, b: Block, x: Sample):
        if b.last_t is not None:
            b.max_gap = max(b.max_gap, x.t - b.last_t)
        else:
            b.first_t = x.t
        b.last_t = x.t
        b.n += 1
        b.w.add(x.m)

    def _finalise_block(self, b: Block):
        if b.n == 0:
            b.valid = False
        else:
            gap = max(b.max_gap, b.first_t - b.start, b.end - b.last_t)
            b.valid = (b.n >= self.P["BLOCK_MIN_N"]) and (gap <= self.s("BLOCK_MAX_GAP_S"))
        if not b.valid:
            b.cls = "invalid"
            return
        b.std_g = b.w.pop_std()
        if b.std_g < self.P["SIG_STILL_G"]:
            b.cls = "still"
        elif b.std_g >= self.P["SIG_ACT_G"]:
            b.cls = "active"
        else:
            b.cls = "mid"

    def _check_reject(self) -> bool:
        done = self.blocks[: self.next_block]
        if len(done) < self.P["REJ_WIN"]:
            return False
        last = done[-self.P["REJ_WIN"]:]
        if sum(1 for b in last if b.cls == "active") >= self.P["REJ_ACT"]:
            t_emit = last[-1].end
            self.events.append(Event("DIAG_REJECTED_ACTIVE", self.cand_id, self.tp, t_emit, None, False,
                                     {"blocks_finalised": len(done)}))
            self._reset()
            return True
        return False

    def _reset(self):
        self.state = "IDLE"
        self.t0 = self.tp = self.mpeak = None
        self.sat_cluster = False
        self.blocks = []
        self.next_block = 0

    def _complete(self):
        f = self._features()
        P = self.P
        t_emit = self.tp + self.s("T_OBS_S")
        d_drop = f["d_drop"] if not math.isnan(f["d_drop"]) else 0.0
        s_peak = ramp(f["m_peak_g"], P["PEAK_LO_G"], P["PEAK_HI_G"])
        s_imp = s_peak * (1.0 - P["DROP_PENALTY"] * d_drop)
        f["s_peak"] = s_peak
        f["s_imp"] = s_imp
        self.events.append(Event("IMPACT", self.cand_id, self.tp, t_emit,
                                 P["LAMBDA_IMP_MAX"] * s_imp, False, dict(f)))
        if f["f_valid"] >= P["F_VALID_MIN"]:
            s_still = ramp(f["f_still"], P["STILL_LO"], P["STILL_HI"])
            g = dict(f)
            g["s_still"] = s_still
            self.events.append(Event("STILLNESS", self.cand_id, t_emit, t_emit,
                                     P["LAMBDA_STILL_MAX"] * s_still, False, g))
        else:
            self.events.append(Event("DIAG_POST_COVERAGE_LOW", self.cand_id, self.tp, t_emit, None, False,
                                     {"f_valid": f["f_valid"]}))
        self._reset()

    # ---------- features ----------
    def _features(self) -> dict:
        P = self.P
        tp = self.tp
        f = {"t_p_ns": tp, "m_peak_g": self.mpeak, "saturated": self.sat_cluster}
        # pre-peak minimum
        pre = self.window(tp - self.s("PRE_PEAK_S"), tp)
        f["pre_n"] = len(pre)
        f["m_min_pre_g"] = min((x.m for x in pre), default=float("nan"))
        # free-fall run duration on [tp-1, tp] (includes peak sample as terminator)
        ff_s = [x for x in self.hist if tp - self.s("PRE_PEAK_S") <= x.t <= tp]
        f["T_ff_s"] = self._ff_duration(ff_s)
        f["d_drop"] = ramp(f["T_ff_s"], P["FF_RAMP_LO_S"], P["FF_RAMP_HI_S"])
        # pre-activity
        pa = self.window(tp - self.s("PRE_ACT_FROM_S"), tp - self.s("PRE_ACT_TO_S"))
        if len(pa) >= P["PRE_ACT_MIN_N"]:
            w = Welford()
            for x in pa:
                w.add(x.m)
            f["sigma_pre_g"] = w.pop_std()
        else:
            f["sigma_pre_g"] = float("nan")
        # orientation change (classifier feature only)
        a = self.window(tp - self.s("ORI_PRE_FROM_S"), tp - self.s("ORI_PRE_TO_S"))
        b = self.window(tp + self.s("ORI_POST_FROM_S"), tp + self.s("ORI_POST_TO_S"))
        f["theta_deg"] = float("nan")
        if len(a) >= P["ORI_MIN_N"] and len(b) >= P["ORI_MIN_N"]:
            u = [sum(x.ax for x in a) / len(a), sum(x.ay for x in a) / len(a), sum(x.az for x in a) / len(a)]
            v = [sum(x.ax for x in b) / len(b), sum(x.ay for x in b) / len(b), sum(x.az for x in b) / len(b)]
            nu = math.sqrt(sum(c * c for c in u)) / G0
            nv = math.sqrt(sum(c * c for c in v)) / G0
            if nu >= P["ORI_MIN_NORM_G"] and nv >= P["ORI_MIN_NORM_G"]:
                f["theta_deg"] = angle_deg(u, v)
        # jerk (classifier feature only; sampling-rate dependent)
        jw = [x for x in self.hist if tp - self.s("PRE_PEAK_S") // 2 <= x.t <= tp + self.s("PRE_PEAK_S") // 2]
        jmax = float("nan")
        idx = {id(x): i for i, x in enumerate(self.hist)}
        for x in jw:
            i = idx[id(x)]
            if i == 0:
                continue
            p = self.hist[i - 1]
            dt = (x.t - p.t) / NS
            if P["JERK_DT_MIN_S"] <= dt <= P["JERK_DT_MAX_S"]:
                d = math.sqrt((x.ax - p.ax) ** 2 + (x.ay - p.ay) ** 2 + (x.az - p.az) ** 2) / G0
                j = d / dt
                jmax = j if math.isnan(jmax) else max(jmax, j)
        f["jerk_peak_g_per_s"] = jmax
        # post-impact blocks
        nb = len(self.blocks)
        valid = [bk for bk in self.blocks if bk.valid]
        f["n_blocks"] = nb
        f["n_valid"] = len(valid)
        f["f_valid"] = len(valid) / nb if nb else 0.0
        f["f_still"] = (sum(1 for bk in valid if bk.cls == "still") / len(valid)) if valid else float("nan")
        stds = sorted(bk.std_g for bk in valid)
        if stds:
            k = len(stds)
            f["sigma_post_med_g"] = stds[k // 2] if k % 2 else 0.5 * (stds[k // 2 - 1] + stds[k // 2])
        else:
            f["sigma_post_med_g"] = float("nan")
        f["block_classes"] = "".join({"still": "S", "mid": "M", "active": "A", "invalid": "-"}[bk.cls]
                                     for bk in self.blocks)
        return f

    def _ff_duration(self, s: List[Sample]) -> float:
        thr = self.P["FF_THR_G"]
        gmax = self.s("FF_MAX_GAP_S")
        best = 0
        i = 0
        n = len(s)
        while i < n:
            if s[i].m < thr:
                j = i
                k = i
                while k + 1 < n and s[k + 1].m < thr and (s[k + 1].t - s[k].t) <= gmax:
                    k += 1
                # run is s[j..k]
                if k + 1 < n and (s[k + 1].t - s[k].t) <= gmax:
                    d = s[k + 1].t - s[j].t
                else:
                    d = s[k].t - s[j].t
                best = max(best, d)
                i = k + 1
            else:
                i += 1
        return best / NS


def run(samples, max_range, end_tick_ns=None, ticks=None, params=PARAMS):
    p = ImuPipeline(max_range, params)
    tk = sorted(ticks or [])
    ti = 0
    for (t, ax, ay, az) in samples:
        while ti < len(tk) and tk[ti] <= t:
            p.tick(tk[ti])
            ti += 1
        p.push(t, ax, ay, az)
    while ti < len(tk):
        p.tick(tk[ti])
        ti += 1
    if end_tick_ns is not None:
        p.tick(end_tick_ns)
    return p
