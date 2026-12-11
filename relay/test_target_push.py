import unittest

import target_push


def target(id, lat, lon, updated, confidence="HIGH", to=None):
    t = {"id": id, "type": "JET_DRONE", "lat": lat, "lon": lon, "updated": updated, "confidence": confidence, "sources": ["a", "b"], "place": "x"}
    if to:
        t["to"] = to
    return t


class TargetPushTest(unittest.TestCase):
    now = 1_800_000_000_000

    def test_near_home_is_told_once(self):
        feed = {"targets": [target("f1", 49.80, 27.10, self.now - 30_000)]}
        messages, told = target_push.due(feed, {}, self.now)
        self.assertEqual(1, len(messages))
        self.assertEqual("target_near", messages[0]["kind"])
        again, _ = target_push.due(feed, told, self.now + 60_000)
        self.assertEqual([], again)

    def test_far_low_old_and_regional_are_not_told(self):
        feed = {"targets": [target("far", 50.45, 30.52, self.now), target("low", 49.5, 27.0, self.now, "LOW"),
                            target("old", 49.5, 27.0, self.now - 600_000), dict(target("reg", 49.5, 27.0, self.now), region=True)]}
        self.assertEqual([], target_push.due(feed, {}, self.now)[0])

    def test_heading_home_counts_and_coming_closer_is_told_again(self):
        feed = {"targets": [target("f2", 50.30, 27.60, self.now, to={"name": "Хмельницький", "lat": 49.42, "lon": 26.99})]}
        messages, told = target_push.due(feed, {}, self.now)
        self.assertEqual("0", messages[0]["km"])
        far = {"targets": [target("f3", 49.95, 27.0, self.now)]}
        m1, told = target_push.due(far, {}, self.now)
        near = {"targets": [target("f3", 49.55, 27.0, self.now + 400_000)]}
        m2, _ = target_push.due(near, told, self.now + 400_000)
        self.assertEqual(1, len(m1))
        self.assertEqual(1, len(m2))


if __name__ == "__main__":
    unittest.main()
