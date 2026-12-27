#!/usr/bin/env python3
"""Internet minus satellites against the hours since the phone's start (docs/satellite-slide.md). Reads logs already copied from a phone; silent.
  python3 measure/satellite_slide.py FOLDER      a folder with run-*-gps.csv and run-*-ntp.csv
"""
import csv, glob, os, sys, math, statistics as st, bisect
def f(x):
    try: return float(x)
    except: return math.nan
def fit(p):   # robust line: median of the slopes between pairs far enough apart (Theil-Sen), on run medians
    s=[(b[1]-a[1])/(b[0]-a[0]) for i,a in enumerate(p) for b in p[i+1:] if abs(b[0]-a[0])>=1]
    if not s: return None
    m=st.median(s); c=st.median([y-m*x for x,y in p]); r=[y-(m*x+c) for x,y in p]; return m,c,st.median([abs(v) for v in r]),len(p)
if len(sys.argv)!=2 or not os.path.isdir(sys.argv[1]): sys.exit(__doc__)
ph=sys.argv[1].rstrip('/'); runs=[]
for g in sorted(glob.glob(ph+'/run-*-gps.csv')):
    n=g.replace('-gps.csv','-ntp.csv')
    if not os.path.exists(n): continue
    t=[];off=[]
    for r in csv.DictReader(open(g,errors='replace')):
        b=f(r.get('boot_ns'));o=f(r.get('utc_minus_boot_ns')); u=f(r.get('bias_unc_ns'))
        if math.isnan(b) or math.isnan(o) or u>1e6 or r.get('gold') not in('true','1'): continue
        t.append(b);off.append(o)
    if len(t)<5: continue
    v=[]
    for r in csv.DictReader(open(n,errors='replace')):
        b=f(r.get('boot_mid_ns'));o=f(r.get('utc_minus_boot_ns'));bd=f(r.get('bound_ns'))/1e6
        if math.isnan(b) or math.isnan(o) or bd>60: continue
        i=min(max(bisect.bisect_left(t,b),0),len(t)-1)
        if abs(t[i]-b)<120e9 and abs(o-off[i])<200e6: v.append((o-off[i])/1e6)
    if v: runs.append((round(st.median(off)/1e9/20), st.median(t)/3.6e12, st.median(v), os.path.basename(g)[4:19], len(v)))
if not runs: sys.exit('EARLY-FAIL: no run here has both satellites and internet time')
allp=[(r[1],r[2]) for r in runs]; a=fit(allp)
print(f"{os.path.basename(ph)}: {len(runs)} runs in {len({r[0] for r in runs})} starts, up to {max(p[0] for p in allp):.0f} h on")
if a: print(f"  all together: {a[1]:+.1f} ms at start, {a[0]:+.3f} ms per hour ({a[0]/3.6:+.3f} ppm), typical distance from the line {a[2]:.1f} ms")
for k in sorted({r[0] for r in runs}):
    p=[(r[1],r[2]) for r in runs if r[0]==k]; h=[x for x,_ in p]
    if max(h)-min(h)>=3 and (z:=fit(p)): print(f"  start before {[r[3] for r in runs if r[0]==k][0]}: {len(p):2d} runs, {min(h):5.1f} to {max(h):5.1f} h: {z[0]:+.3f} ms per hour, {z[1]:+.1f} at start")
for lo,hi in((0,1),(1,3),(3,6),(6,9),(9,12),(12,18),(18,26),(26,34),(34,60),(60,999)):
    y=[p[1] for p in allp if lo<=p[0]<hi]
    if y: print(f"  {lo:3d} to {hi:3d} h: {len(y):3d} runs, median {st.median(y):+6.1f} ms, from {min(y):+.1f} to {max(y):+.1f}")
