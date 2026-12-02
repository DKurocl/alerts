"""Builds apps/alerts/src/main/assets/towns.txt: the cities and towns that name Ukraine's oblasts, raions and hromadas, for labels on the map.

    python3 scripts/make_towns.py <ukr_admincapitals.geojson>

Source: OCHA COD-AB Ukraine (https://data.humdata.org/dataset/cod-ab-ukr), licence CC BY-IGO. Each output line is "tier|lon|lat|name":
tier 1 is a national or oblast capital, tier 2 a raion capital, tier 3 the town or village a hromada is named after. The name is OCHA's
own English spelling (KMU 2010 transliteration), so nothing is guessed.
"""
import json, sys

seen = set()
out = []
for f in json.load(open(sys.argv[1]))["features"]:
    p = f["properties"]
    level = p.get("adm_p_lvl")
    name = (p.get("name") or "").strip()
    lon, lat = p.get("x_coord"), p.get("y_coord")
    if level not in (0, 1, 2, 3) or not name or lon is None or lat is None:
        continue
    tier = 1 if level in (0, 1) else level
    key = (name, round(lon, 2), round(lat, 2))
    if key in seen:
        continue
    seen.add(key)
    out.append((tier, f"{tier}|{lon:.4f}|{lat:.4f}|{name}"))
out.sort(key=lambda t: t[0])
open("apps/alerts/src/main/assets/towns.txt", "w").write("\n".join(line for _, line in out) + "\n")
print(len(out), "towns,", {t: sum(1 for x in out if x[0] == t) for t in (1, 2, 3)})
