#!/usr/bin/env python3
"""How often the relay's word on a target's route (`route` in targets.json, HomeRoute.kt) came true on recorded nights.

    route_check.py OUTDIR [OUTDIR ...] [--oblast 3]

Reads the minute snapshots of `relay replay-targets`. For another oblast, replay with ROUTE_OBLAST=<uid> and pass the same --oblast.
Per word, counted once per target from the first minute it stood: came in (a later reported place inside the oblast), stayed out (never
in, and later reported at least 20 km further from the border than when the word was given), lost (no later report settles it).
"""
import argparse, collections, glob, json, math, pathlib

MAP = pathlib.Path(__file__).resolve().parents[2] / "apps/alerts/src/main/assets/map.txt"
FURTHER_KM = 20


class Outline:
    def __init__(self, uid):
        lines = MAP.read_text("utf-8").splitlines()
        head = lines[0].split()[1:]
        head = dict(zip(head[::2], map(float, head[1::2])))
        ring = max((l.split("|")[3] for l in lines[1:] if l.startswith(f"O|{uid}|")), key=len)
        points = [tuple(map(float, p.split(","))) for p in ring.split()]
        points = [(head["lat1"] - y / head["scale"], x / (head["k"] * head["scale"]) + head["lon0"]) for x, y in points]
        self.lat0 = sum(p[0] for p in points) / len(points)
        self.lon0 = sum(p[1] for p in points) / len(points)
        self.ring = [self.flat(*p) for p in points]

    def flat(self, lat, lon):
        return (lon - self.lon0) * 111.32 * math.cos(math.radians(self.lat0)), (lat - self.lat0) * 110.57

    def distance(self, lat, lon):
        """Kilometres to the border, 0 inside."""
        x, y = self.flat(lat, lon)
        inside, least = False, float("inf")
        for (x1, y1), (x2, y2) in zip(self.ring[-1:] + self.ring[:-1], self.ring):
            if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
                inside = not inside
            dx, dy = x2 - x1, y2 - y1
            length = dx * dx + dy * dy
            t = max(0, min(1, ((x - x1) * dx + (y - y1) * dy) / length)) if length else 0
            least = min(least, math.hypot(x - x1 - t * dx, y - y1 - t * dy))
        return 0 if inside else least


def tracks(directory, outline):
    """Per target: its reported places as {when: km to the border}, and the first minute of each word with the km then."""
    places, words, minutes = collections.defaultdict(dict), collections.defaultdict(dict), collections.Counter()
    for name in sorted(glob.glob(directory + "/snap-*.json")):
        snap = json.load(open(name))
        for t in snap["fused"]["targets"]:
            if t.get("region"):
                continue
            key = (directory, t["id"])
            for lat, lon, at in t["trail"]:
                if at not in places[key]:
                    places[key][at] = outline.distance(lat, lon)
            word = t.get("route")
            if word:
                minutes[word] += 1
                at = t.get("est") or (t["trail"][-1][:2] if t["trail"] else None)
                words[key].setdefault(word, (snap["t"], outline.distance(*at) if at else 0))
    return places, words, minutes


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("dirs", nargs="+")
    parser.add_argument("--oblast", default="3")
    args = parser.parse_args()
    outline, ends, lead, minutes = Outline(args.oblast), collections.Counter(), collections.defaultdict(list), collections.Counter()
    for directory in args.dirs:
        places, words, spent = tracks(directory, outline)
        minutes += spent
        for key, given in words.items():
            for word, (when, km) in given.items():
                later = sorted((at, d) for at, d in places[key].items() if at > when)
                came = next((at for at, d in later if d == 0), None)
                if came:
                    ends[word, "in"] += 1
                    lead[word].append((came - when) / 60_000)
                else:
                    ends[word, "out" if any(d >= km + FURTHER_KM for _, d in later) else "lost"] += 1
    total = sum(minutes.values()) or 1
    print("oblast", args.oblast)
    for word in ("INTO", "AWAY", "UNCLEAR"):
        came, out, lost = (ends[word, e] for e in ("in", "out", "lost"))
        share = f"{100 * came / (came + out):.0f}%" if came + out else "-"
        waits = sorted(lead[word])
        print(f"{word:8} came in {came}, stayed out {out}, lost {lost}; in among settled {share}; "
              f"median minutes ahead {waits[len(waits) // 2]:.0f}; " if waits else f"{word:8} came in {came}, stayed out {out}, lost {lost}; ",
              f"{100 * minutes[word] / total:.0f}% of the time shown", sep="")


if __name__ == "__main__":
    main()
