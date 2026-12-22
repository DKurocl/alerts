#!/bin/bash
# variant.sh NAME  (env CONFIRM_ONLY / MUTE passed through)
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
O=${CORPUS_DIR:-$HOME/alerts-corpus}/hist/$1; rm -rf $O
TRACE=1 "$ROOT/relay/build/install/relay/bin/relay" replay-targets ${CORPUS_DIR:-$HOME/alerts-corpus}/hist/corpus.jsonl $O 2>&1 | grep -v JAVA_TOOL >/dev/null
cd "$ROOT" && python3 scripts/measure_targets.py $O /tmp/r.json 2>&1 | grep -E "impossible|of them" | sed 's/possible duplicates.*of them/same-place dups/'
python3 "$ROOT/scripts/map/"nightcount.py $O
python3 - "$O" "$ROOT" <<'PY'
import sys,glob,json
sys.path.insert(0, sys.argv[2] + '/scripts'); import measure_targets as m
d=sys.argv[1]; tr={}
for f in sorted(glob.glob(d+'/snap-*.json')):
    for x in m.relay_points(json.load(open(f))['fused']):
        if x['kind'] in ('DRONE','JET_DRONE','RECON') and m.drawn_mark(x): tr.setdefault(x['id'],[]).append(x['last'])
moving=sum(1 for v in tr.values() if max(m.km(v[0],p) for p in v)>=20)
print('drone tracks that flew 20+ km (all 60 h):',moving,'of',len(tr))
PY
