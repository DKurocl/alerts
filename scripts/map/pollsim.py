# Simulates read delays of the monitoring channels for a read pace, from the post times of a corpus: python3 scripts/map/pollsim.py CORPUS.jsonl
import json,sys,collections,random,bisect,heapq
kinds={}
for l in open(__import__('os').path.join(__import__('os').path.dirname(__import__('os').path.abspath(__file__)),'../../relay/src/main/resources/monitor-channels.txt')):
    if l.startswith('#') or not l.strip(): continue
    f=l.split(); kinds[f[0]]=f[1]
posts=collections.defaultdict(set)
for l in open(sys.argv[1]):
    r=json.loads(l)
    for p in r['p']: posts[r['c']].add(p[1]/1000)
posts={c:sorted(v) for c,v in posts.items() if c in kinds}
T0=min(min(v) for v in posts.values()); T1=max(max(v) for v in posts.values())
base={'OFFICIAL':15,'INTEL':15,'REGIONAL':40,'AGGREGATOR':60}
def sim(fn, seed=1):
    # event-driven across channels so a global 'activity' signal is available
    random.seed(seed); h=[]; seen={c:0 for c in posts}; last={c:-1e9 for c in posts}
    for c in posts: heapq.heappush(h,(T0+random.random()*base[kinds[c]],c))
    recent=collections.deque(); d=[]; first=[]; reads=0
    while h:
        t,c=heapq.heappop(h)
        if t>=T1: continue
        reads+=1; ts=posts[c]; j=bisect.bisect_right(ts,t)
        for k in range(seen[c],j):
            d.append(t-ts[k])
            if k==0 or ts[k]-ts[k-1]>=900: first.append(t-ts[k])
            recent.append(ts[k])
        if j>seen[c]: last[c]=ts[j-1]
        seen[c]=j
        while recent and recent[0]<t-600: recent.popleft()
        heapq.heappush(h,(t+fn(c,t,last[c],len(recent))+random.random()*2,c))
    d.sort(); first.sort()
    return reads,d[len(d)//2],d[int(len(d)*.9)],first[len(first)//2],first[int(len(first)*.9)]
fmt='reads %d | all posts median %.0f p90 %.0f | first after quiet median %.0f p90 %.0f'
print('fixed now      ',fmt%sim(lambda c,t,lp,n: base[kinds[c]]))
for hot,quiet,busyq,busyn in [(20,60,60,999),(20,90,40,30),(20,90,30,30),(20,120,40,30),(20,90,40,60),(15,90,40,40)]:
    def f(c,t,lp,n,hot=hot,quiet=quiet,busyq=busyq,busyn=busyn):
        if kinds[c] in('OFFICIAL','INTEL'): return 15
        if t-lp<900: return hot
        return busyq if n>=busyn else quiet
    print(f'hot {hot} quiet {quiet} busy-quiet {busyq} at {busyn} posts/10min',fmt%sim(f))
