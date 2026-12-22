"""Reads what `relay measure-targets DIR MINUTES` wrote and prints how the relay's targets compare with NEPTUN.

Usage: python3 scripts/measure_targets.py DIR [RENDER_JSON]

For every minute snapshot it compares three pictures: NEPTUN's own tracks with a point, the relay's tracker fed by the channels alone
(an independent picture), and the fused tracker (channels and NEPTUN, what the phone gets). A match is the nearest track of a compatible
kind within MATCH_KM. RENDER_JSON, when given, receives the fullest fused snapshot with its times moved to 2026-11-30T09:00:00Z, the clock
of the app's gallery tests, so the map can draw it.
"""
import json
import math
import os
import statistics
import sys

MATCH_KM = 40  # run 6
DUP_KM = 10
GALLERY_NOW = 1764493200000  # 2026-11-30T09:00:00Z

DRONES = {"DRONE", "JET_DRONE", "RECON"}
NEPTUN_KIND = {"uav": "DRONE", "jet": "JET_DRONE", "jet_uav": "JET_DRONE", "uav_jet": "JET_DRONE", "recon": "RECON",
               "missile": "MISSILE", "ballistic": "BALLISTIC", "kab": "BOMB", "mig31k": "AIRCRAFT", "aircraft": "AIRCRAFT"}


def group(kind):
    return "DRONES" if kind in DRONES else kind


def km(a, b):
    x = math.radians(b[1] - a[1]) * math.cos(math.radians((a[0] + b[0]) / 2))
    y = math.radians(b[0] - a[0])
    return 6371 * math.hypot(x, y)


def angle(a, b):
    d = abs(a - b) % 360
    return 360 - d if d > 180 else d


def number(value):
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def neptun_points(raw):
    out = []
    for t in (raw or {}).get("threats", []):
        if t.get("status") != "active" or t.get("areaOnly") or t.get("advisory") or t.get("destination"):
            continue
        lat, lon = number(t.get("lat")), number(t.get("lon"))
        if lat is None or lon is None or (lat == 0 and lon == 0):
            continue
        velocity = t.get("velocity") if isinstance(t.get("velocity"), dict) else {}
        heading = number(velocity.get("bearingDeg"))
        if heading is None:
            heading = number(t.get("heading"))
        out.append({"id": t.get("id"), "kind": NEPTUN_KIND.get(t.get("type"), "UNCLASSIFIED"), "pos": (lat, lon), "heading": heading,
                    "count": number(t.get("count")), "confidence": t.get("confidenceLevel"), "bearing": number(velocity.get("bearingDeg")),
                    "field": number(t.get("heading")), "speed": number(velocity.get("speedKmh")), "confirmed": t.get("confirmedAt")})
    return out


def neptun_area_count(raw):
    return sum(1 for t in (raw or {}).get("threats", []) if t.get("status") == "active" and (t.get("areaOnly") or t.get("advisory")))


def relay_points(feed):
    out = []
    for t in (feed or {}).get("targets", []):
        if t.get("region") or t.get("lat") is None:
            continue
        pos = tuple(t["est"]) if t.get("est") else (t["lat"], t["lon"])
        out.append({"id": t["id"], "kind": t["type"], "pos": pos, "last": (t["lat"], t["lon"]), "heading": t.get("heading"),
                    "sources": t.get("sources", []), "confidence": t.get("confidence"), "updated": t.get("updated"),
                    "trail": [(p[0], p[1]) for p in t.get("trail", [])],
                    "fixAt": next((p[2] for p in reversed(t.get("trail", [])) if len(p) > 2 and abs(p[0] - t["lat"]) < 1e-4 and abs(p[1] - t["lon"]) < 1e-4), t.get("updated")), "official": t.get("official", False), "approaching": t.get("approaching"), "count": t.get("count")})
    return out


def drawn_mark(item):
    """Whether the app draws it: a target known only by where it heads, or weakly reported, stays in the list."""
    return item["confidence"] != "LOW" and not (item["approaching"] and not item["trail"])


