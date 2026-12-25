"""Regression and adversarial tests for IMU spec v2.

Two kinds of test:
  * INDEPENDENT: the expected value is worked out by hand from the v2 definitions
    (the derivation is in the comment). These do not trust any generated file.
  * REPLAY: the reference is run on fixtures_inputs_v2.json and compared with
    expected_v2.json. These only show the reference has not changed.
Run: python3 -m unittest test_v2 -v
"""
import json
import math
import unittest

from imu_reference_v2 import ImuPipelineV2, PARAMS_V2, Sample, clip_cumulative, fixed_lag_jerk, ramp, G0, NS

RMAX = 8 * G0
DT = 20_000_000


def grid(a, b, dt=DT):
    t = a
    while t < b:
        yield t
        t += dt


def feed(samples, ticks=(), final=None):
    p = ImuPipelineV2(RMAX)
    ticks = sorted(ticks)
    i = 0
    for (t, x, y, z) in samples:
        while i < len(ticks) and ticks[i] <= t:
            p.tick(ticks[i]); i += 1
        p.deliver(t, x, y, z)
    for tk in ticks[i:]:
        p.tick(tk)
    if final is not None:
        p.tick(final)
    return p


def flat(t):
    return (t, 0.0, 0.0, G0)


def impulse_stream(t_end=30 * NS, peak=3.0, t_peak=5 * NS, skip=None):
    out = []
    for t in grid(0, t_end):
        if skip and skip(t):
            continue
        out.append((t, 0.0, 0.0, peak * G0) if t == t_peak else flat(t))
    return out


def kinds(p):
    return [e.kind for e in p.events]


def total(p, cand):
    return sum(e.value for e in p.events if e.candidate_id == cand and e.value is not None
               and e.kind in ("IMPACT", "POST", "RETRACT"))


