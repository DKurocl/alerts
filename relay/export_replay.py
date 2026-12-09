"""Publish the relay's derived civil observations only. No tokens or upstream messages."""
import gzip
import json
import os
from pathlib import Path
import sqlite3
import sys
import tempfile
import time


def export(db, end):
    start = end - 86_400_000
    frames = []
    rows = db.execute("SELECT first_ms,last_ms,snapshot FROM public_map_history WHERE last_ms>=? AND first_ms<=? ORDER BY first_ms",
                      (start, end))
    for first, last, snapshot in rows:
        state = json.loads(snapshot)
        # Preserve absent districts as unknown. All geometry identifiers refer to the public feed.
        districts = {key: (value[1] or "ACTIVE") if value[0] else "CLEAR"
                     for key, value in state["districts"].items()}
        frames.append([max(first, start), min(last, end), state["oblasts"], districts])
    return {"version": 1, "start": start, "end": end, "frames": frames}


if __name__ == "__main__":
    output = Path(sys.argv[2])
    with sqlite3.connect(Path(sys.argv[1]).resolve().as_uri() + "?mode=ro", uri=True) as db:
        data = export(db, int(time.time() * 1000))
    with tempfile.NamedTemporaryFile(dir=output.parent, delete=False) as temp:
        name = temp.name
        temp.write(gzip.compress(json.dumps(data, separators=(",", ":"), ensure_ascii=False).encode(), compresslevel=5))
    os.chmod(name, 0o644)
    os.replace(name, output)
