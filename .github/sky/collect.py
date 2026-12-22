"""Temporary: reads the public preview of one Telegram channel back to a date and prints the posts gzipped."""
import base64, gzip, html, json, re, sys, time, urllib.request
from datetime import datetime, timezone

CHANNEL, SINCE = sys.argv[1], datetime.fromisoformat(sys.argv[2]).replace(tzinfo=timezone.utc)
UA = {"User-Agent": "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131 Safari/537.36"}

def get(url):
    for i in range(5):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=30) as r:
                return r.read().decode("utf-8", "replace")
        except Exception as e:
            print("retry", url, e, file=sys.stderr); time.sleep(5 * (i + 1))
    raise SystemExit("failed " + url)

def text_of(block):
    m = re.search(r'<div class="tgme_widget_message_text[^"]*"[^>]*>(.*?)</div>', block, re.S)
    if not m: return ""
    t = re.sub(r"<br\s*/?>", "\n", m.group(1))
    t = re.sub(r"<[^>]+>", "", t)
    return html.unescape(t).strip()

first = get(f"https://t.me/s/{CHANNEL}")
title = re.search(r'<meta property="og:title" content="([^"]*)"', first)
print("TITLE", title and html.unescape(title.group(1)))
posts, page, before, oldest = {}, first, None, None
while True:
    ids = []
    for b in re.split(r'(?=<div class="tgme_widget_message_wrap)', page):
        p = re.search(r'data-post="[^/"]+/(\d+)"', b)
        t = re.search(r'<time datetime="([^"]+)"', b)
        if not p or not t: continue
        pid = int(p.group(1)); ids.append(pid)
        at = datetime.fromisoformat(t.group(1))
        posts[pid] = [pid, at.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), text_of(b)]
        oldest = at if oldest is None or at < oldest else oldest
    if not ids: break
    low = min(ids)
    if oldest < SINCE or low <= 1 or (before is not None and low >= before): break
    before = low
    time.sleep(1.0)
    page = get(f"https://t.me/s/{CHANNEL}?before={before}")
rows = sorted(posts.values())
print("POSTS", len(rows), "FROM", rows[0][1] if rows else None, "TO", rows[-1][1] if rows else None)
raw = base64.b64encode(gzip.compress(json.dumps(rows, ensure_ascii=False).encode())).decode()
print("BEGIN-POSTS")
for i in range(0, len(raw), 20000): print(raw[i:i + 20000])
print("END-POSTS")
