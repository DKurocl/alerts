"""How large each source's answer is, plain and gzipped, and whether an unchanged one costs a body. Sizes only: never prints contents."""
import gzip
import ssl
import urllib.error
import urllib.request
from pathlib import Path

CERT = Path(__file__).resolve().parents[1] / "apps/alerts/src/main/res/raw/replay_server.pem"
RELAY = "https://92.5.67.232/civil/"
SOURCES = ["https://vadimklimenko.com/map/statuses.json", "https://hoe.com.ua/page/pogodinni-vidkljuchennja",
           "https://hoe.com.ua/post/novini-kompaniji", "https://t.me/s/ukrenergo",
           RELAY + "health.json", RELAY + "outages.json", RELAY + "targets.json"]


def get(url, **headers):
    context = ssl.create_default_context(cafile=str(CERT)) if url.startswith(RELAY) else ssl.create_default_context()
    request = urllib.request.Request(url, headers={"User-Agent": "okhttp/4.12.0", "Accept-Encoding": "gzip", **headers})
    try:
        with urllib.request.urlopen(request, timeout=20, context=context) as answer:
            return answer.status, answer.read(), answer.headers
    except urllib.error.HTTPError as error:
        return error.code, error.read(), error.headers


def text(body, headers):
    return gzip.decompress(body) if headers.get("Content-Encoding") == "gzip" else body


for url in SOURCES:
    name = url.removeprefix("https://")
    try:
        status, body, headers = get(url)
        plain = text(body, headers)
        line = f"SIZE {name} {status}: {len(body)} B on the wire, {len(plain)} B plain"
        for header, field in (("Last-Modified", "If-Modified-Since"), ("ETag", "If-None-Match")):
            if headers.get(header):
                again, rest, _ = get(url, **{field: headers[header]})
                line += f"; with {field} {again}, {len(rest)} B"
        print(line)
        if name.startswith("t.me"):
            import re
            newest = max(int(n) for n in re.findall(rb'data-post="ukrenergo/(\d+)"', plain))
            status, body, headers = get(f"{url}?after={newest}")
            print(f"SIZE {name}?after=newest {status}: {len(body)} B on the wire, {len(text(body, headers))} B plain")
    except Exception as error:
        print(f"SIZE {name} failed: {type(error).__name__}")
