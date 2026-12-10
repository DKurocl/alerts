"""Adds the oblast to every line of apps/alerts/src/main/assets/places.txt, from the oblast outlines in assets/map.txt.

    python3 scripts/place_oblasts.py

Each line becomes "lon|lat|name|uid" (a town keeps its "|T", see scripts/add_towns_uk.py), where uid is the alerts.in.ua oblast uid of the outline the point falls in (the nearest outline
for a point just off the simplified coast). Two hromadas can share a name in different oblasts (Березанська in Kyiv and in Mykolaiv
oblast), and a post names its oblast, so the parser can pick the right one.
"""
import math

head, *rows = open("apps/alerts/src/main/assets/map.txt").read().splitlines()
h = head.split()
lon0, lat1, scale, k = (float(h[h.index(n) + 1]) for n in ("lon0", "lat1", "scale", "k"))
rings = []
for r in rows:
    if not r.startswith("O|"):
        continue
    _, uid, _name, pts = r.split("|", 3)
    rings.append((uid, [tuple(map(float, p.split(","))) for p in pts.split()]))

def inside(x, y, ring):
    c = False
    for (x1, y1), (x2, y2) in zip(ring, ring[1:] + ring[:1]):
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            c = not c
    return c

def near(x, y, ring):
    return min(math.hypot(px - x, py - y) for px, py in ring)

out = []
for line in open("apps/alerts/src/main/assets/places.txt").read().splitlines():
    if not line.strip():
        continue
    f = line.split("|")
    lon, lat, name = f[:3]
    flag = f[4] if len(f) > 4 else ""
    x, y = (float(lon) - lon0) * k * scale, (lat1 - float(lat)) * scale
    # The last outline that holds the point, as the app does: Kyiv the city is drawn over Kyiv oblast.
    hits = [uid for uid, ring in rings if inside(x, y, ring)]
    uid = hits[-1] if hits else min(rings, key=lambda r: near(x, y, r[1]))[0]
    out.append(f"{lon}|{lat}|{name}|{uid}" + (f"|{flag}" if flag else ""))
open("apps/alerts/src/main/assets/places.txt", "w").write("\n".join(out) + "\n")
print(len(out), "places")
