"""Builds apps/alerts/src/main/assets/places.txt: the centres of Ukraine's raions and hromadas, so a place named in a post can be put on the map.

    python3 scripts/make_places.py <ukr_adminpoints.geojson>

Source: OCHA COD-AB Ukraine (https://data.humdata.org/dataset/cod-ab-ukr), CC BY-IGO. Each output line is "lon|lat|name"; scripts/place_oblasts.py then adds the oblast uid as a fourth field.
About 1,900 places: enough for every city and town, and the larger villages that give a hromada its name.
"""
import json, sys

seen = set()
out = []
for f in json.load(open(sys.argv[1]))["features"]:
    p = f["properties"]
    # Raion and hromada centres, plus the two cities that are oblasts of their own (they have no raion or hromada centre of their own).
    if p.get("admin_level") not in (2, 3) and not (p.get("admin_level") == 1 and p.get("name1") in ("Київ", "Севастополь")):
        continue
    name = (p.get("name1") or "").strip()
    lon, lat = p.get("x_coord"), p.get("y_coord")
    if not name or lon is None or lat is None:
        continue
    for suffix in (" район", " територіальна громада", " міська територіальна громада", " селищна територіальна громада", " сільська територіальна громада"):
        name = name.replace(suffix, "")
    key = (name, round(lon, 1), round(lat, 1))
    if key in seen:
        continue
    seen.add(key)
    out.append(f"{lon:.4f}|{lat:.4f}|{name}")
open("apps/alerts/src/main/assets/places.txt", "w").write("\n".join(out) + "\n")
print(len(out), "places")
