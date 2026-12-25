# run with python3 -I tools/test_analyse_x1.py
import hashlib
import importlib.util
import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("x1", os.path.join(HERE, "analyse_x1.py"))
x1 = importlib.util.module_from_spec(spec)
spec.loader.exec_module(x1)

GOLDEN = os.path.join(HERE, "..", "app", "src", "test", "resources", "x1", "golden.bin")


def steady(n, period_ns=20_000_000, start=1_000_000_000):
    return [(start + i * period_ns, start + i * period_ns + 4_000_000, 0.0, 9.80665, 0.0)
            for i in range(n)]


class FormatTest(unittest.TestCase):
    def test_round_trip_keeps_records_and_reports_complete(self):
        recs = steady(70)
        parsed = x1.read(x1.encode('{"a":1}', recs, block_records=32))
        self.assertEqual(parsed["integrity"], "complete")
        self.assertEqual(parsed["blocks"], 3)
        self.assertEqual(len(parsed["records"]), 70)
        self.assertEqual(parsed["records"][0][0], recs[0][0])
        self.assertEqual(parsed["end_reason"], "stopped")

    def test_missing_footer_is_truncated_not_complete(self):
        parsed = x1.read(x1.encode('{}', steady(64), 32, footer=False))
        self.assertEqual(parsed["integrity"], "truncated")
        self.assertEqual(len(parsed["records"]), 64)

    def test_cut_inside_a_block_keeps_only_verified_blocks(self):
        data = x1.encode('{}', steady(64), 32)
        parsed = x1.read(data[:len(data) - 57 - 100])
        self.assertEqual(parsed["integrity"], "truncated")
        self.assertEqual(len(parsed["records"]), 32)

    def test_one_flipped_byte_is_corrupt(self):
        data = bytearray(x1.encode('{}', steady(64), 32))
        data[60] ^= 1
        parsed = x1.read(bytes(data))
        self.assertEqual(parsed["integrity"], "corrupt")
        self.assertEqual(parsed["records"], [])

    def test_swapped_blocks_break_the_chain(self):
        data = x1.encode('{}', steady(64), 32)
        head = 14 + 2
        size = 12 + 32 * 28 + 32
        a, b = data[head:head + size], data[head + size:head + 2 * size]
        parsed = x1.read(data[:head] + b + a + data[head + 2 * size:])
        self.assertEqual(parsed["integrity"], "corrupt")

    def test_header_from_another_file_breaks_the_chain(self):
        one = x1.encode('{"s":1}', steady(10), 32)
        two = x1.encode('{"s":2}', steady(10), 32)
        parsed = x1.read(two[:21] + one[21:])
        self.assertEqual(parsed["integrity"], "corrupt")


class AnalysisTest(unittest.TestCase):
    def test_steady_50_hz_has_full_coverage(self):
        r = x1.analyse(x1.read(x1.encode('{}', steady(501), 100)))
        self.assertAlmostEqual(r["span_s"], 10.0)
        self.assertAlmostEqual(r["mean_rate_hz"], 50.0)
        self.assertEqual(r["gaps"]["100"]["coverage"], 1.0)
        self.assertEqual(r["interval_ms"]["max"], 20.0)
        self.assertEqual(r["arrival_minus_event_ms"]["median"], 4.0)
        self.assertFalse(r["time_base_suspect"])

    def test_gap_is_counted_against_coverage(self):
        recs = steady(51) + [(r[0] + 2_000_000_000, r[1] + 2_000_000_000, *r[2:])
                             for r in steady(50, start=2_000_000_000)]
        r = x1.analyse(x1.read(x1.encode('{}', recs, 64)))
        self.assertEqual(r["gaps"]["100"]["count"], 1)
        self.assertAlmostEqual(r["longest_gap_s"], 2.0)
        self.assertAlmostEqual(r["gaps"]["100"]["coverage"], 1 - 2.0 / r["span_s"])

    def test_golden_file_paths(self):
        r = x1.analyse(x1.read(x1.encode(x1.GOLDEN_HEADER, x1.golden_records(), 32)))
        self.assertEqual(r["integrity"], "complete")
        self.assertEqual(r["records"], 100)
        self.assertEqual(r["duplicates"], 1)
        self.assertEqual(r["out_of_order"], 1)
        self.assertEqual(r["gaps"]["100"]["count"], 1)
        self.assertAlmostEqual(r["longest_gap_s"], 0.3)
        self.assertEqual(r["batched_deliveries"], 2)
        self.assertEqual(r["arrival_out_of_order"], 2)
        self.assertEqual(r["saturated_samples"], 1)

    def test_committed_golden_file_matches_the_writer(self):
        with open(GOLDEN, "rb") as fh:
            committed = fh.read()
        fresh = x1.encode(x1.GOLDEN_HEADER, x1.golden_records(), 32)
        self.assertEqual(hashlib.sha256(committed).hexdigest(), hashlib.sha256(fresh).hexdigest())

    def test_percentile_matches_project_convention(self):
        self.assertAlmostEqual(x1.percentile(sorted([8, 9, 11, 12, 14, 15, 16, 18, 22, 30]), 0.95), 26.4)


if __name__ == "__main__":
    unittest.main()
