import os
import sys,glob,json,datetime,collections
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')); import measure_targets as m
d=sys.argv[1]
U=lambda *a: datetime.datetime(*a,tzinfo=datetime.UTC).timestamp()*1000
a,b=U(2026,12,19,16),U(2026,12,20,5,30)
DR={'DRONE','JET_DRONE','RECON'}
tr={}
for f in sorted(glob.glob(d+'/snap-*.json')):
    t=int(f.split('-')[-1][:-5])
    if not (a<=t<b): continue
    s=json.load(open(f))
    for x in s['fused']['targets']:
        it=m.relay_points({'targets':[x]})
        if not it: continue
        it=it[0]
        if x['type'] not in DR or not m.drawn_mark(it): continue
        r=tr.setdefault(x['id'],{'first':t,'srcs':set(),'oblasts':set(),'pts':[]})
        r['last']=t; r['srcs'].update(x['sources']); r['oblasts'].add(x.get('oblast')); r['pts'].append(it['last']); r['count']=max(r.get('count') or 0, x.get('count') or 0)
front={'22','28','12','23','16','19','4'}  # Kharkiv Donetsk Zaporizhzhia Kherson Luhansk Sumy? Dnipro uid 4?
c=collections.Counter()
for k,v in tr.items():
    life=(v['last']-v['first'])/60000
    single=len(v['srcs'])==1
    c['total']+=1
    if life<=3: c['lives<=3min']+=1
    if single: c['one source']+=1
    if single and life<=5: c['one source & <=5min']+=1
    moved=max((m.km(v['pts'][0],p) for p in v['pts']),default=0)
    if moved<5: c['never moved 5km']+=1
print(dict(c))
# stationary tracks: oblast and whether another drawn drone track was within 30 km at the same minute
snaps={}
for f in sorted(glob.glob(d+'/snap-*.json')):
    t=int(f.split('-')[-1][:-5])
    if a<=t<b: snaps[t]=[x for x in m.relay_points(json.load(open(f))['fused']) if x['kind'] in DR and m.drawn_mark(x)]
ob=collections.Counter(); near=0; stat=0; names=collections.Counter()
for k,v in tr.items():
    moved=max((m.km(v['pts'][0],p) for p in v['pts']),default=0)
    if moved>=5: continue
    stat+=1
    ob[tuple(sorted(o for o in v['oblasts'] if o))]+=1
    t=v['first']
    others=[x for x in snaps.get(t,[]) if x['id']!=k and m.km(x['last'],v['pts'][0])<=30]
    if others: near+=1
print('stationary',stat,'with another drone mark within 30 km at its start',near)
print(ob.most_common(12))
import re
trace=collections.defaultdict(list)
for l in open(d+'/trace.txt'):
    mm=re.search(r'-> (f\d+)',l)
    if mm: trace[mm.group(1)].append(l.strip()[:170])
shown=0
for k,v in tr.items():
    moved=max((m.km(v['pts'][0],p) for p in v['pts']),default=0)
    if moved>=5: continue
    others=[x for x in snaps.get(v['first'],[]) if x['id']!=k and m.km(x['last'],v['pts'][0])<=30]
    if not others or shown>=6: continue
    shown+=1
    o=others[0]
    print('==',k,'near',o['id'],round(m.km(o['last'],v['pts'][0])),'km', 'heading',o['heading'], 'pos',o['last'],'est',o['pos'])
    for l in trace[k][:3]: print('   ',l)
    print('   other last lines:'); [print('    ',l) for l in [x for x in trace[o['id']] if x[:19]<=datetime.datetime.fromtimestamp(v['first']/1000,datetime.UTC).strftime('%Y-%m-%dT%H:%M:%S')][-2:]]
