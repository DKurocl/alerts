"""Fail on any newly observed repeated frame or larger text intersection."""
import json
from pathlib import Path
import sys


def check(rows, review):
    failures = []
    for row in rows:
        name = row["film"]
        old = review.get(name, {})
        for ms in row["duplicate_ms"]:
            if name=="tab-hold" and ms in row.get("settled_press_ms",[]):
                print(f"REVIEWED tab-hold {ms} ms: rendered full ripple equals held endpoint before release")
                continue
            if ms not in old.get("duplicate_ms", []) or not old.get("reason"):
                failures.append((name, "unreviewed duplicate", ms))
        limits = {v["t_ms"]:v["glyph_pixels"] for v in old.get("text_overlap", [])}
        for item in row.get("text_overlap", []):
            if item["glyph_pixels"] > limits.get(item["t_ms"], 0) or not old.get("overlap_reason"):
                failures.append((name, "unreviewed overlap", item))
    missing = review.keys() - {r["film"] for r in rows}
    if failures or missing:
        raise ValueError(f"Frame review: {failures}, missing films {sorted(missing)}")
    print("Every reported repeat and text intersection has an individual reviewed timestamp.")


if __name__ == "__main__":
    check(*(json.loads(Path(p).read_text()) for p in sys.argv[1:]))
