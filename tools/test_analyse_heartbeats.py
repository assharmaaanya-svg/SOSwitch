# run with python3 -I tools/test_analyse_heartbeats.py
import importlib.util
import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("ah", os.path.join(HERE, "analyse_heartbeats.py"))
ah = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ah)


def rows(elapsed_and_sleep):
    return [{"heartbeat": i + 1, "elapsed_ms": e, "sleep_ms": s}
            for i, (e, s) in enumerate(elapsed_and_sleep)]


# the first heartbeats of 007 and 008 on 22 december, as recorded
EXP007 = rows([(12, 0), (60016, 0), (120035, 0), (670321, 490272), (987177, 747116)])
EXP008 = rows([(11, 0)] + [(60000 * n + 12 * n, 0) for n in range(1, 11)])


class WindowRowTest(unittest.TestCase):
    def test_on_time_arm_keeps_its_slightly_late_boundary_heartbeat(self):
        w, reached = ah.window_row(EXP008, 10)
        self.assertTrue(reached)
        self.assertEqual(w["heartbeat"], 11)
        self.assertEqual(w["elapsed_ms"], 600120)

    def test_stalled_arm_is_cut_on_time_not_on_heartbeat_number(self):
        w, reached = ah.window_row(EXP007, 10)
        self.assertTrue(reached)
        self.assertEqual(w["heartbeat"], 4)
        self.assertAlmostEqual(100.0 * w["sleep_ms"] / w["elapsed_ms"], 73.14, places=2)

    def test_heartbeat_exactly_on_the_cut_is_taken(self):
        w, _ = ah.window_row(rows([(0, 0), (60000, 0), (120000, 5)]), 2)
        self.assertEqual(w["heartbeat"], 3)

    def test_session_ending_before_the_cut_is_flagged(self):
        w, reached = ah.window_row(EXP007, 30)
        self.assertFalse(reached)
        self.assertEqual(w["heartbeat"], 5)

    def test_rows_without_elapsed_time_are_ignored(self):
        data = rows([(0, 0), (None, None), (60010, 0)])
        w, reached = ah.window_row(data, 1)
        self.assertTrue(reached)
        self.assertEqual(w["heartbeat"], 3)

    def test_no_timed_rows_gives_nothing(self):
        self.assertEqual(ah.window_row(rows([(None, None)]), 1), (None, False))


class WindowStatsTest(unittest.TestCase):
    def data(self):
        out = rows([(0, 0), (60010, 0), (120020, 0), (700000, 500000)])
        extra = [(None, None, 1), (10, 30000000, 1), (12, 20000000, None), (520000, 42000000000, 1)]
        for r, (d, g, ex) in zip(out, extra):
            r["hb_delay_ms"], r["sensor_dt_max_ns"], r["ignoring_battery_optimisations"] = d, g, ex
        return out

    def test_worst_values_come_from_rows_up_to_the_window_row(self):
        d = self.data()
        st = ah.window_stats(d, d[2])
        self.assertEqual(st["heartbeats"], 3)
        self.assertEqual(st["max_delay_ms"], 12)
        self.assertAlmostEqual(st["max_sensor_gap_ms"], 30.0)

    def test_an_unknown_exemption_is_not_counted_as_exempt(self):
        d = self.data()
        st = ah.window_stats(d, d[3])
        self.assertEqual((st["exempt_rows"], st["rows_after_first"]), (2, 3))
        self.assertEqual(st["max_delay_ms"], 520000)

    def test_a_single_row_window_has_no_measured_interval(self):
        d = self.data()
        st = ah.window_stats(d, d[0])
        self.assertIsNone(st["max_delay_ms"])
        self.assertIsNone(st["max_sensor_gap_ms"])


if __name__ == "__main__":
    unittest.main()
