import os
import sys,glob,json,math,re,collections,datetime
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
import measure_targets as m
d=sys.argv[1]
snaps=[json.load(open(f)) for f in sorted(glob.glob(d+'/snap-*.json'))]
paths={}
for s in snaps:
    for it in m.relay_points(s.get('fused')):
        if (it['approaching'] and not it['trail']) or it['confidence']=='LOW': continue
        paths.setdefault(it['id'],[]).append((s['t'],it))
bad=[]
for k,seq in paths.items():
    for (t1,a),(t2,b) in zip(seq,seq[1:]):
        dd=m.km(a['last'],b['last']); mins=(t2-t1)/60000
        if dd>1:
            gap=max(mins,((b['fixAt'] or t2)-(a['fixAt'] or t1))/60000)
            if dd/gap*60>m.LIMIT_KMH.get(b['kind'],300): bad.append((k,t1,t2,'jump'))
        if m.km(a['pos'],b['pos'])>25: bad.append((k,t1,t2,'leap'))
# trace lines by track
tr=collections.defaultdict(list)
for l in open(d+'/trace.txt'):
    mm=re.search(r'-> (f\d+)',l)
    if mm: tr[mm.group(1)].append(l.strip())
    mj=re.search(r'join (f\d+) into (f\d+)',l)
    if mj: tr[mj.group(2)].append(l.strip())
cnt=collections.Counter(); ex={}
for k,t1,t2,kind in bad:
    lines=[l for l in tr[k] if t1-60000 <= datetime.datetime.fromisoformat(l.split()[0].replace('Z','+00:00')).timestamp()*1000 <= t2]
    # cause: lines in (t1,t2] by report time; the trace time is report time, processing may be later; use all lines processed between, approximate
    labs=[]
    for l in lines:
        if ' join ' in l: labs.append('join')
        elif ' new' in l: continue
        else:
            mm=re.search(r'cost \d+ (\S+)( wide)?',l); 
            if mm: labs.append(mm.group(1)+(' wide' if mm.group(2) else '')+(' late' if ' late' in l else ''))
    key=kind+': '+(','.join(sorted(set(labs))) or 'none')
    cnt[key]+=1; ex.setdefault(key,(k,t1))
for k,v in cnt.most_common(25): print(v,k,ex[k])
