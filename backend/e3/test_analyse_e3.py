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
        self.assertEqual(res["counts"], {"received": 0, "lost": 1, "fcm_refused": 1, "transport_error": 1,
                                         "missing_record": 0})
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

    def test_an_impossible_hold_falls_back_to_U_instead_of_flattering_the_median(self):
        # before this fix a negative L entered the percentiles and pulled them down
        r = a.classify(trial(1, 1000, server=2000, recv=0, upload=5000), 0, 0)
        self.assertEqual(r["Lraw"], -4000)
        self.assertEqual(r["L"], 1000)
        self.assertEqual(r["Lb"], 1000)


class Bound(unittest.TestCase):
    def test_zero_drift_gives_L_exactly(self):
        self.assertEqual(a.bound(8000, 5000, 0, 0), 3000)

    def test_drift_widens_the_bound_by_the_worst_case_rate_error(self):
        rs = rp = 100e-6
        got = a.bound(8000, 5000, rs, rp)
        self.assertAlmostEqual(got, (3000 + 2e-4 * 5000 / (1 - rp)) / (1 - rs), places=9)
        self.assertGreater(got, 3000)
        self.assertLess(got - 3000, 2)

    def test_a_long_hold_makes_drift_matter(self):
        # twenty minutes held at 100 ppm per clock adds about a quarter of a second
        extra = a.bound(1_210_000, 1_200_000, 100e-6, 100e-6) - 10_000
        self.assertAlmostEqual(extra, 241.0, delta=1.0)

    def test_without_a_hold_the_bound_is_U(self):
        self.assertAlmostEqual(a.bound(90_000, None, 100e-6, 100e-6), 90_000 / (1 - 100e-6))


class Reboots(unittest.TestCase):
    def rebooted(self, i):
        t = trial(i, 0, server=90_000, recv=5_000_000, upload=0)
        t["receipt"]["uploadElapsedMs"] = None
        t["receipt"]["holdUnknown"] = "reboot"
        return t

    def test_a_reboot_keeps_the_trial_received_and_bounds_it_by_U(self):
        r = a.classify(self.rebooted(1), 0, 0)
        self.assertEqual(r["status"], "received")
        self.assertEqual(r["L"], 90_000)
        self.assertEqual(r["flag"], "hold_unknown:reboot")

    def test_a_reboot_is_reported_and_still_counts_against_the_targets(self):
        ts = [trial(i, 0, server=2000, recv=0, upload=500) for i in range(1, 50)] + [self.rebooted(50)]
        res = a.analyse({"trials": ts})
        self.assertEqual(res["counts"]["received"], 50)
        self.assertTrue(res["meets"]["lost"])
        self.assertIn("hold_unknown:reboot", a.report({"trials": ts}, res))

    def test_backwards_server_times_count_as_never_meeting_a_target(self):
        t = trial(1, 5000, server=4000, recv=0, upload=0)
        r = a.classify(t)
        self.assertEqual(r["Lb"], a.INF)
        self.assertEqual(r["flag"], "server_times_invalid")


class Denominator(unittest.TestCase):
    def test_a_missing_trial_record_counts_as_not_received(self):
        ts = [trial(i, 0, server=1000, recv=0, upload=0) for i in (1, 2, 4)]
        res = a.analyse({"trials": ts})
        self.assertEqual(res["n"], 4)
        self.assertEqual(res["missing"], [3])
        self.assertEqual(res["notReceived"], 1)
        self.assertFalse(res["meets"]["lost"])

    def test_interpolation_never_turns_a_loss_into_a_finite_value(self):
        for n_lost in range(1, 6):
            ts = [trial(i, 0, server=1000, recv=0, upload=0) for i in range(1, 11 - n_lost)]
            ts += [trial(i, 0) for i in range(11 - n_lost, 11)]
            res = a.analyse({"trials": ts})
            # with k of 10 lost the p90 position h = 8.1 touches index 9, which is a loss
            self.assertEqual(res["p90_bound"], a.INF)
            self.assertEqual(res["n"], 10, "lost sends stay in the denominator")

    def test_targets_use_the_drift_safe_bound(self):
        # every L is exactly 5000 ms, so the raw median meets the target but the bound does not
        ts = [trial(i, 0, server=5000, recv=0, upload=0) for i in range(1, 51)]
        res = a.analyse({"trials": ts})
        self.assertEqual(res["median_all"], 5000)
        self.assertGreater(res["median_bound"], 5000)
        self.assertFalse(res["meets"]["median"])
        self.assertTrue(a.analyse({"trials": ts}, drift_ppm=0)["meets"]["median"])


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
