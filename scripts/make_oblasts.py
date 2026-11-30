"""Builds apps/alerts/src/main/assets/oblasts.txt: Ukraine's oblasts as simplified outlines, no map SDK needed.

    python3 scripts/make_oblasts.py <UA_FULL_Ukraine.geojson>

Source: https://github.com/EugeneBorshch/ukraine_geojson (OpenStreetMap boundaries, ODbL). The two cities
with oblast status that the file lacks (Kyiv and Sevastopol) are drawn as small octagons at their
centres. Each output line is "<alerts.in.ua oblast uid>|<name>|x,y x,y ...", with x and y in 0..10000
over the bounding box of the country, longitude scaled by cos(48.5 deg) so shapes keep their proportions.
"""
import json, math, sys

UIDS = {"Автономна Республіка Крим": "29", "Волинська область": "8", "Вінницька область": "4", "Дніпропетровська область": "9",
        "Донецька область": "28", "Житомирська область": "10", "Закарпатська область": "11", "Запорізька область": "12",
        "Івано-Франківська область": "13", "Київська область": "14", "Кіровоградська область": "15", "Луганська область": "16",
        "Львівська область": "27", "Миколаївська область": "17", "Одеська область": "18", "Полтавська область": "19",
        "Рівненська область": "5", "Сумська область": "20", "Тернопільська область": "21", "Харківська область": "22",
        "Херсонська область": "23", "Хмельницька область": "3", "Черкаська область": "24", "Чернівецька область": "26",
        "Чернігівська область": "25"}
CITIES = [("31", "м. Київ", 30.52, 50.45, 0.16), ("30", "м. Севастополь", 33.53, 44.58, 0.14)]
K = math.cos(math.radians(48.5))

def simplify(points, eps):
    if len(points) < 4: return points
    (x1, y1), (x2, y2) = points[0], points[-1]
    dx, dy = x2 - x1, y2 - y1
    norm = math.hypot(dx, dy) or 1e-12
    far, index = 0, 0
    for i in range(1, len(points) - 1):
        d = abs(dy * points[i][0] - dx * points[i][1] + x2 * y1 - y2 * x1) / norm
        if d > far: far, index = d, i
    if far > eps:
        return simplify(points[:index + 1], eps)[:-1] + simplify(points[index:], eps)
    return [points[0], points[-1]]

shapes = []
for f in json.load(open(sys.argv[1]))["features"]:
    name = f["properties"].get("name:uk") or f["properties"].get("name")
    if name not in UIDS: continue
    g = f["geometry"]
    polys = [g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"]
    for poly in polys:
        ring = [(lon, lat) for lon, lat in poly[0]][:-1]  # open ring; a closed one has no baseline to measure from
        m = max(range(len(ring)), key=lambda i: math.hypot(ring[i][0] - ring[0][0], ring[i][1] - ring[0][1]))
        shapes.append((UIDS[name], name, simplify(ring[:m + 1], 0.012)[:-1] + simplify(ring[m:] + [ring[0]], 0.012)[:-1]))
for uid, name, lon, lat, r in CITIES:
    shapes.append((uid, name, [(lon + r * math.cos(a), lat + r * 0.62 * math.sin(a)) for a in [i * math.pi / 4 for i in range(8)]]))
lons = [p[0] for s in shapes for p in s[2]]; lats = [p[1] for s in shapes for p in s[2]]
x0, x1, y0, y1 = min(lons), max(lons), min(lats), max(lats)
w, h = (x1 - x0) * K, y1 - y0
scale = 10000 / max(w, h)
out = []
for uid, name, ring in shapes:
    pts = " ".join(f"{round((lon - x0) * K * scale)},{round((y1 - lat) * scale)}" for lon, lat in ring)
    out.append(f"{uid}|{name}|{pts}")
open("apps/alerts/src/main/assets/oblasts.txt", "w").write(f"# width {round(w * scale)} height {round(h * scale)}\n" + "\n".join(out) + "\n")
print(len(out), "outlines", round(w * scale), "x", round(h * scale))
