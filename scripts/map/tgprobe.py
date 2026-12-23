"""Where the wait between a post and the relay reading it goes.

Reads a few busy channels for a while, each in three ways one right after another: the relay's own read (t.me/s/NAME?after=N),
the plain page (t.me/s/NAME) and the plain page with a throwaway query that no cache can have seen. For every post it writes when
each way first showed it, next to the post's own time and the server's Date header, so a lag of the page, of a cache in front of
it or of the ?after= form shows as a difference between the three.

python3 scripts/map/tgprobe.py MINUTES OUT.jsonl CHANNEL...
"""
import json, re, sys, time, urllib.request, email.utils

minutes, out, channels = float(sys.argv[1]), sys.argv[2], sys.argv[3:]
POST = re.compile(r'data-post="([^"/]+/(\d+))".*?<time datetime="([^"]+)"', re.S)
UA = "Alerts public map/1.0 (delay probe)"


def fetch(url):
    started = time.time()
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "*/*"})
    with urllib.request.urlopen(request, timeout=15) as response:
        body = response.read().decode("utf-8", "replace")
        headers = {k.lower(): v for k, v in response.headers.items()}
    done = time.time()
    posts = [(m.group(2), m.group(3)) for m in POST.finditer(body)]
    return started, done, headers, posts


def iso_ms(text):
    from datetime import datetime
    return datetime.fromisoformat(text).timestamp()


newest = {c: None for c in channels}
end = time.time() + minutes * 60
with open(out, "w") as log:
    while time.time() < end:
        for c in channels:
            urls = {"plain": f"https://t.me/s/{c}"}
            if newest[c] is not None:
                urls["after"] = f"https://t.me/s/{c}?after={newest[c]}"
                # The single-post page of the next numbers: albums and deleted posts can skip a number, so two of them.
                for k in (1, 2):
                    urls[f"next{k}"] = f"https://t.me/{c}/{newest[c] + k}?embed=1&mode=tme"
            for way, url in urls.items():
                try:
                    started, done, headers, posts = fetch(url)
                except Exception as error:
                    log.write(json.dumps({"c": c, "way": way, "error": type(error).__name__ + " " + str(error)[:80], "t": time.time()}) + "\n")
                    if "429" in str(error):
                        time.sleep(30)
                    continue
                keep = {k: headers[k] for k in ("date", "cache-control", "age", "last-modified", "etag", "expires", "x-cache", "cf-cache-status", "server", "vary") if k in headers}
                log.write(json.dumps({"c": c, "way": way, "t0": started, "t1": done, "h": keep,
                                      "p": [[int(n), iso_ms(at)] for n, at in posts]}) + "\n")
                ids = [int(n) for n, _ in posts]
                if way in ("plain", "after") and ids:
                    newest[c] = max(newest[c] or 0, max(ids)) if newest[c] is not None else max(ids) - 1
            time.sleep(0.4)
        log.flush()
