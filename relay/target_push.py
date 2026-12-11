"""Which of the relay's targets (targets.json, written by relay/Targets.kt) to tell the phone about: those near the owner's home raion.

Pure functions, no network: civil_push.py sends what due() returns. A target is near when the channels place it, or the place it heads
to, within NEAR_KM of the middle of Khmelnytskyi raion, at medium or high confidence, reported in the last five minutes. Each target is
told once, and again only when it has come at least CLOSER_KM nearer and five minutes have passed."""
import math

HOME = (49.4229, 26.9871)
NEAR_KM = 60
CLOSER_KM = 15
FRESH_MS = 5 * 60 * 1000
REPEAT_MS = 5 * 60 * 1000


def km(a, b):
    x = math.radians(b[1] - a[1]) * math.cos(math.radians((a[0] + b[0]) / 2))
    y = math.radians(b[0] - a[0])
    return 6371 * math.hypot(x, y)


def distance(target):
    """Kilometres from home to the target, or to where it heads when that is nearer."""
    here = km(HOME, (target["lat"], target["lon"]))
    to = target.get("to")
    if to:
        here = min(here, km(HOME, (to["lat"], to["lon"])))
    return here


def due(feed, told, now_ms):
    """The messages to send now and the new record of what was told: {id: [km, when]}."""
    messages, record = [], {}
    for t in feed.get("targets", []):
        if t.get("confidence") not in ("HIGH", "MEDIUM") or t.get("region") or now_ms - t["updated"] > FRESH_MS:
            continue
        d = distance(t)
        if d > NEAR_KM:
            continue
        before = told.get(t["id"])
        if before and not (d <= before[0] - CLOSER_KM and now_ms - before[1] >= REPEAT_MS):
            record[t["id"]] = before
            continue
        record[t["id"]] = [d, now_ms]
        messages.append({
            "kind": "target_near", "id": t["id"], "type": t["type"], "count": str(t.get("count") or ""), "place": t.get("place", ""),
            "km": str(round(d)), "approaching": "1" if t.get("approaching") else "0", "sources": str(len(t.get("sources", []))),
            "confidence": t["confidence"], "updated": str(t["updated"]),
        })
    # What left the feed is forgotten; what is still there but not near keeps its record, so it is not told again on a wobble.
    for key, value in told.items():
        if key not in record and any(t["id"] == key for t in feed.get("targets", [])):
            record[key] = value
    return messages, record
