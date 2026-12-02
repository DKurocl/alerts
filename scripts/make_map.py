"""Builds apps/alerts/src/main/assets/map.txt: Ukraine's oblasts and raions as simplified outlines, no map SDK needed.

    python3 scripts/make_map.py <ukr_admin1.geojson> <ukr_admin2.geojson>

Source: OCHA COD-AB Ukraine (https://data.humdata.org/dataset/cod-ab-ukr), licence CC BY-IGO. Each output line is
"O|<oblast uid>|<name>|x,y x,y ..." or "R|<oblast uid>|<name>|x,y ...", one line per outer ring, with x and y in
0..10000 over the country's bounding box, longitude scaled by cos(48.5 deg) so shapes keep their proportions.
The oblast uids are alerts.in.ua's. Raions keep the name the alert feed uses ("Вінницький район"); Kyiv and
Sevastopol are oblasts with no raions, and the Chornobyl exclusion zone is left to the oblast outline around it.
"""
import json, math, sys

UIDS = {"Автономна Республіка Крим": "29", "Волинська": "8", "Вінницька": "4", "Дніпропетровська": "9", "Донецька": "28",
        "Житомирська": "10", "Закарпатська": "11", "Запорізька": "12", "Івано-Франківська": "13", "Київська": "14",
        "Кіровоградська": "15", "Луганська": "16", "Львівська": "27", "Миколаївська": "17", "Одеська": "18",
        "Полтавська": "19", "Рівненська": "5", "Сумська": "20", "Тернопільська": "21", "Харківська": "22",
        "Херсонська": "23", "Хмельницька": "3", "Черкаська": "24", "Чернівецька": "26", "Чернігівська": "25",
        "Київ": "31", "Севастополь": "30"}
K = math.cos(math.radians(48.5))


def simplify(ring, eps):
    """Douglas-Peucker over a closed ring, split at the two points farthest apart so it has a baseline."""
    pts = ring[:-1] if ring[0] == ring[-1] else ring
    if len(pts) < 5:
        return pts
    far = max(range(len(pts)), key=lambda i: math.hypot(pts[i][0] - pts[0][0], pts[i][1] - pts[0][1]))
    return _rdp(pts[:far + 1], eps)[:-1] + _rdp(pts[far:] + [pts[0]], eps)[:-1]


def _rdp(points, eps):
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        a, b = stack.pop()
        (x1, y1), (x2, y2) = points[a], points[b]
        dx, dy = x2 - x1, y2 - y1
        norm = math.hypot(dx, dy) or 1e-12
        far, index = 0.0, a
        for i in range(a + 1, b):
            d = abs(dy * points[i][0] - dx * points[i][1] + x2 * y1 - y2 * x1) / norm
            if d > far:
                far, index = d, i
        if far > eps:
            keep[index] = True
            stack += [(a, index), (index, b)]
    return [p for p, k in zip(points, keep) if k]


def area(ring):
    return abs(sum(ring[i][0] * ring[(i + 1) % len(ring)][1] - ring[(i + 1) % len(ring)][0] * ring[i][1] for i in range(len(ring)))) / 2


def rings(geometry):
    polys = [geometry["coordinates"]] if geometry["type"] == "Polygon" else geometry["coordinates"]
    return [[(lon, lat) for lon, lat in poly[0]] for poly in polys]


def oblast_key(properties):
    name = properties["adm1_name1"]
    return UIDS.get(name) or UIDS.get(name.replace(" область", "").strip())


shapes = []  # (kind, uid, name, ring)
for f in json.load(open(sys.argv[1]))["features"]:
    uid = oblast_key(f["properties"])
    if uid is None:
        raise SystemExit("Unknown oblast " + f["properties"]["adm1_name1"])
    for ring in rings(f["geometry"]):
        if area(ring) > 0.0004:  # drops specks, keeps real islands (about 1.5 sq km at this latitude)
            shapes.append(("O", uid, f["properties"]["adm1_name1"], simplify(ring, 0.010)))
for f in json.load(open(sys.argv[2]))["features"]:
    p = f["properties"]
    uid = oblast_key(p)
    if uid is None or uid in ("29", "30", "31") or not p.get("adm2_name1") or p["adm2_name1"] in ("Чорнобильська зона відчуження",):
        continue
    name = p["adm2_name1"].strip() + " район"
    for ring in rings(f["geometry"]):
        if area(ring) > 0.0004:
            shapes.append(("R", uid, name, simplify(ring, 0.006)))

lons = [p[0] for s in shapes if s[0] == "O" for p in s[3]]
lats = [p[1] for s in shapes if s[0] == "O" for p in s[3]]
x0, x1, y0, y1 = min(lons), max(lons), min(lats), max(lats)
w, h = (x1 - x0) * K, y1 - y0
scale = 10000 / max(w, h)
out = []
points = 0
for kind, uid, name, ring in shapes:
    pts, last = [], None
    for lon, lat in ring:
        q = (round((lon - x0) * K * scale), round((y1 - lat) * scale))
        if q != last:
            pts.append(q)
            last = q
    if len(pts) > 2 and pts[0] == pts[-1]:
        pts.pop()
    if len(pts) < 3:
        continue
    points += len(pts)
    out.append(f"{kind}|{uid}|{name}|" + " ".join(f"{x},{y}" for x, y in pts))
header = f"# width {round(w * scale)} height {round(h * scale)} lon0 {x0:.5f} lat1 {y1:.5f} scale {scale:.4f} k {K:.6f}\n"
open("apps/alerts/src/main/assets/map.txt", "w").write(header + "\n".join(out) + "\n")
print(len(out), "outlines,", points, "points,", round(w * scale), "x", round(h * scale))
