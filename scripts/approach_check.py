#!/usr/bin/env python3
"""Whether a target's course and speed tell a town that it is coming, checked against where the target was reported later.

Reads the minute snapshots of `relay replay-targets` (or `measure-targets`). For each town in TOWNS and each minute, a target flying
towards the town (within ANGLE degrees, passing within CROSS_KM, at most RADIUS_KM away) is flagged with an arrival time from its
distance along the course and its speed. A flag is right when the same target is later reported within REACH_KM of the town.
Prints, per rule: flags right / all, arrivals flagged at least 10 minutes ahead / all arrivals, and the arrival time error.
"""
import glob, json, math, sys

TOWNS = {
    "Khmelnytskyi": (49.4229, 26.9871), "Kyiv": (50.4501, 30.5234), "Kharkiv": (49.9935, 36.2304), "Odesa": (46.4825, 30.7233),
    "Dnipro": (48.4647, 35.0462), "Zaporizhzhia": (47.8388, 35.1396), "Lviv": (49.8397, 24.0297), "Vinnytsia": (49.2331, 28.4682),
    "Poltava": (49.5883, 34.5514), "Sumy": (50.9077, 34.7981), "Chernihiv": (51.4982, 31.2893), "Mykolaiv": (46.975, 31.9946),
    "Kropyvnytskyi": (48.5079, 32.2623), "Cherkasy": (49.4444, 32.0598), "Zhytomyr": (50.2547, 28.6587), "Rivne": (50.6199, 26.2516),
    "Kryvyi Rih": (47.9105, 33.3918), "Bila Tserkva": (49.7968, 30.1311), "Kremenchuk": (49.0659, 33.4204), "Uman": (48.7484, 30.2219),
    "Starokostiantyniv": (49.7564, 27.2032), "Shepetivka": (50.1822, 27.0636), "Kamianets-Podilskyi": (48.6845, 26.5856),
}
KMH = {"DRONE": 170, "JET_DRONE": 450, "MISSILE": 750, "RECON": 170}
REACH_KM = 20


def km(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((la2 - la1) / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin((lo2 - lo1) / 2) ** 2
    return 2 * 6371 * math.asin(math.sqrt(h))


def bearing(a, b):
    la1, lo1, la2, lo2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    y = math.sin(lo2 - lo1) * math.cos(la2)
    x = math.cos(la1) * math.sin(la2) - math.sin(la1) * math.cos(la2) * math.cos(lo2 - lo1)
    return (math.degrees(math.atan2(y, x)) + 360) % 360


def pct(values, q):
    v = sorted(values)
    return v[min(len(v) - 1, int(q * len(v)))] if v else None


def load(d):
    snaps = []
    for f in sorted(glob.glob(d + "/snap-*.json")):
        s = json.load(open(f))
        snaps.append((s["t"], (s.get("fused") or {}).get("targets", [])))
    return snaps


def arrivals(snaps):
    """When each target was first reported within REACH_KM of each town: from the places on its route."""
    out = {}
    for _, targets in snaps:
        for t in targets:
            if t.get("region"):
                continue
            for p in t.get("trail", []) + [[t["lat"], t["lon"], t.get("updated")]]:
                for name, town in TOWNS.items():
                    if p[2] and km((p[0], p[1]), town) <= REACH_KM:
                        key = (t["id"], name)
                        out[key] = min(out.get(key, p[2]), p[2])
    return out


def run(snaps, reached, angle_max, cross_max, radius):
    flags, errors, flagged_pairs, ahead = [], [], set(), set()
    for now, targets in snaps:
        for t in targets:
            if t.get("region") or t.get("heading") is None or t["type"] not in KMH or t.get("confidence") == "LOW":
                continue
            pos = tuple(t["est"]) if t.get("est") else (t["lat"], t["lon"])
            speed = t.get("speed") or KMH[t["type"]]
            for name, town in TOWNS.items():
                d = km(pos, town)
                if d <= REACH_KM or d > radius:
                    continue
                off = abs((bearing(pos, town) - t["heading"] + 180) % 360 - 180)
                if off > angle_max or d * math.sin(math.radians(off)) > cross_max:
                    continue
                key = (t["id"], name)
                arrive = reached.get(key)
                if arrive is not None and arrive <= now:
                    continue
                eta = d * math.cos(math.radians(off)) / speed * 60
                flagged_pairs.add(key)
                flags.append(key)
                if arrive is not None:
                    actual = (arrive - now) / 60000
                    errors.append(eta - actual)
                    if actual >= 10:
                        ahead.add(key)
    right = [k for k in flagged_pairs if k in reached]
    future = {k for k, v in reached.items() if any(v > s[0] for s in snaps[:1])}
    print(f"angle {angle_max} cross {cross_max} km radius {radius} km: targets flagged right {len(right)}/{len(flagged_pairs)}"
          f" | arrivals flagged 10+ min ahead {len(ahead)}/{len(future)}"
          f" | arrival time error min: median {fmt(pct([abs(e) for e in errors], .5))} p90 {fmt(pct([abs(e) for e in errors], .9))}"
          f" (late if positive: median {fmt(pct(errors, .5))}) n {len(errors)}")
    return ahead


def fmt(v):
    return "n/a" if v is None else f"{v:.1f}"


if __name__ == "__main__":
    snaps = load(sys.argv[1])
    reached = arrivals(snaps)
    print(f"minutes {len(snaps)}, target arrivals at a town {len(reached)}")
    for angle, cross, radius in [(20, 20, 250), (25, 25, 250), (35, 30, 250), (25, 25, 150)]:
        run(snaps, reached, angle, cross, radius)


def named(snaps, reached):
    """The same check for a target whose post named the town (or a place within REACH_KM of it) as where it heads."""
    flagged, ahead, errors = set(), set(), []
    for now, targets in snaps:
        for t in targets:
            to = t.get("to")
            if t.get("region") or not to or t["type"] not in KMH or t.get("confidence") == "LOW":
                continue
            pos = tuple(t["est"]) if t.get("est") else (t["lat"], t["lon"])
            for name, town in TOWNS.items():
                if km((to["lat"], to["lon"]), town) > REACH_KM or km(pos, town) <= REACH_KM:
                    continue
                key = (t["id"], name)
                arrive = reached.get(key)
                if arrive is not None and arrive <= now:
                    continue
                flagged.add(key)
                if arrive is not None:
                    actual = (arrive - now) / 60000
                    speed = t.get("speed") or KMH[t["type"]]
                    errors.append(km(pos, town) / speed * 60 - actual)
                    if actual >= 10:
                        ahead.add(key)
    right = [k for k in flagged if k in reached]
    print(f"named as where it heads: targets flagged right {len(right)}/{len(flagged)} | arrivals flagged 10+ min ahead {len(ahead)}/{len(reached)}"
          f" | arrival time error min: median {fmt(pct([abs(e) for e in errors], .5))} p90 {fmt(pct([abs(e) for e in errors], .9))} n {len(errors)}")


if __name__ == "__main__":
    named(snaps, reached)
