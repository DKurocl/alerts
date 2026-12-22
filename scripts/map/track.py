import os
import json,glob,sys,datetime
d=sys.argv[1]; ids=sys.argv[2:]
for f in sorted(glob.glob(d+'/snap-*.json')):
    s=json.load(open(f)); t=s['t']
    for x in s['fused']['targets']:
        if x['id'] in ids:
            hm=lambda v: datetime.datetime.fromtimestamp(v/1000,datetime.UTC).strftime('%H:%M:%S')
            print(hm(t)[:5], x['id'], x['type'], (x['lat'],x['lon']), x.get('place'), 'h',x.get('heading'), 'to',(x.get('to') or {}).get('name'), 'est',x.get('est'), 'upd',hm(x['updated']), len(x['sources']), [ (round(p[0],2),round(p[1],2),hm(p[2])) for p in x['trail']][-3:])
