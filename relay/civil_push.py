"""Send a refresh hint for a newly observed regional civil warning change."""
import datetime
import json
import os
import sqlite3
import time
from pathlib import Path

import outage_push
import target_push

TOPIC = "alerts-civil-khmelnytskyi-v1"
TARGETS = Path("/var/www/alerts-replay/targets.json")
HEALTH = Path("/var/www/alerts-replay/health.json")
OUTAGES = Path("/var/www/alerts-replay/outages.json")
URL = "https://fcm.googleapis.com/v1/projects/alerts-3bf08/messages:send"
MAX_HINT_AGE = 600


def latest(db):
    """Newest district coverage change. Older collectors use the same combined cursor."""
    try:
        return db.execute("SELECT id, detected, district, via FROM observations WHERE source='combined' ORDER BY id DESC LIMIT 1").fetchone()
    except sqlite3.OperationalError:
        row = db.execute("SELECT id, detected, district FROM observations ORDER BY id DESC LIMIT 1").fetchone()
        return row + ("public",) if row else None


def send_latest(db, session, cursor):
    row = latest(db)
    if not row:
        return
    event, detected, _, _ = row
    if cursor.exists():
        if event == int(cursor.read_text()):
            return
        age = time.time() - datetime.datetime.fromisoformat(detected.replace("Z", "+00:00")).timestamp()
        # Ten minutes: a change still unsent after an FCM outage of a few minutes goes out when FCM answers again (until then the
        # cursor does not move). A late hint only makes the phone read once more; a record older than that is a restart's backlog.
        if 0 <= age < MAX_HINT_AGE:
            # One hint for the whole oblast. A change nearby must never be labelled as a local all-clear.
            message = {"topic": TOPIC, "data": {"kind": "civil_refresh", "detected": detected},
                       # An hour: a phone that was offline still gets the newest hint when it is back (the key keeps only the
                       # latest), and a late hint only makes it read the sources once more.
                       "android": {"priority": "high", "ttl": "3600s", "collapse_key": "civil_refresh"}}
            response = session.post(URL, json={"message": message}, timeout=12)
            response.raise_for_status()
    temp = cursor.with_suffix(".tmp")
    temp.write_text(str(event))
    temp.replace(cursor)


_targets_cache = {"stamp": None, "feed": None}


def read_targets():
    """targets.json, parsed again only when the file changed: the loop runs every two seconds, the tracker writes every five."""
    stat = TARGETS.stat()
    stamp = (stat.st_mtime_ns, stat.st_size)
    if _targets_cache["stamp"] != stamp:
        _targets_cache["feed"] = json.loads(TARGETS.read_text())
        _targets_cache["stamp"] = stamp
    return _targets_cache["feed"]


def send_targets(session, record):
    """A target near home (see target_push.py), told to the phone once, and again when it comes much closer."""
    if not TARGETS.exists():
        return
    feed = read_targets()
    told = json.loads(record.read_text()) if record.exists() else {}
    messages, updated = target_push.due(feed, told, int(time.time() * 1000))
    for data in messages:
        # Normal priority: the phone takes no action on target_near yet (CivilPush.kt passes only civil and outage refreshes on). FCM
        # lowers an app's high priority messages when they keep ending without a notification, and civil_refresh must stay high.
        message = {"topic": TOPIC, "data": data, "android": {"priority": "normal", "ttl": "300s"}}
        response = session.post(URL, json={"message": message}, timeout=12)
        response.raise_for_status()
    save_changed(record, told, updated)


def send_outages(session, record):
    """An "outage_refresh" push when the outage schedule or Ukrenergo's findings change: the phone then reads that source itself,
    instead of reading both every 15 minutes."""
    if not OUTAGES.exists():
        return
    told = json.loads(record.read_text()) if record.exists() else {}
    feed = json.loads(OUTAGES.read_text())
    changed, updated = outage_push.changes(feed, told)
    if changed:
        message = {"topic": TOPIC, "data": {"kind": "outage_refresh", "what": ",".join(changed)},
                   "android": {"priority": "high", "ttl": "21600s", "collapse_key": "outage_refresh"}}
        response = session.post(URL, json={"message": message}, timeout=12)
        response.raise_for_status()
    save_changed(record, told, updated)
    return feed.get("generated")


