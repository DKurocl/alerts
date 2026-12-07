"""Read the exported film metadata independently of the renderer."""
import json
import math
from pathlib import Path
import sys


def inspect(root):
    def states(name):
        film = json.loads((root / name / "frames.json").read_text(encoding="utf8"))
        frames = [row["values"] for row in film["frames"]]
        return [film["before"], *frames, film["after"]]

    tabs = states("tab-bar")
    for tab in ("tab:Home", "tab:Apps"):
        assert all(0 <= r[tab]["opacity"] <= 1 and r[tab]["widthDp"] > 0 for r in tabs)
        assert any(0 < r[tab]["opacity"] < 1 for r in tabs)
    assert tabs[0]["tab:Apps"]["selected"] == 0 and tabs[-1]["tab:Apps"]["selected"] == 1
    for name in ("page-forward", "page-back"):
        rows = states(name)
        both = [r for r in rows if "page:root" in r and "page:Child" in r]
        assert any(0 < r["page:Child"]["opacity"] < 1 for r in both)
        assert all(r["page:root"]["opacity"] == 1 for r in both)
        assert all(abs(abs(r["page:Child"]["offsetXdp"] - r["page:root"]["offsetXdp"]) - 96) <= 1 for r in both)
        assert any(abs(v["offsetXdp"]) > 1 for row in rows for k,v in row.items() if k.startswith("page:"))
    for name in ("predictive-back-cancel", "predictive-back-commit"):
        layers = [row["foreground"] for row in states(name)]
        assert all(math.isfinite(float(v)) for layer in layers for v in layer.values())
        assert min(v["scale"] for v in layers) <= .851
        assert all(v["cornerDp"] == v["windowRadiusDp"] for v in layers)
    for name in ("pixel-b1", "pixel-b2"):
        assert all(v["foreground"]["windowRadiusDp"] == 49.25 for v in states(name))
    for name in ("fab-expand", "fab-collapse"):
        values = [row["fab"] for row in states(name)]
        assert abs(values[0]["widthDp"] - values[-1]["widthDp"]) > 1
        assert min(values[0]["labelOpacity"], values[-1]["labelOpacity"]) == 0
        assert max(values[0]["labelOpacity"], values[-1]["labelOpacity"]) > .95
        assert any(0 < v["labelOpacity"] < .95 for v in values)
    thumb = [row["thumb"]["centerXdp"] for row in states("switch-toggle")]
    assert min(thumb) < max(thumb) and len(set(thumb)) > 2
    print("Film properties: pill width and alpha, two page layers, Back transform, FAB width and visible label opacity, switch travel verified.")


if __name__ == "__main__":
    inspect(Path(sys.argv[1]))
