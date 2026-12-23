"""Exercise the actual cursor and HTTP boundary without credentials or any delivery."""
import datetime
import pathlib
import sqlite3
import tempfile
import unittest
from unittest.mock import Mock, patch

import civil_push


class CivilRefresh(unittest.TestCase):
    def test_nearby_start_end_restart_age_and_retry(self):
        db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.execute("CREATE TABLE observations(id INTEGER PRIMARY KEY, source TEXT, detected TEXT, district TEXT, via TEXT)")
        now = 1800000000

        def record(source="combined", age=1):
            stamp = datetime.datetime.fromtimestamp(now - age, datetime.timezone.utc).isoformat()
            db.execute("INSERT INTO observations(source, detected, district, via) VALUES(?, ?, 'CLEAR', 'public')", (source, stamp))

        with tempfile.TemporaryDirectory() as folder, patch.object(civil_push.time, "time", return_value=now):
            cursor = pathlib.Path(folder) / "cursor"
            session = Mock()

            def check():
                civil_push.send_latest(db, session, cursor)

            record()
            check()  # seed
            record("public")
            check()
            session.post.assert_not_called()
            record()
            check()
            check()
            session.post.assert_called_once()
            message = session.post.call_args.kwargs["json"]["message"]
            self.assertEqual("civil_refresh", message["data"]["kind"])
            self.assertEqual("high", message["android"]["priority"])
            self.assertEqual("civil_refresh", message["android"]["collapse_key"])
            self.assertNotIn("state", message["data"])
            self.assertEqual("3", cursor.read_text())
            record()
            session.post.return_value.raise_for_status.side_effect = OSError
            with self.assertRaises(OSError):
                check()
            self.assertEqual("3", cursor.read_text())
            session.post.return_value.raise_for_status.side_effect = None
            check()
            self.assertEqual("4", cursor.read_text())
            record(age=121)
            check()
            self.assertEqual(4, session.post.call_count, "two minutes late still goes out after an FCM outage")
            self.assertEqual("5", cursor.read_text())
            record(age=601)
            check()
            self.assertEqual(4, session.post.call_count)
            self.assertEqual("6", cursor.read_text())


class TargetHints(unittest.TestCase):
    def test_target_near_goes_at_normal_priority(self):
        # The phone does nothing with target_near yet; high priority pushes that end without a notification get the app's
        # high priority lowered by FCM, civil_refresh included.
        with tempfile.TemporaryDirectory() as folder:
            feed = pathlib.Path(folder) / "targets.json"
            feed.write_text("{}")
            session = Mock()
            with patch.object(civil_push, "TARGETS", feed), \
                    patch.object(civil_push.target_push, "due", return_value=([{"kind": "target_near", "id": "t1"}], {"t1": [10, 1]})):
                civil_push.send_targets(session, pathlib.Path(folder) / "told.json")
            message = session.post.call_args.kwargs["json"]["message"]
            self.assertEqual("target_near", message["data"]["kind"])
            self.assertEqual("normal", message["android"]["priority"])


class IndependentRetries(unittest.TestCase):
    def setUp(self):
        self.loop = civil_push.PushLoop(Mock(), Mock())
        for name in ("send_latest", "send_outages", "send_targets", "write_health", "send_problems"):
            mocked = patch.object(civil_push, name)
            setattr(self, name, mocked.start())
            self.addCleanup(mocked.stop)
        self.send_outages.return_value = 1000
        self.loop.problems = Mock()
        self.loop.problems.look.return_value = {}

    @patch.object(civil_push.time, "monotonic")
    def test_optional_failure_does_not_block_civil_or_outage_checks(self, clock):
        self.send_targets.side_effect = [KeyError("untrusted input"), None]
        for t in [100, 102, 104]:
            clock.return_value = t
            self.loop.tick()
        self.assertEqual(2, self.send_targets.call_count)
        self.assertEqual(3, self.send_latest.call_count)
        self.assertEqual(3, self.send_outages.call_count)
        self.assertEqual(3, self.write_health.call_count)
        self.assertEqual({}, self.loop.retries)

    def test_failed_outage_check_is_not_advertised(self):
        self.send_outages.side_effect = OSError()
        self.loop.tick()
        self.assertIsNone(self.write_health.call_args.args[2])
        self.send_latest.assert_called_once()

    @patch.object(civil_push.time, "monotonic")
    def test_heartbeat_waits_for_civil_recovery(self, clock):
        self.send_latest.side_effect = [OSError(), None]
        for t in [100, 102]:
            clock.return_value = t
            self.loop.tick()
            self.write_health.assert_not_called()
        clock.return_value = 104
        self.loop.tick()
        self.write_health.assert_called_once()
        self.assertEqual(1000, self.write_health.call_args.args[2])
        self.assertEqual(3, self.send_outages.call_count)

    def test_problems_are_pushed_only_once_the_health_file_says_them(self):
        self.write_health.side_effect = OSError()
        self.loop.tick()
        self.send_problems.assert_not_called()
        self.setUp()
        self.loop.tick()
        self.send_problems.assert_called_once()

    def test_a_failed_look_is_not_written_as_all_well(self):
        self.loop.problems.look.side_effect = ValueError()
        self.loop.tick()
        self.assertIsNone(self.write_health.call_args.args[3])
        self.send_problems.assert_not_called()

    def test_unchanged_records_skip_disk_writes(self):
        record = Mock()
        civil_push.save_changed(record, {"same": "value"}, {"same": "value"})
        record.with_suffix.assert_not_called()
