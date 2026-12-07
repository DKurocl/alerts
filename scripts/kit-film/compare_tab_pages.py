"""Compare page replacement at matched elapsed times, using numeric phone traces."""
import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image


def compare(folder, refs):
    times = json.loads((folder / "capture.json").read_text())["times_ms"]
    frames = np.asarray([np.array(Image.open(folder / "content" / f"{t}.png").convert("L"),
                                  dtype=np.float32) for t in times])
    delta = frames[-1] - frames[0]
    mask = abs(delta) >= 12
    if mask.sum() < 64:
        raise ValueError("No distinct tab content")
    phase = ((frames[:, mask] - frames[0, mask]) * delta[mask]).sum(axis=1) / (delta[mask]**2).sum()
    arrived = np.where(phase >= .9)[0]
    first_change = np.flatnonzero(np.abs(phase) > .1)
    if not len(arrived) or not len(first_change) or arrived[0] != first_change[0] or min(phase[arrived[0]:]) < .9:
        raise AssertionError(f"Generated root contents should swap in one rendered frame: {phase}")
    print("Measured kit timestamps (ms) and computed change in body pixels", list(zip(times, phase.round(3).tolist())))
    times = np.asarray(times) - times[arrived[0] - 1]
    for ref in sorted(refs.glob("*.json")):
        data = json.loads(ref.read_text())
        print(ref.stem, "phone PTS / elapsed ms / computed phone fraction / last available kit fraction")
        for row in data["frames"]:
            age = (row["pts_s"] - data["last_old_s"]) * 1000
            if 0 <= age <= times[-1]:
                idx = np.searchsorted(times, age, side="right") - 1
                print(f"{row['pts_s']:.6f} {age:7.2f} {row['projected_fraction']:7.3f} {phase[idx]:7.3f}")
    print("Origin is the last old frame. Kit sample-and-hold limits timing resolution to its captured cadence.")


if __name__ == "__main__":
    compare(Path(sys.argv[1]), Path(sys.argv[2]))
