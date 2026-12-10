"""Adds Ukraine's towns by their own Ukrainian names to apps/alerts/src/main/assets/places.txt, so "на Шепетівку", "Ромнів" or
"Велику Олександрівку" in a post find the town itself, not only (or not at all) through the hromada named after it.

    python3 -I scripts/add_towns_uk.py <ukr_admin_boundaries.xlsx>
    python3 scripts/place_oblasts.py

Source: OCHA COD-AB Ukraine (https://data.humdata.org/dataset/cod-ab-ukr), sheet ukr_admincapitals, CC BY-IGO: the capital of every
oblast, raion and hromada (1,768 places) with its Ukrainian name (name_1) and coordinates. Each line is "lon|lat|name||T"; the oblast uid is
filled in by scripts/place_oblasts.py. Earlier town lines are replaced, other lines are kept as they are. Kyiv's neighbourhoods that the Air
Force names ("Оболонь", "Позняки") are added at the centre of Kyiv: they mean the city, and the map marks it no finer.
"""
import sys
import openpyxl

PLACES = "apps/alerts/src/main/assets/places.txt"
KYIV = ("30.5467", "50.4492")
KYIV_PARTS = ["Оболонь", "Позняки", "Осокорки", "Бортничі", "Троєщина", "Дарниця", "Виноградар", "Теремки", "Жуляни", "Святошин", "Голосіїв", "Нивки", "Русанівка", "Березняки", "Харківський масив"]

kept = [l for l in open(PLACES).read().splitlines() if l.strip() and not l.endswith("|T")]
seen = {(l.split("|")[2], l.split("|")[0][:5], l.split("|")[1][:5]) for l in kept}
sheet = openpyxl.load_workbook(sys.argv[1], read_only=True)["ukr_admincapitals"]
rows = sheet.iter_rows(values_only=True)
head = next(rows)
col = {n: head.index(n) for n in ("name_1", "x_coord", "y_coord")}
towns = []
for r in rows:
    name = (r[col["name_1"]] or "").strip().replace("’", "'").replace("ʼ", "'")
    lon, lat = r[col["x_coord"]], r[col["y_coord"]]
    if not name or lon is None or lat is None:
        continue
    line = f"{lon:.4f}|{lat:.4f}|{name}||T"
    key = (name, line.split("|")[0][:5], line.split("|")[1][:5])
    if key in seen:
        continue
    seen.add(key)
    towns.append(line)
towns += [f"{KYIV[0]}|{KYIV[1]}|{n}||T" for n in KYIV_PARTS if " " not in n]
open(PLACES, "w").write("\n".join(kept + towns) + "\n")
print(len(kept), "kept,", len(towns), "towns")
