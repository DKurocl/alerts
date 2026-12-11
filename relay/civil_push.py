"""Send a refresh hint for a newly observed regional civil warning change."""
import datetime
import json
import os
import sqlite3
import time
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account
from requests import RequestException
from google.auth.exceptions import GoogleAuthError

import outage_push
import target_push

TOPIC = "alerts-civil-khmelnytskyi-v1"
TARGETS = Path("/var/www/alerts-replay/targets.json")
HEALTH = Path("/var/www/alerts-replay/health.json")
OUTAGES = Path("/var/www/alerts-replay/outages.json")
URL = "https://fcm.googleapis.com/v1/projects/alerts-3bf08/messages:send"


def latest(db):
    """The newest change of the home raion's alert as the sources give it together (see RegionalCollector.kt), with what it is and which
    source said it first; a collector from before the second source wrote only its own rows."""
    try:
        return db.execute("SELECT id, detected, district, via FROM observations WHERE source='combined' ORDER BY id DESC LIMIT 1").fetchone()
    except sqlite3.OperationalError:
        row = db.execute("SELECT id, detected, district FROM observations ORDER BY id DESC LIMIT 1").fetchone()
        return row + ("public",) if row else None


def send_latest(db, session, cursor):
    row = latest(db)
    if not row:
        return
    event, detected, district, via = row
    if cursor.exists():
        if event == int(cursor.read_text()):
            return
        age = time.time() - datetime.datetime.fromisoformat(detected.replace("Z", "+00:00")).timestamp()
        if 0 <= age < 120:
            # The phone checks its own sources on "civil_refresh"; state and source say what the relay saw, for its record.
            message = {"topic": TOPIC, "data": {"kind": "civil_refresh", "state": "CLEAR" if district == "CLEAR" else "ALERT",
                                                "source": via or "public", "detected": detected},
                       # An hour: a phone that was offline still gets the newest hint when it is back (the key keeps only the
                       # latest), and a late hint only makes it read the sources once more.
                       "android": {"priority": "high", "ttl": "3600s", "collapse_key": "civil_refresh"}}
            response = session.post(URL, json={"message": message}, timeout=12)
            response.raise_for_status()
    temp = cursor.with_suffix(".tmp")
    temp.write_text(str(event))
    temp.replace(cursor)


def send_targets(session, record):
    """A target near home (see target_push.py), told to the phone once, and again when it comes much closer."""
    if not TARGETS.exists():
        return
    feed = json.loads(TARGETS.read_text())
    told = json.loads(record.read_text()) if record.exists() else {}
    messages, told = target_push.due(feed, told, int(time.time() * 1000))
    for data in messages:
        message = {"topic": TOPIC, "data": data, "android": {"priority": "high", "ttl": "300s"}}
        response = session.post(URL, json={"message": message}, timeout=12)
        response.raise_for_status()
    temp = record.with_suffix(".tmp")
    temp.write_text(json.dumps(told))
    temp.replace(record)


def send_outages(session, record):
    """An "outage_refresh" push when the outage schedule or Ukrenergo's findings change: the phone then reads that source itself,
    instead of reading both every 15 minutes."""
    if not OUTAGES.exists():
        return
    told = json.loads(record.read_text()) if record.exists() else {}
    changed, told = outage_push.changes(json.loads(OUTAGES.read_text()), told)
    if changed:
        message = {"topic": TOPIC, "data": {"kind": "outage_refresh", "what": ",".join(changed)},
                   "android": {"priority": "high", "ttl": "21600s", "collapse_key": "outage_refresh"}}
        response = session.post(URL, json={"message": message}, timeout=12)
        response.raise_for_status()
    temp = record.with_suffix(".tmp")
    temp.write_text(json.dumps(told))
    temp.replace(record)


def write_health(db, now_ms):
    """The heartbeat the phone checks in Push mode (RelayWatch.kt): this loop's time and when each alert source last answered."""
    sources = {}
    for source, confirmed in db.execute("SELECT source, confirmed FROM validators"):
        sources[source] = int(datetime.datetime.fromisoformat(confirmed.replace("Z", "+00:00")).timestamp() * 1000)
    health = {"version": 1, "generated": now_ms, "sources": sources}
    try:
        # When the outage watch last finished a round: the phone leaves the outage sources to the relay only while this is recent.
        health["outages"] = json.loads(OUTAGES.read_text())["generated"]
    except (OSError, ValueError, KeyError):
        pass
    temp = HEALTH.with_suffix(".tmp")
    temp.write_text(json.dumps(health))
    temp.chmod(0o644)
    temp.replace(HEALTH)


def main():
    credentials = service_account.Credentials.from_service_account_file(
        os.path.join(os.environ["CREDENTIALS_DIRECTORY"], "fcm.json"),
        scopes=["https://www.googleapis.com/auth/firebase.messaging"])
    db = sqlite3.connect("file:/var/lib/alerts-relay/region.db?mode=ro", uri=True)
    session = AuthorizedSession(credentials)
    delay = 2
    while True:
        try:
            send_latest(db, session, Path("/var/lib/alerts-push/cursor"))
            send_targets(session, Path("/var/lib/alerts-push/targets-told.json"))
            send_outages(session, Path("/var/lib/alerts-push/outages-told.json"))
            write_health(db, int(time.time() * 1000))
            delay = 2
        except (RequestException, GoogleAuthError, sqlite3.Error, ValueError, OSError) as error:
            print(type(error).__name__, flush=True)
            delay = min(delay * 2, 60)
        time.sleep(delay)


if __name__ == "__main__":
    main()
