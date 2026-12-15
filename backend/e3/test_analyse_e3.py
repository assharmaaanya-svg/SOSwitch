"""Tests for analyse_e3.py on SYNTHETIC trial records. Run:
    python3 -I backend/e3/test_analyse_e3.py
These fixtures are invented to check the arithmetic; they are not measurements."""
import math
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import analyse_e3 as a  # noqa: E402


def trial(i, dispatched, server=None, recv=0, upload=0, idle=True, accepted=1, terr=None):
    t = {"trialId": f"run-{i:03d}", "index": i, "dispatchedAtMs": dispatched,
         "fcm": {"accepted": accepted, "transportError": terr, "returnedAtMs": dispatched + 80},
         "receipt": None, "duplicateReceipts": 0}
    if server is not None:
        t["receipt"] = {"serverReceivedAtMs": server, "receivedElapsedMs": recv, "uploadElapsedMs": upload,
                        "postedElapsedMs": recv + 20, "notificationPosted": True, "deviceIdle": idle,
                        "powerSave": None, "receivedWallMs": None}
    return t


class Percentile(unittest.TestCase):
    def test_matches_the_kotlin_rule(self):
        # the worked example in CLAUDE.md gives a p95 of 26.4 for these ten values
        self.assertAlmostEqual(a.percentile([8, 9, 11, 12, 14, 15, 16, 18, 22, 30], 0.95), 26.4)
        self.assertEqual(a.percentile([5], 0.9), 5)
        self.assertEqual(a.percentile([1, 2, 3], 0.5), 2)

    def test_infinity_only_when_touched(self):
        self.assertEqual(a.percentile([1, 2, 3, a.INF], 0.5), 2.5)
        self.assertEqual(a.percentile([1, 2, 3, a.INF], 0.9), a.INF)
        self.assertEqual(a.percentile([1, 2, a.INF], 0.5), 2)


class Latency(unittest.TestCase):
    def test_hold_time_is_removed_on_one_clock_each(self):
        # dispatched at 1000 and receipt at 9000 gives 8000 ms, and the phone held it for 5000 ms
        r = a.classify(trial(1, 1000, server=9000, recv=50_000, upload=55_000))
        self.assertEqual((r["U"], r["H"], r["L"]), (8000, 5000, 3000))

    def test_lost_trials_enter_percentiles_as_infinity(self):
        ts = [trial(i, 0, server=1000 * i, recv=0, upload=0) for i in range(1, 9)]
        ts += [trial(9, 0), trial(10, 0)]  # two lost
        res = a.analyse({"trials": ts})
        self.assertEqual(res["counts"]["lost"], 2)
        self.assertEqual(res["median_all"], 5500)
        self.assertEqual(res["p90_all"], a.INF)
        self.assertEqual(res["median_received"], 4500)
        self.assertFalse(res["meets"]["p90"])
        self.assertFalse(res["meets"]["lost"])

    def test_fcm_refusal_and_transport_error_are_not_called_lost(self):
        res = a.analyse({"trials": [trial(1, 0, accepted=0), trial(2, 0, terr="boom"), trial(3, 0)]})
        self.assertEqual(res["counts"], {"received": 0, "lost": 1, "fcm_refused": 1, "transport_error": 1})
        self.assertEqual(res["notReceived"], 3, "but all three count against 'zero lost'")

    def test_all_received_and_fast_meets_targets_and_bounds_the_loss_rate(self):
        ts = [trial(i, 0, server=2000, recv=0, upload=500) for i in range(1, 51)]
        res = a.analyse({"trials": ts})
        self.assertTrue(all(res["meets"].values()))
        self.assertAlmostEqual(res["loss_zero_upper"], 1 - 0.05 ** (1 / 50))
        self.assertAlmostEqual(res["loss_zero_upper"], 0.0581, places=3)

    def test_negative_L_is_flagged(self):
        res = a.analyse({"trials": [trial(1, 1000, server=2000, recv=0, upload=5000)]})
        self.assertEqual(res["negativeL"], 1)
        self.assertIn("impossible", a.report({"trials": []}, res))


class Secondary(unittest.TestCase):
    def test_cristian_uses_the_smallest_round_trip(self):
        theta, unc = a.offset_from([{"t0": 0, "server": 600, "t3": 400}, {"t0": 1000, "server": 1550, "t3": 1100}])
        self.assertEqual((theta, unc), (500, 50))


class Wilson(unittest.TestCase):
    def test_known_value(self):
        lo, hi = a.wilson(0, 50)
        self.assertEqual(lo, 0.0)
        self.assertAlmostEqual(hi, 0.0713, places=3)


class Report(unittest.TestCase):
    def test_dry_run_is_announced_first(self):
        doc = {"dryRun": True, "trials": [trial(1, 0)]}
        self.assertTrue(a.report(doc, a.analyse(doc)).startswith("*** DRY RUN"))

    def test_under_50_sends_cannot_complete_e3(self):
        doc = {"trials": [trial(1, 0, server=100, recv=0, upload=0)]}
        self.assertIn("cannot complete E3", a.report(doc, a.analyse(doc)))


if __name__ == "__main__":
    unittest.main(verbosity=1)
