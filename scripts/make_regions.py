"""Builds apps/alerts/src/main/assets/regions.txt: every alerts.in.ua location uid with its oblast, raion and, for a hromada, its centre.

    python3 scripts/make_regions.py <alerts-in-ua-uids.csv>

Source: the location uid list linked from https://devs.alerts.in.ua (a Google Sheet, exported as CSV), read on 2026-12-10:
27 oblasts and cities with special status, 126 raions, 1,469 hromadas. Raions take their oblast from apps/alerts/src/main/assets/map.txt
(raion names are unique across the country); a hromada belongs to the raion listed above it in the sheet. Hromada centres come from
apps/alerts/src/main/assets/places.txt (OCHA COD-AB, CC BY-IGO), matched by name inside the same oblast, nearest to the raion.

Each output line is "uid|kind|oblast uid|raion|name|lon|lat": kind O (oblast or city with special status), R (raion) or H (hromada);
raion is empty for an oblast, lon and lat are empty when no centre is known.
"""
import csv, math, sys

MAP = "apps/alerts/src/main/assets/map.txt"
PLACES = "apps/alerts/src/main/assets/places.txt"
OUT = "apps/alerts/src/main/assets/regions.txt"


def short(name):
    """'м. Нововолинськ та Нововолинська територіальна громада' -> 'Нововолинська'."""
    if " та " in name:
        name = name.split(" та ", 1)[1]
    for suffix in (" міська територіальна громада", " селищна територіальна громада", " сільська територіальна громада", " територіальна громада",
                   " міська громада", " селищна громада", " сільська громада", " громада"):
        name = name.replace(suffix, "")
    return name.replace("’", "'").replace("ʼ", "'").strip()


def main(sheet):
    raion_oblast, raion_centre = {}, {}
    width = None
    for line in open(MAP, encoding="utf-8"):
        if line.startswith("#"):
            parts = line[1:].split()
            proj = {parts[i]: float(parts[i + 1]) for i in range(0, len(parts) - 1, 2)}
            continue
        kind, uid, name, points = line.rstrip("\n").split("|", 3)
        if kind != "R":
            continue
        raion_oblast[name] = uid
        xy = [tuple(map(int, p.split(","))) for p in points.split()]
        # Back from map units to degrees: the mean of the ring is close enough to pick the nearer of two hromadas with one name.
        x = sum(p[0] for p in xy) / len(xy); y = sum(p[1] for p in xy) / len(xy)
        lon = proj["lon0"] + x / (proj["k"] * proj["scale"]); lat = proj["lat1"] - y / proj["scale"]
        raion_centre.setdefault(name, (lon, lat))
    places = {}
    for line in open(PLACES, encoding="utf-8"):
        f = line.rstrip("\n").split("|")
        if len(f) >= 4:
            places.setdefault((f[3], f[2].replace("’", "'").replace("ʼ", "'")), []).append((float(f[0]), float(f[1])))

    rows = list(csv.reader(open(sheet, encoding="utf-8")))
    start = next(i for i, r in enumerate(rows) if r[:3] == ["UID", "Назва", "Тип"]) + 1
    out, raion, missing = [], None, []
    for r in rows[start:]:
        if len(r) < 3 or not r[0].strip().isdigit():
            continue
        uid, name, kind = r[0].strip(), r[1].strip(), r[2].strip()
        if kind in ("Область", "Місто з спеціальним статусом"):
            out.append(f"{uid}|O|{uid}||{name}||")
        elif kind == "Район":
            raion = name
            out.append(f"{uid}|R|{raion_oblast[name]}|{name}|{name}||")
        elif kind == "Громада":
            oblast = raion_oblast[raion]
            name_short = short(name)
            near = raion_centre[raion]
            found = places.get((oblast, name_short), [])
            if not found:
                # Spelling differs between the two lists ("Харцизьк" and "Харцизька"): a shared start of six letters in the same oblast.
                found = [c for (o, n), cs in places.items() if o == oblast and n[:6] == name_short[:6] for c in cs]
            centre = min(found, key=lambda p: math.hypot(p[0] - near[0], p[1] - near[1])) if found else None
            # A centre far outside its raion is a different hromada with a similar name: better none than a wrong dot.
            if centre and math.hypot((centre[0] - near[0]) * 0.66, centre[1] - near[1]) * 111 > 70:
                centre = None
            if centre is None:
                missing.append(name)
            out.append(f"{uid}|H|{oblast}|{raion}|{name_short}|" + (f"{centre[0]:.4f}|{centre[1]:.4f}" if centre else "|"))
        else:
            raise SystemExit(f"Unknown kind {kind!r} for {uid}")
    open(OUT, "w", encoding="utf-8").write("\n".join(out) + "\n")
    print(len(out), "locations;", len(missing), "hromadas without a centre:", ", ".join(missing[:20]))


if __name__ == "__main__":
    main(sys.argv[1])
