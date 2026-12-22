import os
import sys,glob,json,collections
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
import measure_targets as m
d=sys.argv[1]
snaps=[json.load(open(f)) for f in sorted(glob.glob(d+'/snap-*.json'))]
prev={}
rows=[]
for s in snaps:
    for t in s['fused']['targets']:
        if t.get('region'): continue
        cur=(t['lat'],t['lon'])
        p=prev.get(t['id'])
        if p and p['est'] and m.km(p['fix'],cur)>2:
            ext=m.km(p['fix'],p['est'])
            rows.append((t['type'],ext,m.km(p['est'],cur),m.km(p['fix'],cur)))
        prev[t['id']]={'fix':cur,'est':tuple(t['est']) if t.get('est') else None}
for kind in ['DRONE','JET_DRONE']:
    print(kind)
    for lo,hi in [(0,10),(10,20),(20,30),(30,45),(45,70),(70,200)]:
        r=[x for x in rows if x[0]==kind and lo<=x[1]<hi]
        if not r: continue
        better=sum(1 for x in r if x[2]<x[3])
        print(f"  extrapolated {lo}-{hi} km: n {len(r)} estimate closer than last fix {better}/{len(r)} | median error est {m.pct([x[2] for x in r],.5):.0f} km, fix {m.pct([x[3] for x in r],.5):.0f} km")
