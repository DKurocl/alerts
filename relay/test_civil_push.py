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
            self.assertEqual(3, session.post.call_count)
            self.assertEqual("5", cursor.read_text())