def save_changed(record, previous, updated):
    # The loop polls every two seconds. A stable reading needs no new file.
    if previous != updated:
        temp = record.with_suffix(".tmp")
        temp.write_text(json.dumps(updated))
        temp.replace(record)


def write_health(db, now_ms, outage_stamp=None):
    """The heartbeat the phone checks in Push mode (RelayWatch.kt): this loop's time and when each alert source last answered."""
    sources = {}
    for source, confirmed in db.execute("SELECT source, confirmed FROM validators"):
        sources[source] = int(datetime.datetime.fromisoformat(confirmed.replace("Z", "+00:00")).timestamp() * 1000)
    health = {"version": 1, "generated": now_ms, "sources": sources}
    # Report only the snapshot processed successfully, even if the collector has since replaced it.
    if type(outage_stamp) is int and outage_stamp > 0:
        health["outages"] = outage_stamp
    # Whether the relay could read the outage schedule ("ok", "partial" when a subqueue's row was unreadable, "failed"), so a change
    # of the operator's page shows here the same day instead of as a quiet empty schedule.
    try:
        state = json.loads(OUTAGES.read_text()).get("scheduleState")
        if state in ("ok", "partial", "failed"):
            health["schedule"] = state
    except (OSError, ValueError):
        pass
    temp = HEALTH.with_suffix(".tmp")
    temp.write_text(json.dumps(health))
    temp.chmod(0o644)
    temp.replace(HEALTH)


class PushLoop:
    """Retry each source independently. Civil and schedule hints have priority over optional work."""
    def __init__(self, db, session, transport_errors=()):
        self.db, self.session = db, session
        self.errors = (sqlite3.Error, ValueError, OSError, TypeError, KeyError, IndexError,
                       AttributeError, OverflowError) + transport_errors
        self.retries = {}

    def attempt(self, name, operation):
        deadline, delay = self.retries.get(name, (0, 2))
        if time.monotonic() < deadline:
            return False, None
        try:
            value = operation()
        except self.errors as error:
            delay = min(delay * 2, 60)
            self.retries[name] = (time.monotonic() + delay, delay)
            print(name, type(error).__name__, flush=True)
            return False, None
        self.retries.pop(name, None)
        return True, value

    def tick(self):
        state = Path("/var/lib/alerts-push")
        civil_ok, _ = self.attempt("civil", lambda: send_latest(self.db, self.session, state / "cursor"))
        _, stamp = self.attempt("outages", lambda: send_outages(self.session, state / "outages-told.json"))
        # Never renew a healthy civil heartbeat while delivery is failing or backing off.
        if civil_ok:
            self.attempt("health", lambda: write_health(self.db, int(time.time() * 1000), stamp))
        self.attempt("reports", lambda: send_targets(self.session, state / "targets-told.json"))


def main():
    from google.auth.transport.requests import AuthorizedSession
    from google.oauth2 import service_account
    from requests import RequestException
    from google.auth.exceptions import GoogleAuthError

    credentials = service_account.Credentials.from_service_account_file(
        os.path.join(os.environ["CREDENTIALS_DIRECTORY"], "fcm.json"),
        scopes=["https://www.googleapis.com/auth/firebase.messaging"])
    db = sqlite3.connect("file:/var/lib/alerts-relay/region.db?mode=ro", uri=True)
    session = AuthorizedSession(credentials)
    loop = PushLoop(db, session, (RequestException, GoogleAuthError))
    while True:
        loop.tick()
        time.sleep(2)


if __name__ == "__main__":
    main()
