#!/usr/bin/env python3
"""BL-081: per-host and per-rule NTP-vs-GPS analysis. Usage: bl081_ntp_vs_gps.py [dir ...] (default ~/.cache/brocast-sat). Offline, read-only."""
import csv, glob, os, sys, statistics as st, collections
roots = sys.argv[1:] or [os.path.expanduser('~/.cache/brocast-sat')]
files = sorted(f for r in roots for f in glob.glob(r + '/**/ntp-vs-gps-*.csv', recursive=True))
rows = []
EXCLUDE = os.environ.get('EXCLUDE', 'moto_g32')   # moto: GPS err 10 ms, constant +555 ms bias = bad GPS fit, not NTP
files = [f for f in files if EXCLUDE not in f]
for f in files:
    dev = f.split('/')[-2]
    for r in csv.DictReader(open(f)):
        r['_rd'] = (f, r['round']); r['_dev'] = dev
        r['off'] = int(r['ntp_minus_gps_ns']) / 1e6; r['rtt'] = int(r['rtt_ns']) / 1e6
        rows.append(r)
print(len(files), 'files', len(rows), 'rows')
def q(v, p):
    v = sorted(v); k = (len(v) - 1) * p; lo = int(k); hi = min(lo + 1, len(v) - 1)
    return v[lo] + (v[hi] - v[lo]) * (k - lo)
def line(name, v, extra=''):
    if len(v) < 2: return
    print(f'{name:22s} n={len(v):3d} mean={st.mean(v):7.1f} med={st.median(v):7.1f} iqr={q(v,.75)-q(v,.25):6.1f} sd={st.stdev(v):6.1f} mae={st.mean(abs(x) for x in v):6.1f} {extra}')
by = collections.defaultdict(list)
for r in rows: by[r['host']].append(r)
print('\nPER HOST (ms, ntp-gps)')
for h, v in sorted(by.items(), key=lambda kv: st.median(x['rtt'] for x in kv[1])):
    line(h, [x['off'] for x in v], f"rtt_med={st.median(x['rtt'] for x in v):6.1f} fates={dict(collections.Counter(x['fate'] for x in v))}")
print('\nPER DEVICE')
for d in sorted({r['_dev'] for r in rows}): line(d, [r['off'] for r in rows if r['_dev'] == d])
# rule simulation per round (rounds with >=4 answers)
rounds = collections.defaultdict(list)
for r in rows: rounds[r['_rd']].append(r)
hostrtt = {h: st.median(x['rtt'] for x in v) for h, v in by.items()}
def iqr_mean(a):
    o = [x['off'] for x in a]
    if len(o) < 4: return st.mean(o)
    lo, hi = q(o, .25), q(o, .75); k = hi - lo
    kept = [x for x in o if lo - 1.5 * k <= x <= hi + 1.5 * k] or o
    return st.mean(kept)
rules = {
 'all mean': lambda a: st.mean(x['off'] for x in a),
 'all median': lambda a: st.median(x['off'] for x in a),
 'lowest RTT (round)': lambda a: min(a, key=lambda x: x['rtt'])['off'],
 'mean of 3 lowest RTT': lambda a: st.mean(x['off'] for x in sorted(a, key=lambda x: x['rtt'])[:3]),
 'median of 3 lowest RTT': lambda a: st.median(x['off'] for x in sorted(a, key=lambda x: x['rtt'])[:3]),
 'mean of 5 nearest hosts': lambda a: st.mean(x['off'] for x in sorted(a, key=lambda x: hostrtt[x['host']])[:5]),
 'IQR(1.5) then mean': iqr_mean,
 'RTT<150 + IQR + mean': lambda a: iqr_mean([x for x in a if x['rtt'] < 150] or a),
 'app KEPT mean': lambda a: st.mean(x['off'] for x in a if x['fate'] == 'KEPT'),
}
print('\nRULES per round (ms error vs GPS), rounds with >=4 answers')
rs = [a for a in rounds.values() if len(a) >= 4]
print(len(rs), 'rounds')
for n, f in rules.items():
    e = []
    for a in rs:
        try: e.append(f(a))
        except Exception: pass
    if len(e) > 1: print(f'{n:24s} n={len(e):3d} mean={st.mean(e):7.2f} sd={st.stdev(e):6.2f} mae={st.mean(abs(x) for x in e):6.2f} p90abs={q([abs(x) for x in e],.9):6.2f}')
c = [(r['rtt'], abs(r['off'])) for r in rows]
mx, my = st.mean(a for a, _ in c), st.mean(b for _, b in c)
print('\ncorr(rtt,|off|) =', round(sum((a-mx)*(b-my) for a, b in c) / (len(c)*st.pstdev([a for a,_ in c])*st.pstdev([b for _,b in c])), 2))

print('\nRTT bins: |off| ms')
for lo, hi in [(0,120),(120,200),(200,400),(400,1e9)]:
    v = [abs(r['off']) for r in rows if lo <= r['rtt'] < hi]
    if v: print(f'rtt {lo}-{hi:.0f} n={len(v):3d} med={st.median(v):6.1f} p90={q(v,.9):6.1f} max={max(v):6.1f}')
