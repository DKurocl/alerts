import unittest

import outage_push


class OutagePushTest(unittest.TestCase):
    def test_first_reading_is_only_remembered(self):
        self.assertEqual(([], {"schedule": "a", "grid": "b"}), outage_push.changes({"schedule": "a", "grid": "b"}, {}))

    def test_each_changed_source_is_named(self):
        told = {"schedule": "a", "grid": "b"}
        self.assertEqual(([], told), outage_push.changes({"schedule": "a", "grid": "b"}, told))
        self.assertEqual((["schedule"], {"schedule": "c", "grid": "b"}), outage_push.changes({"schedule": "c", "grid": "b"}, told))
        self.assertEqual((["schedule", "grid"], {"schedule": "c", "grid": "d"}), outage_push.changes({"schedule": "c", "grid": "d"}, told))

    def test_a_source_that_failed_keeps_its_last_fingerprint(self):
        told = {"schedule": "a", "grid": "b"}
        self.assertEqual(([], told), outage_push.changes({"schedule": None, "grid": "b"}, told))


if __name__ == "__main__":
    unittest.main()
