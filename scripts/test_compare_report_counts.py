import unittest

from compare_report_counts import age_buckets, classify, compare, iso_time, summary


class AggregateTests(unittest.TestCase):
    def test_counts_are_reports(self):
        rows = [{"count": 27}, {"count": 0}, {}, {"count": None}]
        self.assertEqual(summary(rows), {"records": 4, "reports_of_groups": 1})

    def test_categories_do_not_overlap(self):
        base = {"type": "DRONE", "confidence": "HIGH", "place": "Sample"}
        self.assertEqual("named_place_before_app_checks", classify(base))
        self.assertEqual("destination_only", classify(dict(base, approaching=True)))
        self.assertEqual("region_only", classify(dict(base, region=True, approaching=True)))
        self.assertEqual("weak", classify(dict(base, confidence="LOW", region=True)))
        self.assertEqual("unidentified", classify(dict(base, guessed=True, confidence="LOW")))
        self.assertEqual("outside_categories", classify(dict(base, type="AIRCRAFT", guessed=True)))

    def test_timestamps_do_not_default_to_fresh(self):
        self.assertIsNone(iso_time("2026-12-18T18:53:00"))
        self.assertIsNone(iso_time(None))
        self.assertEqual(iso_time("2026-12-18T16:53:00Z"), iso_time("2026-12-18T18:53:00+02:00"))
        self.assertEqual({"last_15min": 1, "over_15min": 1, "unknown": 2},
                         age_buckets(1000, [100, 99, None, 1500]))

    def test_never_compare_old_or_mismatched_samples(self):
        self.assertEqual(1, compare((100, {}), (101, {}), 103)["skew_seconds"])
        for a, b in [(65, 66), (84, 101), (99, 120), (181, 180)]:
            with self.assertRaises(ValueError):
                compare((a, {}), (b, {}), 103)


if __name__ == "__main__":
    unittest.main()
