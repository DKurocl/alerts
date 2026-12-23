"""Summary of tgprobe.py: for each way of reading, seconds from a post's own time to the first read that showed it."""
import json, sys, collections, statistics
first = collections.defaultdict(dict)   # (channel, post) -> way -> first t1
posted = {}
gaps = collections.defaultdict(list)
skew = []
start = {}
headers = collections.Counter()
for line in open(sys.argv[1]):
    r = json.loads(line)
    if "error" in r:
        headers["error " + r["error"][:40]] += 1; continue
    start.setdefault((r["c"], r["way"]), r["t0"])
    for k, v in r["h"].items():
        if k in ("cache-control", "age", "x-cache", "cf-cache-status", "server", "vary", "expires"):
            headers[f"{r['way']} {k}: {v}"] += 1
    if "date" in r["h"]:
        import email.utils
        skew.append(email.utils.parsedate_to_datetime(r["h"]["date"]).timestamp() - (r["t0"] + r["t1"]) / 2)
    for n, at in r["p"]:
        key = (r["c"], n)
        posted[key] = at
        first[key].setdefault(r["way"], r["t1"])
# Only posts made after every way had started reading that channel: older ones were on the page from the start.
rows = collections.defaultdict(list)
both = []
for key, ways in first.items():
    c = key[0]
    if any(posted[key] < start.get((c, w), 1e18) for w in ("plain", "after")):
        continue
    for w, t in ways.items():
        rows[w].append(t - posted[key])
    if "after" in ways and ("next1" in ways or "next2" in ways):
        both.append(min(ways.get("next1", 1e18), ways.get("next2", 1e18)) - ways["after"])
def q(v, x): v = sorted(v); return round(v[min(len(v) - 1, int(len(v) * x))], 1) if v else None
for w in ("plain", "fresh", "after", "next1", "next2"):
    v = rows[w]
    print(f"{w:6} posts {len(v):3}  median {q(v,.5)} s  p10 {q(v,.1)}  p90 {q(v,.9)}")
if both:
    print(f"single-post page minus after, same post: median {q(both,.5)} s, p90 {q(both,.9)}, n {len(both)}")
if skew:
    print(f"server Date minus runner clock: median {round(statistics.median(skew),2)} s (Date has whole seconds)")
for k, n in headers.most_common(20):
    print(f"  {n:5}  {k}")
