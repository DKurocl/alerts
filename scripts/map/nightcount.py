import os
import sys,glob,json,datetime,collections
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')); import measure_targets as m
d=sys.argv[1]
U=lambda *a: datetime.datetime(*a,tzinfo=datetime.UTC).timestamp()*1000
nights={'19-20 (AF: 311 drones)':(U(2026,12,19,16),U(2026,12,20,5,30)),'20-21 (AF: 126 drones)':(U(2026,12,20,16),U(2026,12,21,5,30))}
DR={'DRONE','JET_DRONE','RECON'}
seen=collections.defaultdict(dict)
for f in sorted(glob.glob(d+'/snap-*.json')):
    s=json.load(open(f))
    for t in s['fused']['targets']:
        info=seen[t['id']]
        info.setdefault('first',s['t']); info['last']=s['t']; info['type']=t['type']
        info['drawn']=info.get('drawn',False) or (t.get('confidence')!='LOW' and not t.get('region') and not (t.get('approaching') and not t.get('trail')))
        info['jet']=t['type']=='JET_DRONE'
for name,(a,b) in nights.items():
    ids=[k for k,v in seen.items() if a<=v['first']<b and v['type'] in DR]
    drawn=[k for k in ids if seen[k]['drawn']]
    jet=[k for k in drawn if seen[k]['jet']]
    peak=0
    for f in sorted(glob.glob(d+'/snap-*.json')):
        t=int(f.split('-')[-1][:-5])
        if a<=t<b:
            s=json.load(open(f)); peak=max(peak,sum(1 for x in m.relay_points(s['fused']) if x['kind'] in DR and m.drawn_mark(x)))
    print(f"{name}: drone tracks started {len(ids)}, drawn {len(drawn)} (jet {len(jet)}), most drawn at once {peak}")
