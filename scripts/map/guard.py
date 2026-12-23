"""Whether a change made the tracks worse: the saved nights replayed with the base branch and with the change, side by side.

    python3 scripts/map/guard.py BASE_OUT HEAD_OUT [REPORT.md]

Each OUT is a folder of `relay replay-targets` snapshots. The measures are those of docs/map-handoff.md: impossible moves (a drawn
mark that would need more than its type's top speed between two reported places), same-place duplicate pairs, drawn-mark leaps over
25 km, and drone tracks drawn per night against the Air Force's morning count. It prints numbers only, never a post's text, and exits 1
when the change is worse past the limits below.
"""
import collections, datetime, glob, json, os, re, subprocess, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
import measure_targets as m  # noqa: E402

U = lambda *a: datetime.datetime(*a, tzinfo=datetime.UTC).timestamp() * 1000
# Night (16:00 to 05:30 UTC) and the Air Force's count of attack drones for it, where one was published.
NIGHTS = [
    ("to Dec 20", U(2026, 12, 19, 16), U(2026, 12, 20, 5, 30), 311),
    ("to Dec 21", U(2026, 12, 20, 16), U(2026, 12, 21, 5, 30), 126),
    ("to Dec 22", U(2026, 12, 21, 16), U(2026, 12, 22, 5, 30), 154),
    ("to Dec 23", U(2026, 12, 22, 16), U(2026, 12, 23, 5, 30), None),
]
DRONES = {"DRONE", "JET_DRONE", "RECON"}
# A change fails when it adds more than this many impossible moves (and more than 5% of them), more than this many same-place
# duplicate pairs, or moves the drawn drone tracks further from the Air Force's counts by more than this many percentage points.
MORE_JUMPS, MORE_JUMPS_SHARE, MORE_SAME_PLACE, FURTHER_FROM_COUNT = 10, 0.05, 2, 3.0


def measure(out):
    text = subprocess.run([sys.executable, os.path.join(HERE, "..", "measure_targets.py"), out], capture_output=True, text=True,
                          check=True).stdout
    grab = lambda pattern: int(re.search(pattern, text).group(1))
    result = {
        "impossible moves": grab(r"impossible jumps: (\d+)"),
        "mark leaps over 25 km": grab(r"leaps over 25 km: (\d+)"),
        "same-place duplicate pairs": grab(r"within 5 km of each other: \d+ pair-minutes, (\d+) pairs"),
        "steps": grab(r"steps between minutes: (\d+)"),
    }
    seen = collections.defaultdict(dict)
    for f in sorted(glob.glob(os.path.join(out, "snap-*.json"))):
        s = json.load(open(f))
        for t in s["fused"]["targets"]:
            info = seen[t["id"]]
            info.setdefault("first", s["t"])
            info["type"] = t["type"]
            info["drawn"] = info.get("drawn", False) or (t.get("confidence") != "LOW" and not t.get("region")
                                                         and not (t.get("approaching") and not t.get("trail")))
    for name, a, b, _ in NIGHTS:
        result["drone tracks " + name] = sum(1 for v in seen.values() if a <= v["first"] < b and v["type"] in DRONES and v["drawn"])
    return result


def distance(r):
    """Mean distance of the drawn drone tracks from the Air Force's counts, in percent of the count."""
    v = [abs(r["drone tracks " + n] - c) / c * 100 for n, _, _, c in NIGHTS if c]
    return sum(v) / len(v)


base, head = measure(sys.argv[1]), measure(sys.argv[2])
lines = ["| Measure | Base | Change |", "| --- | --- | --- |"]
for key in base:
    if key == "steps":
        continue
    label = key
    for n, _, _, c in NIGHTS:
        if key == "drone tracks " + n:
            label += f" (Air Force: {c})" if c else " (no Air Force count)"
    lines.append(f"| {label} | {base[key]} | {head[key]} |")
lines.append(f"| distance from Air Force counts | {distance(base):.1f}% | {distance(head):.1f}% |")
problems = []
more = head["impossible moves"] - base["impossible moves"]
if more > MORE_JUMPS and more > MORE_JUMPS_SHARE * base["impossible moves"]:
    problems.append(f"{more} more impossible moves")
if head["same-place duplicate pairs"] - base["same-place duplicate pairs"] > MORE_SAME_PLACE:
    problems.append("more same-place duplicates")
if distance(head) - distance(base) > FURTHER_FROM_COUNT:
    problems.append("drone tracks further from the Air Force counts")
lines.append("")
lines.append("Worse: " + "; ".join(problems) if problems else "Not worse on the saved nights.")
report = "\n".join(lines)
print(report)
if len(sys.argv) > 3:
    with open(sys.argv[3], "a") as f:
        f.write("## Saved nights replayed\n\n" + report + "\n")
sys.exit(1 if problems else 0)
