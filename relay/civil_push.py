"""Send a refresh hint for a newly observed regional civil warning change."""
import datetime
import os
import sqlite3
import time
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account
from requests import RequestException
from google.auth.exceptions import GoogleAuthError

TOPIC = "alerts-civil-khmelnytskyi-v1"
URL = "https://fcm.googleapis.com/v1/projects/alerts-3bf08/messages:send"


def send_latest(db, session, cursor):
    row = db.execute("SELECT id, detected FROM observations ORDER BY id DESC LIMIT 1").fetchone()
    if not row:
        return
    event, detected = row
    if cursor.exists():
        if event == int(cursor.read_text()):
            return
        age = time.time() - datetime.datetime.fromisoformat(detected.replace("Z", "+00:00")).timestamp()
        if 0 <= age < 120:
            message = {"topic": TOPIC, "data": {"kind": "civil_refresh"},
                       "android": {"priority": "high", "ttl": "120s", "collapse_key": "civil_refresh"}}
            response = session.post(URL, json={"message": message}, timeout=12)
            response.raise_for_status()
    temp = cursor.with_suffix(".tmp")
    temp.write_text(str(event))
    temp.replace(cursor)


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
            delay = 2
        except (RequestException, GoogleAuthError, sqlite3.Error) as error:
            print(type(error).__name__, flush=True)
            delay = min(delay * 2, 60)
        time.sleep(delay)


if __name__ == "__main__":
    main()
