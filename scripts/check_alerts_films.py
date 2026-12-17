"""Run the v1.1.0 film gates on the family used to build Alerts."""
from pathlib import Path
from subprocess import run
import sys


def check(script, *args, reviewed=False):
    result = run([sys.executable, str(script), *map(str, args)])
    if result.returncode and not (reviewed and result.returncode == 1):
        raise SystemExit(result.returncode)


if __name__ == "__main__":
    kit = Path(".agents/skills/pixel-apk/scripts")
    review = Path("scripts/kit-film")
    reports = Path("family/build/reports")
    check(Path("scripts/check_brief_film.py"))
    check(review / "check_interruptions.py", reports)
    for base in (reports, reports / "light"):
        films = base / "film"
        check(kit / "flicker_scan.py", "film", films, "--json", films / "scan.json", reviewed=True)
        check(review / "check_film_values.py", films)
        check(kit / "flicker_scan.py", "polish", films, base / "clock-films",
              "--json", films / "polish.json", reviewed=True)
        # The upstream amplitude and overlap limits were reviewed against dark captures.
        if base == reports:
            check(review / "check_reviewed_films.py", films / "scan.json", review / "film-findings.json")
            check(review / "check_polish_review.py", films / "polish.json", review / "reviewed-frames.json")
        check(review / "compare_film_references.py", films)
        app = Path("apps/alerts/build/reports") / base.relative_to(reports) / "app-tab-film"
        check(kit / "app_bar.py", app, "--json", app / "timing.json")
        check(review / "compare_tab_pages.py", app, review / "tab-traces")
