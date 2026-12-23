"""Read-only checks of the pinned phone endpoints. Never print a feed, a post or an event."""
import gzip
import http.client
import io
import json
from pathlib import Path
import ssl
import time

CERT = Path(__file__).resolve().parents[1] / "apps/alerts/src/main/res/raw/replay_server.pem"
HOST = "92.5.67.232"
MIB = 1024 * 1024


class CheckFailure(Exception):
    """Messages in this class are safe to display in CI."""


def read(path, limit):
    ctx = ssl.create_default_context(cafile=str(CERT))
    conn = http.client.HTTPSConnection(HOST, timeout=12, context=ctx)
    try:
        start = time.monotonic()
        conn.request("GET", "/civil/" + path, headers={"Cache-Control": "no-cache"})
        response = conn.getresponse()
        if response.status != 200:
            raise CheckFailure(f"HTTP {response.status}")
        data = response.read(limit + 1)
        if len(data) > limit:
            raise CheckFailure("oversize response")
        if path.endswith(".gz"):
            with gzip.GzipFile(fileobj=io.BytesIO(data)) as archive:
                data = archive.read(limit + 1)
            if len(data) > limit:
                raise CheckFailure("oversize archive")
        doc = json.loads(data)
        if not isinstance(doc, dict) or not (doc.get("version") == 1 or (
                path == "targets.json" and doc.get("version") == 3) or (
                path in ("targets.json", "targets-day.json.gz") and doc.get("version") == 2
                and doc.get("provider") == "NEPTUN")):
            raise CheckFailure("unexpected schema version")
        print(path, "TLS verified, HTTP 200,", round(1000 * (time.monotonic() - start)), "ms")
        return doc
    finally:
        conn.close()


def check_time(label, stamp, budget):
    if type(stamp) is not int or stamp <= 0:
        raise CheckFailure("missing timestamp")
    age = time.time() - stamp / 1000
    print(label, "age", round(age, 1), "s")
    if abs(age) > budget:
        raise CheckFailure("outside freshness window")


def inspect(path, doc):
    if path == "health.json":
        check_time("heartbeat", doc["generated"], 180)
        sources = doc["sources"]
        check_time("latest civil source", max(sources.values()), 600)
        print("civil sources within ten minutes", sum(abs(time.time() - t / 1000) <= 600 for t in sources.values()), "of", len(sources))
        check_time("outage check", doc.get("outages"), 900)
        state = doc.get("schedule")
        print("outage schedule read", state)
        if state == "failed":
            raise CheckFailure("outage schedule unreadable")
        problems = sorted(name for name in doc.get("problems") or {} if name in ("alerts", "map", "telegram"))
        if problems:
            raise CheckFailure("the relay reports: " + ", ".join(problems))
    elif path == "targets.json":
        check_time("report feed", doc["generated"], 120)
        if (not isinstance(doc["targets"], list) or type(doc["answering"]) is not int
                or type(doc["channels"]) is not int or not 0 < doc["answering"] <= doc["channels"]):
            raise CheckFailure("report feed incomplete")
        print("responding sources", int(doc["answering"]), "of", int(doc["channels"]))
    else:
        rows = doc["frames"]
        if not isinstance(rows, list) or not rows:
            raise CheckFailure("empty archive")
        if path == "day.json.gz":
            if not 0 < doc["end"] - doc["start"] <= 86_400_000 or len(rows[-1]) < 4:
                raise CheckFailure("invalid replay bounds")
            check_time("civil replay", doc["end"], 600)
        else:
            check_time("report archive", rows[-1][0], 600)


if __name__ == "__main__":
    failures = 0
    for filename, cap in (("health.json", 16384), ("day.json.gz", 16 * MIB),
                          ("targets.json", 2 * MIB), ("targets-day.json.gz", 8 * MIB)):
        try:
            inspect(filename, read(filename, cap))
        except Exception as exc:
            # Unexpected response contents must not get into public workflow logs.
            reason = str(exc) if isinstance(exc, CheckFailure) else type(exc).__name__
            print(filename, "check failed", reason[:100])
            failures += 1
    raise SystemExit(bool(failures))