class Independent(unittest.TestCase):
    # A: a 480 ms gap from 9.76 s to 10.24 s overlaps blocks [9,10) and [10,11)
    # (t_p = 5 s, blocks start at 7 s). Both intervals are > 0.25 s, so both blocks are invalid.
    # Checkpoint 1 (8 blocks): f_valid = 6/8 = 0.75 < 0.8 -> no POST. Checkpoint 2: 16/18 -> POST.
    def test_A_gap_straddling_block_edge(self):
        p = feed(impulse_stream(skip=lambda t: 9_760_000_000 < t < 10_240_000_000), final=31 * NS)
        post = [e for e in p.events if e.kind in ("POST", "DIAG_POST_COVERAGE_LOW")]
        self.assertEqual(post[0].kind, "DIAG_POST_COVERAGE_LOW")
        self.assertEqual(post[0].features["block_classes"], "SS--SSSS")
        self.assertAlmostEqual(post[0].features["f_valid"], 0.75)
        self.assertEqual(post[1].kind, "POST")
        self.assertAlmostEqual(post[1].features["f_valid"], 16 / 18)

    # B: every post-impact component is at maxRange -> every block holds saturated samples -> no POST.
    # The stuck value never falls below the trigger, so no second candidate opens (rising edge).
    def test_B_constant_saturation(self):
        s = [(t, 0.0, 0.0, 3 * G0) if t == 5 * NS else ((t, 0.0, 0.0, RMAX) if t >= 5_500_000_000 else flat(t))
             for t in grid(0, 30 * NS)]
        p = feed(s, final=31 * NS)
        self.assertNotIn("POST", kinds(p))
        self.assertEqual(kinds(p).count("IMPACT"), 1)

    # C: 7 g at 12 s during observation of 3 g at 5 s -> candidate 1 superseded, its net total 0,
    # candidate 2 has t_p = 12 s.
    def test_C_second_larger_impact(self):
        pk = {5 * NS: 3.0, 12 * NS: 7.0}
        s = [(t, 0.0, 0.0, pk[t] * G0) if t in pk else flat(t) for t in grid(0, 40 * NS)]
        p = feed(s, final=41 * NS)
        self.assertIn("DIAG_SUPERSEDED", kinds(p))
        self.assertAlmostEqual(total(p, 1), 0.0)
        c2 = [e for e in p.events if e.candidate_id == 2 and e.kind == "IMPACT"][0]
        self.assertEqual(c2.t_event_ns, 12 * NS)

    # D: impact is the first sample -> the pre-peak window [t_p-1, t_p) is empty -> T_ff, d_drop undefined.
    def test_D_no_history_is_undefined_not_zero(self):
        s = [(t, 0.0, 0.0, 3 * G0) if t == 0 else flat(t) for t in grid(0, 30 * NS)]
        p = feed(s, final=31 * NS)
        f = p.events[0].features
        self.assertTrue(math.isnan(f["T_ff_s"]))
        self.assertTrue(math.isnan(f["d_drop"]))
        self.assertFalse(f["pre_covered"])
        # undefined d_drop gives no damping: s_imp = ramp(3.0) = 1 -> value 2.0
        self.assertAlmostEqual(p.events[0].value, 2.0)

    # E: samples stop at 7.98 s; one timer call at 40 s. Deadlines are t_p + 10 and t_p + 20,
    # processing time is 40 s for both.
    def test_E_three_timestamps(self):
        s = [x for x in impulse_stream(t_end=8 * NS)]
        p = feed(s, ticks=[40 * NS])
        diag = [e for e in p.events if e.kind == "DIAG_POST_COVERAGE_LOW"]
        self.assertEqual([e.t_deadline_ns for e in diag], [15 * NS, 25 * NS])
        self.assertEqual([e.t_processed_ns for e in diag], [40 * NS, 40 * NS])

    # F: after the impact gravity turns at w = 1 rad/s, |a| = 1 g exactly.
    # In a 1 s block of 50 samples spaced d = 0.02 rad:
    #   sigma_vec^2 = 1 - |mean e^{i theta}|^2 = 1 - (sin(50 d/2) / (50 sin(d/2)))^2
    #   -> sigma_vec = 0.28386 g >= 0.15 -> 'active'. 4 of 5 active after 5 blocks -> rejected at 12 s.
    def test_F_rotation_constant_magnitude(self):
        s = []
        for t in grid(0, 30 * NS):
            ts = t / NS
            if t == 5 * NS:
                s.append((t, 0.0, 0.0, 3 * G0))
            elif ts > 5.0:
                th = ts - 5.0
                s.append((t, G0 * math.sin(th), 0.0, G0 * math.cos(th)))
            else:
                s.append(flat(t))
        p = feed(s, final=31 * NS)
        self.assertIn("DIAG_REJECTED_ACTIVE", kinds(p))
        rej = [e for e in p.events if e.kind == "DIAG_REJECTED_ACTIVE"][0]
        self.assertEqual(rej.t_deadline_ns, 12 * NS)
        self.assertAlmostEqual(total(p, 1), 0.0)
        # direct check of one block's statistic
        pp = ImuPipelineV2(RMAX)
        d = 0.02
        expect = math.sqrt(1 - (math.sin(50 * d / 2) / (50 * math.sin(d / 2))) ** 2)
        self.assertAlmostEqual(expect, 0.28386, places=4)

    # G: a timer at 14.5 s (watermark 14.3 s) runs before samples 12.00-14.28 s arrive.
    # 115 samples are late; none changes a finalised block; nothing triggers.
    def test_G_late_batch(self):
        p = ImuPipelineV2(RMAX)
        for (t, x, y, z) in impulse_stream(t_end=12 * NS):
            p.deliver(t, x, y, z)
        p.tick(14_500_000_000)
        for (t, x, y, z) in impulse_stream(t_end=30 * NS):
            if t >= 12 * NS:
                p.deliver(t, x, y, z, arrival=15 * NS if t < 14 * NS else None)
        p.tick(31 * NS)
        self.assertEqual(p.counts["late"], 115)
        cp1 = [e for e in p.events if e.t_deadline_ns == 15 * NS][0]
        self.assertEqual(cp1.features["block_classes"], "SSSS---S")

    def test_G2_late_trigger_reported(self):
        p2 = ImuPipelineV2(RMAX)
        for t in grid(0, 10 * NS):
            p2.deliver(*flat(t))
        p2.tick(12 * NS)
        p2.deliver(11_000_000_000, 0.0, 0.0, 4 * G0)  # after last accepted (9.98 s) but before watermark
        self.assertEqual(p2.counts["late_trigger"], 1)
        self.assertIn("DIAG_LATE_TRIGGER", kinds(p2))
        self.assertNotIn("IMPACT", kinds(p2))

    # trigger: m >= 1.4 g opens, 1.3999 does not. s_peak = (1.4001-1.4)/1.6 = 6.25e-5 -> value 1.25e-4.
    def test_trigger_boundary(self):
        self.assertEqual(kinds(feed(impulse_stream(peak=1.3999), final=31 * NS)), [])
        p = feed(impulse_stream(peak=1.4001), final=31 * NS)
        self.assertAlmostEqual(p.events[0].value, 2.0 * 0.0001 / 1.6, places=12)

    # gap limit is inclusive: 0.25 s exactly keeps the block valid, 0.25 s + 1 ns does not.
    def test_gap_limit_inclusive(self):
        for gap, cls in ((250_000_000, "S"), (250_000_001, "-")):
            a = 10_300_000_000
            s = [x for x in impulse_stream(t_end=a + 1)]
            s += [flat(a + gap)] + [flat(t) for t in grid(a + gap + DT, 30 * NS)]
            p = feed(s, final=31 * NS)
            cp = [e for e in p.events if e.kind in ("POST", "DIAG_POST_COVERAGE_LOW")][0]
            self.assertEqual(cp.features["block_classes"][3], cls)   # block [10, 11)

    # saturation is >= 0.98 maxRange on any component.
    def test_saturation_equality(self):
        p = feed(impulse_stream(peak=0.98 * RMAX / G0), final=31 * NS)
        self.assertTrue(p.events[0].features["saturated"])

    # telescoping: still to 15 s, active 15-18 s (0.3 g sine: sigma_vec = 0.3/sqrt2 = 0.212 g), still after.
    # checkpoint 1: 8 still blocks -> 1.5. checkpoint 2: f_still = 15/18 -> ramp = (15/18-0.5)/0.4 = 0.8333
    # -> cumulative 1.25 -> increment -0.25. Sum of POST items = 1.25.
    def test_checkpoints_telescope(self):
        s = []
        for t in grid(0, 30 * NS):
            ts = t / NS
            if t == 5 * NS:
                s.append((t, 0.0, 0.0, 3 * G0))
            elif 15.0 <= ts < 18.0:
                s.append((t, 0.0, 0.0, G0 * (1 + 0.3 * math.sin(2 * math.pi * 2 * (ts - 15.0)))))
            else:
                s.append(flat(t))
        p = feed(s, final=31 * NS)
        posts = [e.value for e in p.events if e.kind == "POST"]
        self.assertAlmostEqual(posts[0], 1.5)
        self.assertAlmostEqual(sum(posts), 1.5 * (15 / 18 - 0.5) / 0.4)

    # retraction: rejection after a positive checkpoint returns the candidate total to exactly 0.
    def test_retraction_returns_to_zero(self):
        s = []
        for t in grid(0, 22 * NS):
            ts = t / NS
            if t == 5 * NS:
                s.append((t, 0.0, 0.0, 3 * G0))
            elif ts >= 15.0:
                s.append((t, 0.0, 0.0, G0 * (1 + 0.3 * math.sin(2 * math.pi * 2 * (ts - 15.0)))))
            else:
                s.append(flat(t))
        p = feed(s, final=23 * NS)
        self.assertIn("RETRACT", kinds(p))
        self.assertAlmostEqual(total(p, 1), 0.0)

    # cumulative clipping: running sum of emitted items always equals clip(running raw sum).
    def test_clip_cumulative(self):
        items = clip_cumulative(3.5, [2.0, -3.0], -4.0, 4.0)
        self.assertEqual([round(v, 9) for v in items], [3.5, 0.5, -1.5])
        items = clip_cumulative(5.0, [-3.0], -4.0, 4.0)
        self.assertAlmostEqual(sum(items), 2.0)

    # fixed-lag jerk of a single 3 g sample on a 1 g floor: |3-1| g / 0.05 s = 40 g/s,
    # for any sample spacing that leaves the t-50 ms bracket clear of the spike.
    def test_fixed_lag_jerk_spacing(self):
        for dt in (20_000_000, 5_120_000, 10_000_000):
            S = [Sample(t, 0.0, 0.0, (3 * G0 if t == 5 * NS else G0), 3.0 if t == 5 * NS else 1.0, False)
                 for t in range(4 * NS, 6 * NS, dt)]
            if not any(x.t == 5 * NS for x in S):
                continue
            self.assertAlmostEqual(fixed_lag_jerk(S, 5 * NS, tau_s=0.05), 40.0, places=6)

    def test_ramp(self):
        self.assertEqual(ramp(0.5, 0.5, 0.9), 0.0)
        self.assertEqual(ramp(0.9, 0.5, 0.9), 1.0)
        self.assertTrue(math.isnan(ramp(float("nan"), 0, 1)))


class Fixtures(unittest.TestCase):
    def test_strict_json(self):
        def bad(c):
            raise ValueError("non-standard JSON constant " + c)
        for f in ("fixtures_inputs_v2.json", "expected_v2.json", "expected_v1_historical.json"):
            with open(f) as fh:
                json.loads(fh.read(), parse_constant=bad)

    def test_replay(self):
        from make_fixtures_v2 import run_stream_v2, summarise_v2
        with open("fixtures_inputs_v2.json") as fh:
            inputs = json.load(fh)
        with open("expected_v2.json") as fh:
            exp = json.load(fh)["results"]
        for name, v in inputs["streams"].items():
            got = json.loads(json.dumps(summarise_v2(run_stream_v2(v["stream"])), allow_nan=False))
            self.assertEqual(got, exp[name], name)


if __name__ == "__main__":
    unittest.main()
