"""Pack OCHA ADM3 GeoJSON after mapshaper -clean -simplify weighted 6% keep-shapes."""
import json
import sys
from pathlib import Path

from hromada_arcs import pack, unpack


assets = Path(__file__).resolve().parents[1] / "apps/alerts/src/main/assets"
features = json.loads(Path(sys.argv[1]).read_text("utf-8"))["features"]
header = (assets / "map.txt").read_text("utf-8").splitlines()[0].split()[1:]
projection = dict(zip(header[::2], map(float, header[1::2])))
packed = []
for feature in features:
    geometry = feature["geometry"]
    coordinates = geometry["coordinates"]
    polygons = coordinates if geometry["type"] == "MultiPolygon" else [coordinates]
    rings = [[(round((x - projection["lon0"]) * projection["k"] * projection["scale"]),
               round((projection["lat1"] - y) * projection["scale"])) for x, y, *_ in ring] for polygon in polygons for ring in polygon]
    # GeoJSON repeats the first point at the end; the arcs close every ring by themselves.
    packed.append((feature["properties"]["adm3_name"], [ring[:-1] if ring[0] == ring[-1] else ring for ring in rings]))
data = pack(packed)
assert [(n, len(r)) for n, r in unpack(data)] == [(n, len(r)) for n, r in packed]
(assets / "hromadas.bin").write_bytes(data)
