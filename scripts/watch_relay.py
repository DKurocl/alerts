"""Tells the phone when the relay is dead, from outside it: a relay that is down cannot say so itself (what it can say is in
relay/civil_push.py). .github/workflows/relay-watch.yml runs this every ten minutes with the state of the last run.

watch_relay.py STATE_FILE   reads health.json over the phone's own pinned connection; six failures in five minutes are an outage
watch_relay.py --test       only sends the test push

One outage is told once: a push to the phone when FCM_SERVICE_ACCOUNT is set, and a failed run (exit 1), which GitHub mails to the owner. The
runs after it end well until the relay is back, so there is one mail for one outage. Prints no address, key or token.
"""
import base64
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

import check_relay_health

TOPIC = "alerts-civil-khmelnytskyi-v1"
URL = "https://fcm.googleapis.com/v1/projects/alerts-3bf08/messages:send"
TOKEN_URL = "https://oauth2.googleapis.com/token"
TRIES, PAUSE = 6, 60
# The push service writes its heartbeat every two seconds and stops while it cannot deliver; the phone allows the same three minutes.
HEARTBEAT = 180
# A relay that goes up and down is told once an hour.
AGAIN = 3600


def alive():
    """Whether the relay answers with a fresh heartbeat. A failure prints its kind, never the address or the contents."""
    try:
        age = time.time() - check_relay_health.read("health.json", 16384)["generated"] / 1000
        if abs(age) <= HEARTBEAT:
            return True
        print("heartbeat is", round(age), "s old")
    except Exception as error:
        print("no answer:", str(error) if isinstance(error, check_relay_health.CheckFailure) else type(error).__name__)
    return False


def access_token(account):
    """An OAuth token for the service account: a JWT signed with openssl, so a run needs no packages."""
    def part(data):
        return base64.urlsafe_b64encode(data).rstrip(b"=")
    now = int(time.time())
    claims = {"iss": account["client_email"], "scope": "https://www.googleapis.com/auth/firebase.messaging",
              "aud": TOKEN_URL, "iat": now, "exp": now + 600}
    unsigned = part(b'{"alg":"RS256","typ":"JWT"}') + b"." + part(json.dumps(claims).encode())
    with tempfile.NamedTemporaryFile() as key:  # Mode 600, removed at once.
        key.write(account["private_key"].encode())
        key.flush()
        signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", key.name], input=unsigned, capture_output=True, check=True).stdout
    form = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                                   "assertion": (unsigned + b"." + part(signature)).decode()}).encode()
    with urllib.request.urlopen(urllib.request.Request(TOKEN_URL, form), timeout=20) as response:
        return json.load(response)["access_token"]


def push(server):
    """Asks the phone to look at the relay itself (RelayWatch.kt). False without the secret or when FCM did not take it."""
    secret = os.environ.get("FCM_SERVICE_ACCOUNT", "").strip()
    if not secret:
        print("FCM_SERVICE_ACCOUNT is not set: no push, only this run's result")
        return False
    message = {"topic": TOPIC, "data": {"kind": "relay_refresh", "server": server},
               "android": {"priority": "normal" if server == "up" else "high", "ttl": "21600s", "collapse_key": "relay_refresh"}}
    try:
        token = access_token(json.loads(secret))
        request = urllib.request.Request(URL, json.dumps({"message": message}).encode(),
                                         {"Authorization": "Bearer " + token, "Content-Type": "application/json"})
        urllib.request.urlopen(request, timeout=20).close()
    except Exception as error:
        print("push failed:", type(error).__name__, error.code if isinstance(error, urllib.error.HTTPError) else "")
        return False
    print("push sent:", server)
    return True


def watch(state, alive=alive, push=push, sleep=time.sleep, now=time.time):
    """One run: the next state ("down" since when, "pushed", "last" told) and whether this run is the one that tells an outage."""
    if alive():
        if "down" not in state:
            return state, False
        sleep(PAUSE)
        if not alive():
            return state, False
        print("the relay is back")
        if state.get("pushed") and not push("up"):
            return state, False
        return {"last": state["last"]}, False
    if "down" in state:
        print("still down")
        return ({**state, "pushed": True} if not state.get("pushed") and push("down") else state), False
    since = int(now())
    for _ in range(TRIES - 1):
        sleep(PAUSE)
        if alive():
            print("a short break, not an outage")
            return state, False
    if now() - state.get("last", 0) < AGAIN:
        print("down again within the hour: already told")
        return state, False
    return {"down": since, "last": int(now()), "pushed": push("down")}, True


def main(path):
    file = Path(path)
    try:
        state = json.loads(file.read_text())
    except (OSError, ValueError):
        state = {}
    after, told = watch(state)
    if after != state:
        file.write_text(json.dumps(after))
        if "GITHUB_OUTPUT" in os.environ:
            with open(os.environ["GITHUB_OUTPUT"], "a") as output:
                output.write("changed=true\n")
    if told:
        print("::error::The Alerts relay has not answered for five minutes")
    return int(told)


if __name__ == "__main__":
    if sys.argv[1:] == ["--test"]:
        raise SystemExit(0 if push("test") else 1)
    raise SystemExit(main(sys.argv[1]))
