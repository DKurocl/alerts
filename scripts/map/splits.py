import os
import sys,glob,json,datetime,collections
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')); import measure_targets as m
d=sys.argv[1]
U=lambda *a: datetime.datetime(*a,tzinfo=datetime.UTC).timestamp()*1000
a,b=(U(2026,12,19,16),U(2026,12,20,5,30)) if len(sys.argv)<3 else (U(2026,12,19,16),U(2026,12,20,1))
DR={'DRONE','JET_DRONE','RECON'}
tr={}
for f in sorted(glob.glob(d+'/snap-*.json')):
    t=int(f.split('-')[-1][:-5])
    if not (a<=t<b): continue
    s=json.load(open(f))
    for x in m.relay_points(s['fused']):
        if x['kind'] not in DR or not m.drawn_mark(x): continue
        r=tr.setdefault(x['id'],{'first':t,'firstpos':x['last'],'kind':x['kind']})
        r['last']=t; r['lastpos']=x['pos']; r['heading']=x['heading']
ends=sorted(tr.items(),key=lambda kv:kv[1]['last'])
starts=sorted(tr.items(),key=lambda kv:kv[1]['first'])
cont=0; pairs=[]
for k,e in ends:
    for k2,s2 in starts:
        if k2==k: continue
        dt=(s2['first']-e['last'])/60000
        if 0<=dt<=10 and m.km(e['lastpos'],s2['firstpos'])<=30:
            cont+=1; pairs.append((k,k2,dt,round(m.km(e['lastpos'],s2['firstpos'])))); break
print(f"drawn drone tracks {len(tr)}, a track ending and another starting within 30 km and 10 min of it: {cont}; median life {m.pct([(v['last']-v['first'])/60000 for v in tr.values()],.5)} min")
for p in pairs[:8]: print('  ',p)
