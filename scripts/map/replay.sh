#!/bin/bash
# usage: replay.sh RUN [OUT]  -> replays corpus, prints metrics without the per-minute table
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
D=${CORPUS_DIR:-$HOME/alerts-corpus}/$1; O=$D/${2:-out}; rm -rf $O
TRACE=1 "$ROOT/relay/build/install/relay/bin/relay" replay-targets $D/corpus.jsonl $O 2>&1 | grep -v JAVA_TOOL
cd "$ROOT" && python3 scripts/measure_targets.py $O $D/render.json 2>&1 | grep -v '^[0-9][0-9]:' | grep -v '^time(UTC)'