def bearing(a, b):
    dx = (b[1] - a[1]) * math.cos(math.radians((a[0] + b[0]) / 2))
    dy = b[0] - a[0]
    return (math.degrees(math.atan2(dx, dy)) + 360) % 360


def courses(snaps):
    """Whether each course agrees with the way the track actually moved."""
    tracks = {}
    for s in snaps:
        for item in neptun_points(s.get("neptun")):
            tracks.setdefault(item["id"], []).append(item)
    print("NEPTUN tracks: course fields against their own movement between snapshots (moved at least 5 km)")
    diffs_bearing, diffs_field = [], []
    for key, items in tracks.items():
        first, last = items[0], items[-1]
        moved = km(first["pos"], last["pos"])
        if moved < 5:
            continue
        way = bearing(first["pos"], last["pos"])
        b = [i["bearing"] for i in items if i["bearing"] is not None]
        f = [i["field"] for i in items if i["field"] is not None]
        if b:
            diffs_bearing.append(angle(way, statistics.median(b)))
        if f:
            diffs_field.append(angle(way, statistics.median(f)))
        print("  ", key, first["kind"], f"moved {moved:.0f} km toward {way:.0f}", "velocity.bearingDeg", b[-1] if b else None,
              "heading", f[-1] if f else None, "speed", items[-1]["speed"], "snapshots", len(items))
    print("   velocity.bearingDeg vs movement: median", fmt(pct(diffs_bearing, .5)), "n", len(diffs_bearing),
          "| heading vs movement: median", fmt(pct(diffs_field, .5)), "n", len(diffs_field))
    own = {}
    for s in snaps:
        for item in relay_points(s.get("channels")):
            own[item["id"]] = item
    diffs = []
    print("channel tracks: reported course against the last leg of their route (at least 8 km)")
    for item in own.values():
        trail = item["trail"]
        # The last leg of the route: targets turn, so the whole route says little about the way they fly now.
        before = next((p for p in reversed(trail[:-1]) if km(p, trail[-1]) >= 8), None) if trail else None
        if before is None or item["heading"] is None:
            continue
        way = bearing(before, trail[-1])
        diffs.append(angle(way, item["heading"]))
        print("  ", item["id"], item["kind"], f"route toward {way:.0f}", "course", item["heading"], "sources", ",".join(item["sources"]))
    print("   channel course vs route: median", fmt(pct(diffs, .5)), "n", len(diffs))


LIMIT_KMH = {"DRONE": 250, "RECON": 250, "JET_DRONE": 700, "MISSILE": 1100}


def stability(snaps):
    """Whether a track stays one target: impossible jumps between minutes, and NEPTUN tracks changing the fused track that carries them."""
    paths = {}
    for s in snaps:
        for item in relay_points(s.get("fused")):
            # Only marks the app draws: a target known only by where it heads, or weakly reported, stays in the list.
            if (item["approaching"] and not item["trail"]) or item["confidence"] == "LOW":
                continue
            paths.setdefault(item["id"], []).append((s["t"], item))
    # A move is impossible when the target could not fly it in the time between the two places it was reported at (a channel that
    # reports a place again after 14 quiet minutes is no jump); the drawn mark also should not leap across the map from one minute to the next.
    jumps, leaps, steps = [], [], 0
    for key, seq in paths.items():
        for (t1, a), (t2, b) in zip(seq, seq[1:]):
            minutes = (t2 - t1) / 60000
            if minutes <= 0:
                continue
            steps += 1
            d = km(a["last"], b["last"])
            if d > 1:
                gap = max(minutes, ((b["fixAt"] or t2) - (a["fixAt"] or t1)) / 60000)
                speed = d / gap * 60
                if speed > LIMIT_KMH.get(b["kind"], 300):
                    jumps.append((key, b["kind"], round(speed), a["last"], b["last"]))
            if km(a["pos"], b["pos"]) > 25:
                leaps.append((key, b["kind"], round(km(a["pos"], b["pos"])), a["pos"], b["pos"]))
    print(f"fused track steps between minutes: {steps}, impossible jumps: {len(jumps)}, drawn mark leaps over 25 km: {len(leaps)}")
    for key, kind, speed, a, b in jumps[:10]:
        print("   jump", key, kind, f"{speed} km/h", tuple(round(v, 2) for v in a), "->", tuple(round(v, 2) for v in b))
    for key, kind, d, a, b in leaps[:10]:
        print("   leap", key, kind, f"{d} km", tuple(round(v, 2) for v in a), "->", tuple(round(v, 2) for v in b))
    carriers, switches, lost = {}, 0, 0
    for s in snaps:
        fused = [i for i in relay_points(s.get("fused")) if "NEPTUN" in i["sources"]]
        for n in neptun_points(s.get("neptun")):
            near = min(fused, key=lambda f: km(f["last"], n["pos"]), default=None)
            carrier = near["id"] if near and km(near["last"], n["pos"]) <= 10 else None
            before = carriers.get(n["id"])
            if before is not None and carrier is not None and before != carrier:
                switches += 1
            if before is not None and carrier is None:
                lost += 1
            if carrier is not None:
                carriers[n["id"]] = carrier
    print(f"NEPTUN tracks followed: {len(carriers)}, carried by another fused track later: {switches}, minutes not carried: {lost}")
    lives = [len(seq) for seq in paths.values()]
    print("fused track lifetimes in minutes: median", fmt(pct(lives, .5)), "max", max(lives) if lives else None, "tracks", len(lives))


