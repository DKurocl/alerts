"""Check the two loading lines in the actual Compose captures, in both themes.

Run after GalleryTest. Requires Pillow and NumPy. The reference recording has
two 26 px bands, a 5 px gap and widths of 480 and 288 px. On the first band
the colour crest moves to the right one width per second. Its lower counterpart
starts about a third of a wavelength to the left.
"""
from pathlib import Path

import numpy as np
from PIL import Image


def check(folder):
    x, y, width, height = map(lambda value: round(float(value)), (folder / "bounds.txt").read_text().split())
    samples = sorted(folder.glob("*.png"), key=lambda file: int(file.stem))
    times = np.array([int(file.stem) for file in samples])
    if len(times) != 80 or not np.array_equal(np.diff(times), np.full(79, 32)):
        raise ValueError(f"{folder}: expected 80 frames at 32 ms intervals")

    def load(file):
        with Image.open(file) as image:
            return np.array(image.crop((x, y, x + width, y + height)).convert("RGB"), dtype=float)

    # Exclude the root page entrance and the transition to text.
    frames = np.stack([load(file) for file in samples[6:30]])
    seconds = times[6:30] / 1000
    offsets = []
    for line, fraction in enumerate([1, .6]):
        row = round(height * (.225 + line * .55))
        traces = frames[:, row - 3:row + 3, :, 0].mean(axis=1)
        length = round(fraction * width)
        # The centre of the stripe must move and the uncovered area must stay still.
        if np.min(np.ptp(traces[:, 8:length-8], axis=0)) < 15:
            raise ValueError(f"{folder}: line {line} is missing or static")
        if line and np.max(np.ptp(traces[:, length+8:], axis=0)) > 2:
            raise ValueError(f"{folder}: second stripe is too wide")
        # Fit the first harmonic over the shared wavelength, including the partial line.
        theta = 2 * np.pi * np.arange(length) / width
        basis = np.stack([np.ones(length), np.cos(theta), np.sin(theta)], axis=1)
        fit = np.linalg.lstsq(basis, traces[:, :length].T, rcond=None)[0]
        phase = np.unwrap(np.angle(fit[1] + 1j * fit[2])) / (2 * np.pi)
        speed, offset = np.polyfit(seconds, phase, 1)
        if abs(speed - 1) > .06:
            raise ValueError(f"{folder}: unexpected sweep speed {speed}")
        offsets.append(offset)
        print(f"{folder.name} summary line {line + 1} moves right at {speed:.3f} cycles/s")
    lead = (offsets[0] - offsets[1]) % 1
    if abs(lead - 1 / 3) > .04:
        raise ValueError(f"{folder}: unexpected phase separation {lead}")
    print(f"{folder.name} line separation {lead:.3f} cycles")


if __name__ == "__main__":
    for theme in ("light", "dark"):
        check(Path("apps/alerts/build/reports/brief-film") / theme)
