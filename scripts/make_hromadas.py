"""Pack OCHA ADM3 GeoJSON after mapshaper -clean -simplify weighted 6% keep-shapes."""
import json
import struct
import sys
from pathlib import Path


assets = Path(__file__).resolve().parents[1] / "apps/alerts/src/main/assets"
features = json.loads(Path(sys.argv[1]).read_text("utf-8"))["features"]
header = (assets / "map.txt").read_text("utf-8").splitlines()[0].split()[1:]
projection = dict(zip(header[::2], map(float, header[1::2])))
with (assets / "hromadas.bin").open("wb") as output:
    output.write(struct.pack(">I", len(features)))
    for feature in features:
        name = feature["properties"]["adm3_name"].encode()
        output.write(struct.pack(">H", len(name)) + name)
        geometry = feature["geometry"]
        coordinates = geometry["coordinates"]
        polygons = coordinates if geometry["type"] == "MultiPolygon" else [coordinates]
        rings = [r for polygon in polygons for r in polygon]
        output.write(struct.pack(">H", len(rings)))
        for ring in rings:
            points = [(round((x - projection["lon0"]) * projection["k"] * projection["scale"]),
                       round((projection["lat1"] - y) * projection["scale"])) for x, y, *_ in ring]
            output.write(struct.pack(">I", len(points)))
            for point in points:
                output.write(struct.pack(">hh", *point))
