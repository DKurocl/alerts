"""Check the two loading lines and the agenda movement in the actual Compose captures, in both themes.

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


def check_reflow(folder):
    """Compare the actual three-line card to the second Weather reveal at its frame timestamps."""
    times, tops = np.loadtxt(folder / "movement.csv", delimiter=",", skiprows=1, dtype=int).T
    if not np.array_equal(times, np.arange(0, 2560, 16)):
        raise ValueError(f"{folder}: missing frames")
    x, y, width, _ = map(lambda n: round(float(n)), (folder / "bounds.txt").read_text().split())

    def card(ms):
        with Image.open(folder / f"{ms}.png") as image:
            return np.array(image.crop((x, y - 100, x + width, y + 142)).convert("RGB"), dtype=int)

    # The long fixture exercises the third line. Every pixel of the title, arrow and
    # all three lines must be final on the first ready frame, even as the agenda moves.
    ready = card(1440)
    for ms in range(992, 1344, 16):
        if not np.array_equal(ready, card(ms)):
            raise ValueError(f"{folder}: unfinished text or moving header at {ms} ms")
    change = np.abs(ready - card(976))
    if change[:90, -48:].max() < 80 or change[-44:].max() < 80:
        raise ValueError(f"{folder}: missing arrow or last line at handoff")

    auto = tops[(times >= 976) & (times < 1536)]
    distance = auto[-1] - auto[0]
    if distance != 52 or np.any(np.diff(auto) < 0):
        raise ValueError(f"{folder}: incorrect travel or rebound: {auto}")
    # Relative to the first frame with the chevron. Normalise the 2x Compose capture
    # to the 33 px vertical displacement in the 572 px recording.
    ms = [0, 16, 32, 49, 66, 82, 100, 116, 133, 149, 166, 182, 200, 215, 233, 249, 267]
    expected = [0, 0, 1, 2, 4, 7, 10, 13, 16, 20, 23, 26, 28, 30, 32, 33, 33]
    actual = np.interp(ms, times - 992, (tops - auto[0]) * 33 / distance)
    error = np.max(np.abs(actual - expected))
    if error > 1.5:
        raise ValueError(f"{folder}: agenda timing off by {error:.2f} normalised px")
    tap = tops[times >= 1536]
    if tap[-1] <= auto[-1]:
        raise ValueError(f"{folder}: tap did not expand the card")
    overshoot = (max(tap) - tap[-1]) / (tap[-1] - auto[-1])
    if overshoot > .025:
        raise ValueError(f"{folder}: excessive tap overshoot {overshoot:.1%}")
    print(f"{folder.name}: ready at 992 ms, travel {distance} px, no rebound, "
          f"max reference error {error:.2f} px, tap overshoot {overshoot:.2%}")


if __name__ == "__main__":
    for theme in ("light", "dark"):
        check(Path("apps/alerts/build/reports/brief-film") / theme)
        check_reflow(Path("apps/alerts/build/reports/brief-film") / f"{theme}-tall")
