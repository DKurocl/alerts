# Seconds from a post to the relay reading it, for every post after a channel's first page: python3 scripts/map/livedelay.py CORPUS.jsonl
import json,sys,collections
kinds={}
for l in open(__import__('os').path.join(__import__('os').path.dirname(__import__('os').path.abspath(__file__)),'../../relay/src/main/resources/monitor-channels.txt')):
    if l.startswith('#') or not l.strip(): continue
    f=l.split(); kinds[f[0]]=f[1]
seen=set(); d=collections.defaultdict(list); reads=0; first=set()
for l in open(sys.argv[1]):
    r=json.loads(l)
    if 'c' not in r: continue
    reads+=1; c=r['c']
    if c not in first: first.add(c); [seen.add(p[0]) for p in r['p']]; continue
    for p in r['p']:
        if p[0] in seen: continue
        seen.add(p[0]); d[kinds.get(c,'?')].append((r['t']-p[1])/1000)
def q(v,x): v=sorted(v); return v[int(len(v)*x)] if v else None
allv=[x for v in d.values() for x in v]
print('channel reads',reads,'| all new posts n',len(allv),'median',q(allv,.5),'p90',q(allv,.9))
for k,v in sorted(d.items()): print(' ',k,'n',len(v),'median',q(v,.5),'p90',q(v,.9))
