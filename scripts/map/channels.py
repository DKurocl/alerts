import os
import sys,glob,json,re,collections,datetime
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')); import measure_targets as m
d=sys.argv[1]
DR={'DRONE','JET_DRONE','RECON'}
# tracks info from snapshots (drawn drone tracks)
tr={}
paths={}
for f in sorted(glob.glob(d+'/snap-*.json')):
    t=int(f.split('-')[-1][:-5])
    for x in m.relay_points(json.load(open(f))['fused']):
        if not m.drawn_mark(x): continue
        paths.setdefault(x['id'],[]).append((t,x))
        if x['kind'] not in DR: continue
        r=tr.setdefault(x['id'],{'first':t,'pts':[]}); r['last']=t; r['pts'].append(x['last'])
# trace: channel contributions per track, creators
lines=collections.defaultdict(list); creator={}; feeds=collections.defaultdict(lambda: collections.Counter())
for l in open(d+'/trace.txt'):
    mm=re.match(r'(\S+) (\S+) +(\S*) (\S+) (.*?) -> (f\d+)( new)?',l)
    if not mm: continue
    at=datetime.datetime.fromisoformat(mm.group(1).replace('Z','+00:00')).timestamp()*1000
    ch=mm.group(2); tid=mm.group(6)
    lines[tid].append((at,ch,l))
    feeds[tid][ch]+=1
    if mm.group(7): creator[tid]=ch
# impossible jumps attributed to channels feeding the track in (t1-60s,t2]
jumpch=collections.Counter()
for k,seq in paths.items():
    for (t1,a),(t2,b) in zip(seq,seq[1:]):
        dd=m.km(a['last'],b['last'])
        if dd<=1: continue
        gap=max((t2-t1)/60000,((b['fixAt'] or t2)-(a['fixAt'] or t1))/60000)
        if dd/gap*60>m.LIMIT_KMH.get(b['kind'],300):
            chs={ch for at,ch,l in lines[k] if t1-60000<=at<=t2 and ' late' not in l}
            for ch in chs: jumpch[ch]+=1/len(chs)
st=collections.defaultdict(collections.Counter)
for k,v in tr.items():
    moved=max((m.km(v['pts'][0],p) for p in v['pts']),default=0)
    srcs=set(feeds[k])
    c=creator.get(k)
    if c: st[c]['created']+=1
    if c and moved<5 and len(srcs)==1: st[c]['created lone stationary']+=1
    if len(srcs)==1 and moved>=20: st[next(iter(srcs))]['sole useful']+=1
    for ch in srcs: st[ch]['in tracks']+=1
for ch,v in jumpch.items(): st[ch]['jumps']+=v
posts=collections.Counter()
for l in open(sys.argv[2]):
    o=json.loads(l); posts[o['c']]+=len(o['p'])
rows=[]
for ch in set(posts)|set(st):
    s=st[ch]; rows.append((ch,posts[ch],s['created'],s['in tracks'],round(s['jumps'],1),s['created lone stationary'],s['sole useful']))
json.dump(rows,open('/tmp/channel_rows.json','w'))
print('channel posts created in_tracks jumps lone_stationary sole_useful')
for r in sorted(rows,key=lambda r:-r[4])[:15]: print(*r)
print('--- most sole useful')
for r in sorted(rows,key=lambda r:-r[6])[:12]: print(*r)
