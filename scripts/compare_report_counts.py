"""One read per public service. Print only aggregate report counts, never incident data.

NEPTUN https://neptun.in.ua/ (API terms and schema at https://neptun.in.ua/developers).
A record is not a unique aircraft or necessarily a visible symbol. No monitoring loop.
"""
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import json
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import check_relay_health as health


def classify(row):
    if row["type"] == "AIRCRAFT":
        return "outside_categories"
    if row.get("guessed"):
        return "unidentified"
    if row.get("confidence") not in ("MEDIUM", "HIGH"):
        return "weak"
    if row.get("region"):
        return "region_only"
    if row.get("approaching"):
        return "destination_only"
    if not (row.get("place") or "").strip():
        return "no_label"
    return "named_place_before_app_checks"


def summary(rows):
    if not isinstance(rows, list):
        raise ValueError("Invalid record list")
    groups = sum(type(r.get("count")) is int and r["count"] > 1 for r in rows)
    return {"records": len(rows), "reports_of_groups": groups}


def age_buckets(now, timestamps):
    counts = Counter()
    for stamp in timestamps:
        if stamp is None:
            counts["unknown"] += 1
            continue
        age = now - stamp
        counts["over_15min" if age > 900 else "last_15min" if age >= -15 else "unknown"] += 1
    return dict(counts)


def iso_time(raw):
    if not isinstance(raw, str):
        return None
    try:
        stamp = datetime.fromisoformat(raw.replace("Z", "+00:00"))
    except ValueError:
        return None
    return stamp.timestamp() if stamp.tzinfo else None


def neptun():
    req = Request("https://neptun.in.ua/api/v1/threats",
                  headers={"Accept": "application/json", "Cache-Control": "no-cache",
                           "User-Agent": "Alerts aggregate comparison/1.0"})
    with urlopen(req, timeout=12) as response:
        raw = response.read(2 * health.MIB + 1)
    if len(raw) > 2 * health.MIB:
        raise ValueError("Oversized response")
    doc = json.loads(raw)
    stamp = iso_time(doc.get("serverTime"))
    if stamp is None:
        raise ValueError("Invalid timestamp")
    rows = doc["threats"]
    return stamp, {**summary(rows), "confirmed_at": age_buckets(stamp, (iso_time(r.get("confirmedAt")) for r in rows))}


def relay():
    doc = health.read("targets.json", 2 * health.MIB)
    rows = doc["targets"]
    stamp = doc["generated"] / 1000
    times = (r["updated"] / 1000 if type(r.get("updated")) is int else None for r in rows)
    return stamp, {**summary(rows), "updated": age_buckets(stamp, times),
                   "categories": dict(Counter(map(classify, rows)))}


def compare(reference, ours, now):
    a, b = reference[0], ours[0]
    if not (abs(a - b) <= 15 and abs(now - a) <= 30 and abs(now - b) <= 30):
        raise ValueError("Samples are not contemporaneous")
    return {"time_utc": datetime.fromtimestamp(max(a, b), timezone.utc).isoformat(),
            "skew_seconds": round(abs(a - b), 2), "NEPTUN https://neptun.in.ua/": reference[1],
            "Alerts server": ours[1]}


if __name__ == "__main__":
    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            first, second = pool.submit(neptun), pool.submit(relay)
            print(json.dumps(compare(first.result(), second.result(), time.time()), indent=2))
    except HTTPError as exc:
        raise SystemExit(f"No comparable samples (HTTP {exc.code})") from None
    except Exception as exc:
        # No untrusted response content in CI logs.
        raise SystemExit("No comparable samples (" + type(exc).__name__ + ")") from None
