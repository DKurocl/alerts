"""Pair v72 and current screenshots, including the civil replacement for the old map layer."""
from pathlib import Path
import argparse
from PIL import Image, ImageDraw


def compare(before, after, output):
    output.mkdir(parents=True, exist_ok=True)
    names = sorted(p.name for p in before.glob("*-light.png") if
                   (before / p.name.replace("-light.png", "-dark.png")).is_file())
    if not names:
        raise ValueError(f"No paired baseline renders in {before}")
    for name in names:
        stem = name.removesuffix("-light.png")
        pictures = []
        for theme in ("light", "dark"):
            for folder, label in ((before, "v72"), (after, "Restyle")):
                # Only the retired layer has a successor. Unrelated missing renders must still fail.
                replacement = {"map-menu-targets": "map-civil-warning", "map-reports-offline": "map-stale"}
                screen = replacement.get(stem, stem) if folder == after else stem
                if screen != stem:
                    label = screen.replace("-", " ").capitalize()
                with Image.open(folder / f"{screen}-{theme}.png") as source:
                    thumb = source.convert("RGB")
                    thumb.thumbnail((340, 770), Image.Resampling.LANCZOS)
                    pictures.append((f"{label} / {theme}", thumb))
        height = max(im.height for _, im in pictures)
        sheet = Image.new("RGB", (4 * 356, height + 58), "white")
        draw = ImageDraw.Draw(sheet)
        draw.text((8, 6), stem, fill="black")
        for index, (caption, picture) in enumerate(pictures):
            x = index * 356 + 8
            draw.text((x, 28), caption, fill="black")
            sheet.paste(picture, (x, 50))
        sheet.save(output / f"{stem}.png")
    print(f"Paired light and dark renders for {len(names)} screens and states")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ("before", "after", "output"):
        parser.add_argument(arg, type=Path)
    args = parser.parse_args()
    compare(args.before, args.after, args.output)