def nearest(item, others):
    best = None
    for o in others:
        if group(o["kind"]) != group(item["kind"]) and "UNCLASSIFIED" not in (o["kind"], item["kind"]):
            continue
        d = km(item["pos"], o["pos"])
        if d <= MATCH_KM and (best is None or d < best[0]):
            best = (d, o)
    return best


def pct(values, q):
    if not values:
        return None
    values = sorted(values)
    return values[min(len(values) - 1, int(round(q * (len(values) - 1))))]


def fmt(value, digits=1):
    return "n/a" if value is None else (f"{value:.{digits}f}" if isinstance(value, float) else str(value))


def main():
    directory = sys.argv[1]
    names = sorted(n for n in os.listdir(directory) if n.startswith("snap-"))
    snaps = [json.load(open(os.path.join(directory, n))) for n in names]
    if not snaps:
        print("No snapshots")
        return
    rows = []
    cover, precision, distances, headings, dups, ages, fused_sizes, same_place = [], [], [], [], [], [], [], []
    mix = {"NEPTUN only": 0, "channels only": 0, "both": 0}
    channel_only_unmatched = []
    pairs = {}
    for s in snaps:
        t = s["t"]
        n = neptun_points(s.get("neptun"))
        c = relay_points(s.get("channels"))
        f = relay_points(s.get("fused"))
        fused_sizes.append(len(f))
        matched_n = 0
        for item in n:
            m = nearest(item, c)
            if m:
                matched_n += 1
                distances.append(m[0])
                if item["heading"] is not None and m[1]["heading"] is not None:
                    headings.append(angle(item["heading"], m[1]["heading"]))
                    pairs.setdefault((item["id"], m[1]["id"]), (item["heading"], m[1]["heading"], round(m[0]), ",".join(m[1]["sources"])))
        matched_c = 0
        for item in c:
            if nearest(item, n):
                matched_c += 1
            else:
                channel_only_unmatched.append(item)
        if n:
            cover.append(matched_n / len(n))
        if c:
            precision.append(matched_c / len(c))
        for i, a in enumerate(f):
            src = set(a["sources"])
            mix["both" if "NEPTUN" in src and len(src) > 1 else "NEPTUN only" if src == {"NEPTUN"} else "channels only"] += 1
            ages.append((t - a["updated"]) / 1000)
            for b in f[i + 1:]:
                if not drawn_mark(a) or not drawn_mark(b):
                    continue
                if group(a["kind"]) == group(b["kind"]) and km(a["pos"], b["pos"]) <= DUP_KM and (
                        a["heading"] is None or b["heading"] is None or angle(a["heading"], b["heading"]) <= 40):
                    dups.append((a["id"], b["id"]))
                    if km(a["last"], b["last"]) <= 5:
                        same_place.append((a["id"], b["id"]))
        rows.append((t, len(n), neptun_area_count(s.get("neptun")), len(c), len(f), matched_n, matched_c))
    print("minute snapshots:", len(snaps))
    print("time(UTC) neptun_points neptun_areas channel_tracks fused_tracks neptun_matched_by_channels channels_matched_by_neptun")
    for t, n, a, c, f, mn, mc in rows:
        import datetime
        print(datetime.datetime.fromtimestamp(t / 1000, datetime.timezone.utc).strftime("%H:%M"), n, a, c, f, mn, mc)
    print(f"channels alone cover NEPTUN points within {MATCH_KM} km: median {fmt(pct(cover, .5) and pct(cover, .5) * 100)} %")
    print(f"channel tracks with a NEPTUN point within {MATCH_KM} km: median {fmt(pct(precision, .5) and pct(precision, .5) * 100)} %")
    print("distance of matches km: median", fmt(pct(distances, .5)), "p90", fmt(pct(distances, .9)), "n", len(distances))
    print("course difference deg (channels vs NEPTUN velocity): median", fmt(pct(headings, .5)), "p90", fmt(pct(headings, .9)),
          "within 45:", fmt(sum(1 for h in headings if h <= 45) / len(headings) * 100 if headings else None), "%", "n", len(headings))
    for (nid, cid), (nh, ch, d, src) in pairs.items():
        print("   pair", nid, "NEPTUN course", nh, "| channel", cid, "course", ch, f"| {d} km apart | {src}")
    courses(snaps)
    stability(snaps)
    n_counts = [r[1] for r in rows]
    drawn = []
    for snap in snaps:
        drawn.append(sum(1 for i in relay_points(snap.get("fused")) if i["confidence"] != "LOW" and not (i["approaching"] and not i["trail"])))
    print("marks the app may draw per minute (not low confidence; official alert check happens on the phone): median", fmt(pct(drawn, .5)), "max", max(drawn))
    print("targets on the map per minute: fused median", fmt(pct([r[4] for r in rows], .5)), "| NEPTUN points median", fmt(pct(n_counts, .5)),
          "| channels alone median", fmt(pct([r[3] for r in rows], .5)))
    print("fused track sources (track-minutes):", mix)
    print("fused tracks per minute: median", fmt(pct(fused_sizes, .5)), "max", max(fused_sizes))
    print("age of fused tracks at snapshot s: median", fmt(pct(ages, .5)), "p90", fmt(pct(ages, .9)))
    print(f"possible duplicates in fused (same kind within {DUP_KM} km, courses within 40 deg): {len(dups)} pair-minutes, "
          f"{len(set(dups))} distinct pairs; of them last reported within 5 km of each other: {len(same_place)} pair-minutes, {len(set(same_place))} pairs")
    unmatched = {}
    for item in channel_only_unmatched:
        unmatched.setdefault(item["id"], item)
    print("channel tracks never near a NEPTUN point (distinct):", len(unmatched))
    for item in list(unmatched.values())[:15]:
        print("  ", item["kind"], item["confidence"], "sources", ",".join(item["sources"]), "at", tuple(round(v, 2) for v in item["pos"]))
    delays_path = os.path.join(directory, "delays.txt")
    if os.path.exists(delays_path):
        by_kind = {}
        for line in open(delays_path):
            parts = line.split()
            if len(parts) == 3:
                by_kind.setdefault(parts[1], []).append(int(parts[2]))
        for kind, values in sorted(by_kind.items()):
            print(f"post to relay delay s, {kind}: median {pct(values, .5)} p90 {pct(values, .9)} n {len(values)}")
    if len(sys.argv) > 2:
        fullest = max(snaps, key=lambda s: len(relay_points(s.get("fused"))))
        feed = fullest["fused"]
        shift = GALLERY_NOW - feed["generated"]
        feed["generated"] += shift
        for t in feed["targets"]:
            for key in ("updated", "first"):
                if key in t:
                    t[key] += shift
            for p in t.get("trail", []):
                p[2] += shift
        json.dump(feed, open(sys.argv[2], "w"))
        print("render snapshot:", len(feed["targets"]), "targets")


if __name__ == "__main__":
    main()
