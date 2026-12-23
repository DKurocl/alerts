"""Breaks the relay's parts one at a time on a simulated clock and checks what the phone is told: the push and health.json."""
import datetime
import json
import pathlib
import sqlite3
import tempfile
import unittest
from unittest.mock import Mock, patch

import civil_push

START = 1_800_000_000_000
FIXTURES = pathlib.Path(__file__).resolve().parents[1] / "testdata/relay"


class RelayProblems(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = pathlib.Path(folder.name)
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.execute("CREATE TABLE validators(source TEXT PRIMARY KEY, modified TEXT, confirmed TEXT)")
        for name in ("TARGETS", "HEALTH", "OUTAGES"):
            change = patch.object(civil_push, name, self.folder / (name.lower() + ".json"))
            change.start()
            self.addCleanup(change.stop)
        self.session, self.now = Mock(), START
        self.problems = civil_push.RelayProblems(self.folder / "problems.json")
        # What the relay's parts do: change one to break it.
        self.sources_answer, self.targets_run = True, True
        self.answering, self.refused, self.posts_stop_at = 92, 0, None

    def round(self):
        iso = lambda ms: datetime.datetime.fromtimestamp(ms / 1000, datetime.timezone.utc).isoformat().replace("+00:00", "Z")
        if self.sources_answer:
            for source in ("public", "alerts.in.ua"):
                self.db.execute("INSERT OR REPLACE INTO validators VALUES(?, NULL, ?)", (source, iso(self.now - 5000)))
        if self.targets_run:
            newest = self.now - 60_000 if self.posts_stop_at is None else self.posts_stop_at
            civil_push.TARGETS.write_text(json.dumps({"version": 3, "generated": self.now - 3000, "channels": 92, "answering": self.answering,
                                                      "telegram": {"refused": self.refused, "newest": newest}, "targets": []}))
        civil_push._targets_cache["stamp"] = None
        problems = self.problems.look(self.db, self.now)
        civil_push.write_health(self.db, self.now, None, problems)
        civil_push.send_problems(self.session, self.folder / "problems-told.json", problems)

    def run_for(self, minutes):
        for _ in range(minutes * 6):
            self.now += 10_000
            self.round()

    def pushes(self):
        return [call.kwargs["json"]["message"] for call in self.session.post.call_args_list]

    def told(self):
        return [push["data"]["problems"] for push in self.pushes()]

    def health(self):
        return json.loads(civil_push.HEALTH.read_text())

    def matches(self, name):
        """The same file is what RelayWatchTest.kt feeds the phone, so both sides agree on the format."""
        self.assertEqual(json.loads((FIXTURES / name).read_text()), self.health())

    def test_a_healthy_day_is_silent(self):
        self.run_for(120)
        self.assertEqual([], self.told())
        self.assertEqual({}, self.health()["problems"])
        self.matches("health-ok.json")

    def test_telegram_refusing_is_told_after_ten_minutes_once_and_so_is_its_end(self):
        self.run_for(1)
        self.answering, self.refused = 12, 80
        self.run_for(10)
        self.assertEqual([], self.told())
        self.run_for(1)
        self.assertEqual(["telegram"], self.told())
        self.matches("health-telegram.json")
        push = self.pushes()[0]
        self.assertEqual(("relay_refresh", "high"), (push["data"]["kind"], push["android"]["priority"]))
        self.run_for(180)
        self.assertEqual(1, len(self.told()), "one outage, one push")
        self.answering, self.refused = 91, 0
        self.run_for(6)
        self.assertEqual(["telegram", ""], self.told())
        self.assertEqual("normal", self.pushes()[1]["android"]["priority"])
        self.assertEqual({}, self.health()["problems"])

    def test_a_deploy_or_a_short_limit_is_not_told(self):
        for _ in range(5):
            self.answering = 3
            self.run_for(9)
            self.answering = 92
            self.run_for(2)
        self.assertEqual([], self.told())

    def test_swinging_around_the_limit_is_told_at_most_once_an_hour(self):
        for _ in range(8):  # Two hours of 10 bad and 5 good minutes.
            self.answering = 20
            self.run_for(10)
            self.answering = 92
            self.run_for(5)
        self.assertLessEqual(self.told().count("telegram"), 2)

    def test_channels_that_answer_without_any_new_post_for_an_hour_are_told(self):
        self.posts_stop_at = START
        self.run_for(69)
        self.assertEqual([], self.told())
        self.run_for(2)
        self.assertEqual(["telegram"], self.told())
        self.assertEqual(92, self.health()["problems"]["telegram"]["answering"])

    def test_a_stopped_targets_service_is_told_as_the_map(self):
        self.run_for(1)
        self.targets_run = False
        self.run_for(13)
        self.assertEqual(["map"], self.told())
        self.matches("health-map.json")
        self.targets_run = True
        self.run_for(6)
        self.assertEqual(["map", ""], self.told())

    def test_silent_alert_sources_are_told(self):
        self.run_for(1)
        self.sources_answer = False
        self.run_for(13)
        self.assertEqual(["alerts"], self.told())
        self.matches("health-alerts.json")

    def test_a_restart_of_the_push_service_does_not_tell_again(self):
        self.answering = 0
        self.run_for(11)
        self.problems = civil_push.RelayProblems(self.folder / "problems.json")
        self.run_for(30)
        self.assertEqual(["telegram"], self.told())

    def test_a_push_fcm_did_not_take_goes_out_later(self):
        self.answering = 0
        self.session.post.return_value.raise_for_status.side_effect = OSError
        with self.assertRaises(OSError):
            self.run_for(11)
        self.session.post.return_value.raise_for_status.side_effect = None
        self.run_for(1)
        self.assertEqual(["telegram", "telegram"], self.told())
        self.assertTrue((self.folder / "problems-told.json").exists())

    def test_a_relay_build_without_the_telegram_numbers_is_not_judged_by_them(self):
        seen, numbers = civil_push.readings({"public": START}, {"generated": START, "channels": 92, "answering": 92}, START)
        self.assertEqual({"alerts": False, "map": False, "telegram": False}, seen)
        self.assertNotIn("refused", numbers)


if __name__ == "__main__":
    unittest.main()
