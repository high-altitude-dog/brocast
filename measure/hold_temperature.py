#!/usr/bin/env python3
"""Does temperature and sleep explain how a phone's boot clock drifts over a long hold? Needs numpy. Reads only.

    python3 measure/hold_temperature.py [FOLDER]     default: the Moto's hold of 27 to 31 Dec 2026, in ~/.cache/brocast-sat

FOLDER is one phone in one boot: run-*-ntp.csv (the app's internet-time rounds); android-time-checks.txt (the "Network suggestion history" lines of
`adb shell dumpsys time_detector`, which Android forgets at a restart); temp-sleep.csv (boot_s,temp_c,asleep: battery temperature and the share of the
time asleep, every 5 minutes, from the hold audit's TEMP and SLEEP rows and `dumpsys batterystats --history`).
Model: ppm of UTC minus boot = a + b x (battery C - 25) + c x (share asleep). See docs/clock-drift.md, section 5.
"""
import csv, glob, os, re, sys
import numpy as np

D = os.path.expanduser(sys.argv[1] if len(sys.argv) > 1 else '~/.cache/brocast-sat/hold-20261231/moto_g32_2289')
APP_MS, ANDROID_MS = 0.7, 3.0      # scatter seen between neighbouring checks, used as weights

checks = [(int(a) / 1e3, (int(v) - int(a)) * 1_000_000, ANDROID_MS)
          for a, v in re.findall(r'\d@PT.*?mReferenceTimeMillis=(\d+), mValue=(\d+)', open(os.path.join(D, 'android-time-checks.txt')).read())]
for f in glob.glob(os.path.join(D, 'run-*-ntp.csv')):
    for r in csv.DictReader(open(f, newline='')):
        checks.append((int(r['boot_mid_ns']) / 1e9, int(r['utc_minus_boot_ns']), APP_MS))
ref = max(checks)[1]
checks = sorted(c for c in checks if abs(c[1] - ref) < 3e9)      # this boot only
t = np.array([c[0] for c in checks]); y = np.array([(c[1] - ref) / 1e6 for c in checks]); w = 1 / np.array([c[2] for c in checks])

g, temp, asleep = np.loadtxt(os.path.join(D, 'temp-sleep.csv'), delimiter=',', skiprows=1, unpack=True)
edge = np.append(g, g[-1] + np.median(np.diff(g)))
def total(v): return np.interp(t, edge, np.concatenate([[0], np.cumsum(v * np.diff(edge)) * 1e-3]))     # ppm x s -> ms
X = np.column_stack([np.ones(len(t)), total(np.ones(len(g))), total(temp - 25), total(asleep)])
def solve(ix, k=4): return np.linalg.lstsq(X[ix, :k] * w[ix, None], y[ix] * w[ix], rcond=None)[0]

every = np.arange(len(t))
i = int(np.argmax(np.diff(t[w == 1 / APP_MS]))); a0 = t[w == 1 / APP_MS][i]                             # the longest time without a round: the hold
before = every[t <= a0]; inside = every[(t > a0) & (w == 1 / ANDROID_MS)]; first = every[t > a0][w[t > a0] == 1 / APP_MS][0]
at0 = before[-1]
print(f'Hold: {(t[first] - a0) / 3600:.1f} h, battery {temp[g > a0].min():.0f} to {temp[g > a0].max():.0f} C; UTC minus boot moved {y[first] - y[at0]:+.0f} ms')
c = solve(every)
print(f'Model: {c[1]:+.2f} ppm awake at 25 C, {c[2]:+.3f} ppm per C, {c[3]:+.2f} ppm asleep')
print('\nLeft-out check (h into the hold), miss in ms')
for j in inside:
    k = solve(np.delete(every, j)); print(f'  {(t[j] - a0) / 3600:5.1f}   {y[j] - X[j] @ k:+6.1f}   (fit without it: {k[1]:+.2f}, {k[2]:+.3f}, {k[3]:+.2f})')
print('\nMiss at the end of the hold, ms, with each guess at the rate:')
own = solve(before, 2)[1]; tl = solve(before, 3)
move = y[first] - y[at0]; dx = X[first] - X[at0]
print(f'  none (what the app did)               {move:+.0f}\n  own rate from before it, {own:+.2f} ppm     {move - own * dx[1]:+.0f}')
print(f'  temperature, learnt before it         {move - dx[1:3] @ tl[1:]:+.0f}\n  temperature and sleep, whole log      {move - dx[1:] @ c[1:]:+.0f}  (not a forecast: it has seen the hold)')

train = before[t[before] < t[0] + 15 * 3600]; app = [j for j in before if w[j] == 1 / APP_MS]
own, tl = solve(train, 2)[1], solve(train, 3)
print('\nShort holds before it, learnt from the first 15 h: median / 95% miss, ms\n              none         own rate     temperature')
for lo, hi in [(.5, 2), (2, 6), (6, 12), (12, 28)]:
    e = []
    for p in app:
        for q in app:
            if lo <= (t[q] - t[p]) / 3600 < hi:
                d = X[q] - X[p]; m = y[q] - y[p]; e.append((abs(m), abs(m - own * d[1]), abs(m - d[1:3] @ tl[1:])))
    e = np.array(e); print(f'  {lo:>4}-{hi:<2} h  ' + '   '.join(f'{np.median(e[:, k]):4.1f} / {np.percentile(e[:, k], 95):4.1f}' for k in range(3)))
