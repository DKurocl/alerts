import os
import sys,glob,json,datetime,collections
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')); import measure_targets as m
d=sys.argv[1]
U=lambda *a: datetime.datetime(*a,tzinfo=datetime.UTC).timestamp()*1000
a,b=U(2026,12,20,16),U(2026,12,21,5,30)
tr={}
for f in sorted(glob.glob(d+'/snap-*.json')):
    t=int(f.split('-')[-1][:-5])
    if not (a<=t<b): continue
    for x in m.relay_points(json.load(open(f))['fused']):
        if x['kind'] not in ('DRONE','JET_DRONE') or not m.drawn_mark(x): continue
        r=tr.setdefault(x['id'],{'first':t,'firstpos':x['last'],'kind':x['kind'],'firsthead':x['heading']})
        r['last']=t; r['lastpos']=x['pos']; r['lastfix']=x['last']; r['heading']=x['heading']; r['fixAt']=x['fixAt']
for kind in ('DRONE','JET_DRONE'):
    T={k:v for k,v in tr.items() if v['kind']==kind}
    lives=[(v['last']-v['first'])/60000 for v in T.values()]
    print(kind,'tracks',len(T),'median life',m.pct(lives,.5))
    for km_,mins in [(30,10),(60,25),(100,40)]:
        n=0
        for k,e in T.items():
            for k2,s in T.items():
                if k2==k: continue
                dt=(s['first']-e['last'])/60000
                if 0<=dt<=mins and m.km(e['lastpos'],s['firstpos'])<=km_:
                    # moving on along the way: start lies ahead of the end's heading, or no heading
                    h=e['heading']
                    if h is None or m.km(e['lastfix'],s['firstpos'])<5 or m.angle(m.bearing(e['lastfix'],s['firstpos']),h)<=60:
                        n+=1; break
        print(f'   ends followed by a start within {km_} km and {mins} min, ahead on its way: {n}')
