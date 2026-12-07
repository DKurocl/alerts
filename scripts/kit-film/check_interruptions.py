"""Check two real rendered trajectories around each mid-motion input in both themes."""
import json
from pathlib import Path
import sys
from PIL import Image, ImageChops


def changed(a, b):
    if a is None or b is None:
        return a is not b
    return ImageChops.difference(a, b).getbbox() is not None


def verify(root):
    midpoints = {"pill":96, "page":128, "switch":192, "fab":128, "expand":96, "menu":128, "sheet":160}
    for theme in ("", "light"):
        base = root / theme
        for part, when in midpoints.items():
            folder = base / "interruptions" / part
            record = json.loads((folder/"frames.json").read_text())
            popup = isinstance(record, list)
            rows = record if popup else record["frames"]
            samples = []
            for row in rows:
                name = row.get("file") if popup else f"{row['index']:04}.png"
                if name:
                    with Image.open(folder/name) as frame:
                        samples.append(frame.convert("RGB"))
                else:
                    samples.append(None)
            i = next(i for i,r in enumerate(rows) if r["t_ms"] == when)
            changes = [j for j in range(1,len(rows)) if changed(samples[j-1],samples[j])]
            assert sum(j<=i for j in changes)>=2 and sum(j>i for j in changes)>=2, (part,changes)
            assert changed(samples[0],samples[i]), (part, "missing intermediate pose")
            assert not changed(samples[0],samples[-1]), (part, "did not return to rest")
            if part == "pill":
                velocity = rows[i]["values"]["tab:Apps"]["springVelocity"]
                retarget = rows[i+1]["values"]["tab:Apps"]["springVelocity"]
                if velocity <= 0 or retarget <= 0:
                    raise AssertionError(("pill lost spring velocity", velocity, retarget))
            print(theme or "dark",part,"input at",when,"ms; changed frames before/after",
                  sum(j<=i for j in changes),sum(j>i for j in changes))


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
