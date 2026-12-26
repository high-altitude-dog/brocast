#!/usr/bin/env python3
"""How far a phone's boot clock wanders, from the app's own logs (BL-127). Needs numpy. Reads only; writes nothing but its report.

    python3 measure/clock_drift.py [FOLDER ...]      default: ~/.cache/brocast-sat

FOLDER is searched for run-*-gps.csv and run-*-ntp.csv, each in a folder named after its phone. Runs of one phone whose UTC minus boot agrees to within
2 s are one boot, so a phone that slept between runs is measured across the sleep. For each phone it gives:
  1. the clock's rate in each run (ppm of UTC minus boot; positive: the boot clock runs slow), and how much it moves from run to run;
  2. how much the rate moves inside a run, by window length;
  3. replays: a hold started at every minute of the logs with five ways of guessing the rate, checked against every later GPS time of that boot.
  4. from the hold audit (holdaudit*.csv in FOLDER, `adb pull /sdcard/Android/data/org.beachsync.proto/files/holdaudit`): the rate against temperature, screen,
     charger and sleep (RATE rows, from the build after 26 Dec 2026), and how each guess at UTC did after a real hold (CHECK rows).
Only the chip's own time on real stamps counts as truth (gold, settled, within 1 ms of its run's line). Internet time is used for rates over 2 h or more.
"""
import collections, csv, glob, os, re, sys
import numpy as np

BACK_S = 3600.0
WIDE = 32
AGES = [(60, 120), (300, 600), (900, 1800), (1800, 3600), (3600, 7200), (7200, 14400), (14400, 43200)]


def fit(x, y, w=None):
    """Robust line: y at the mean x, the slope, the slope's standard error, and the residuals' rms."""
    keep = np.ones(len(x), bool)
    for _ in range(4):
        X, Y = x[keep], y[keep]
        W = np.ones(len(X)) if w is None else w[keep]
        mx, my = np.average(X, weights=W), np.average(Y, weights=W)
        sxx = np.sum(W * (X - mx) ** 2)
        s = np.sum(W * (X - mx) * (Y - my)) / sxx if sxx > 0 else 0.0
        res = y - (my + s * (x - mx))
        sd = 1.4826 * np.median(np.abs(res[keep] - np.median(res[keep]))) + 1e-9
        new = np.abs(res) < max(5 * sd, 1e-7)
        if new.sum() < 3 or (new == keep).all():
            break
        keep = new
    rms = np.sqrt(np.mean(res[keep] ** 2))
    return mx, my, s, rms / max(np.sqrt(np.sum((x[keep] - mx) ** 2)), 1e-9), rms, keep


def load(folders):
    best = {}
    for root in folders:
        for f in glob.glob(os.path.join(os.path.expanduser(root), '**', 'run-*-*.csv'), recursive=True):
            m = re.match(r'run-(\d+-\d+)-(gps|ntp)\.csv$', os.path.basename(f))
            if not m:
                continue
            k = (os.path.basename(os.path.dirname(f)), m[1], m[2])       # the same run may have been pulled more than once: the longest copy
            if k not in best or os.path.getsize(f) > os.path.getsize(best[k]):
                best[k] = f
    phones = collections.defaultdict(dict)
    for (phone, run, kind), f in best.items():
        rows = []
        with open(f, newline='') as h:
            for r in csv.DictReader(h):
                try:
                    b, o = int(r['boot_ns' if kind == 'gps' else 'boot_mid_ns']), int(r['utc_minus_boot_ns'])
                    if kind == 'gps':
                        if r['gold'] != 'true' or r.get('leap_from_chip') != 'true' or not 0 < float(r['bias_unc_ns'] or 0) < 1000:
                            continue
                        rows.append((b, o, 0.0))
                    else:
                        rows.append((b, o, float(r['bound_ns'])))
                except (ValueError, KeyError, TypeError):
                    continue
        if rows:
            phones[phone].setdefault(run, {})[kind] = rows
    return phones


def boots(runs):
    """Runs grouped by boot, each boot's times in seconds from its first row and offsets in seconds from its first offset, as floats that stay exact."""
    out = []
    for run in sorted(runs):
        o = (runs[run].get('gps') or runs[run]['ntp'])[-1][1]
        b = (runs[run].get('gps') or runs[run]['ntp'])[-1][0]
        if not out or abs(o - out[-1]['o']) > 2e9 or b < out[-1]['b']:
            out.append({'o': o, 'b': b, 'o0': o, 'runs': []})
        cur = out[-1]
        cur['o'], cur['b'] = o, b
        cur['runs'].append(run)
    for bt in out:
        for kind in ('gps', 'ntp'):
            parts = []
            for i, run in enumerate(bt['runs']):
                rows = runs[run].get(kind)
                if rows:
                    a = np.array([((b) / 1e9, (o - bt['o0']) / 1e9, e / 1e9, i) for b, o, e in rows])
                    if kind == 'gps' and len(a) >= 20:
                        _, _, _, _, _, keep = fit(a[:, 0], a[:, 1])
                        mid = np.median(a[keep, 1])
                        a = a[np.abs(a[:, 1] - mid) < 0.02]               # a rough first report, or a stamp step
                        if len(a) >= 20:
                            mx, my, s, _, rms, _ = fit(a[:, 0], a[:, 1])
                            a = a[np.abs(a[:, 1] - (my + s * (a[:, 0] - mx))) < 1e-3]
                    elif kind == 'gps':
                        continue
                    if len(a):
                        parts.append(a)
            bt[kind] = np.concatenate(parts) if parts else np.zeros((0, 4))
            if len(bt[kind]):
                bt[kind] = bt[kind][np.argsort(bt[kind][:, 0], kind='stable')]
    return out


def synthetic(a):
    """A chip that works its stamps out from its own time (moto): UTC minus boot never moves, so it says nothing of the clock."""
    d = np.abs(np.diff(a[:, 1]))
    return len(d) > 5 and np.median(d) < 2e-9


def replay(bt, learnt):
    """Holds started once a minute, tried against later GPS. Returns {way: {age bin: [error s]}}; `learnt` is the phone's rate from its other boots, or None."""
    g = bt['gps']
    out = collections.defaultdict(lambda: collections.defaultdict(list))
    if len(g) < 60:
        return out
    t, y = g[:, 0], g[:, 1]
    grid = np.arange(t[0] + 60, t[-1] - 60, 60.0)
    check = np.array([np.searchsorted(t, x) for x in np.arange(t[0], t[-1], 30.0)])
    check = np.unique(np.clip(check, 0, len(t) - 1))
    for s0 in grid:
        i = np.searchsorted(t, s0)
        a = max(0, np.searchsorted(t, s0 - 60))
        if i - a < 20 or t[i - 1] < s0 - 5:
            continue                                                       # GPS wasn't running just before
        mx, my, short, _, _, _ = fit(t[a:i], y[a:i])
        ways = {'rate 0': 0.0, 'last minute': short}
        l = max(0, np.searchsorted(t, s0 - 7200))
        if t[i - 1] - t[l] >= 900 and i - l >= 200:
            ways['long (15 min to 2 h)'] = fit(t[l:i:5], y[l:i:5])[2]
        ways['back to its own, 1 h'] = ways["the phone's own"] = learnt
        if learnt is None:
            del ways['back to its own, 1 h'], ways["the phone's own"]
        now = t[i - 1]
        here = my + short * (now - mx)
        for j in check[check >= i]:
            age = t[j] - now
            for k, (lo, hi) in enumerate(AGES):
                if lo <= age < hi:
                    for w, r in ways.items():
                        # The last one starts at the last minute's rate and goes back to the phone's own as a warm phone cools, by 1/e an hour.
                        moved = r * age + ((short - r) * BACK_S * (1 - np.exp(-age / BACK_S)) if w.startswith('back') else 0.0)
                        out[w][k].append((y[j] - here - moved, age))
    return out


def ntp_replay(bt):
    """Internet time held with nothing after it, by the app's rule until 26 Dec 2026 (NtpFitter: a line through 2 h of rounds, growing 0.02 ppm; it adds 5 ppm since), against later rounds and GPS of the boot:
    [(error, age, the bound it claimed, what the check itself may be out by)]."""
    n, out = bt['ntp'], []
    later = np.concatenate([n[:, :3], np.column_stack([bt['gps'][::30, :2], np.full(len(bt['gps'][::30]), 1e-6)])]) if len(bt['gps']) else n[:, :3]
    for i in range(4, len(n)):
        a = n[(n[:, 0] > n[i - 1, 0] - 7200) & (np.arange(len(n)) < i)]
        best = a[:, 2].min()
        a = a[a[:, 2] <= 1.5 * best + 1e-3]
        if len(a) < 4 or a[-1, 0] - a[0, 0] < 120:
            continue
        mx, my, s, se, rms, _ = fit(a[:, 0], a[:, 1])
        at, now = my + s * (a[-1, 0] - mx), a[-1, 0]
        bound0 = best + 2 * np.hypot(rms / np.sqrt(len(a)), se * (now - mx))
        for t, y, e in later[(later[:, 0] > now + 1800) & (later[:, 0] < now + 43200)]:
            out.append((y - at - s * (t - now), t - now, bound0 + (2 * se + 20e-9) * (t - now), e))
    return np.array(out).reshape(-1, 4)


def audit(folders):
    """The hold audit's rows by phone model: [(wall ms, type, {field: value})]."""
    files = {f for root in folders for f in glob.glob(os.path.join(os.path.expanduser(root), '**', 'holdaudit*.csv'), recursive=True)}
    rows = collections.defaultdict(set)
    for f in files:
        got, model = [], None
        with open(f) as h:
            for line in h:
                c = line.rstrip('\n').split(',', 4)
                if len(c) == 5 and c[0].isdigit():
                    got.append((int(c[0]), c[3], c[4]))
                    model = model or dict(kv.split('=', 1) for kv in c[4].split(';') if '=' in kv).get('model')
        rows[model or os.path.basename(os.path.dirname(os.path.dirname(f))) or f].update(got)
    return {m: [(w, t, dict(kv.split('=', 1) for kv in d.split(';') if '=' in kv)) for w, t, d in sorted(v)] for m, v in rows.items()}


def report_audit(model, rows):
    print(f'\n=== hold audit, {model}: {len(rows)} rows')
    num = lambda f, k: float(f[k]) if f.get(k) else np.nan
    rate = [f for _, t, f in rows if t == 'RATE']
    if len(rate) >= 3:
        ppm, c = np.array([num(f, 'ppm') for f in rate]), np.array([num(f, 'c') for f in rate])
        print(f'  rate: {len(rate)} readings, {ppm.min():+.2f} to {ppm.max():+.2f} ppm, mean {ppm.mean():+.2f}, sd {ppm.std():.2f}')
        ok = np.isfinite(c)
        if ok.sum() >= 6 and np.ptp(c[ok]) >= 3:
            k, at0 = np.polyfit(c[ok] - 25, ppm[ok], 1)
            left = ppm[ok] - (at0 + k * (c[ok] - 25))
            print(f'  against battery temperature, {c[ok].min():.0f} to {c[ok].max():.0f} \u00b0C: {k:+.3f} ppm per \u00b0C, {at0:+.2f} ppm at 25 \u00b0C; '
                  f'it explains {100 * (1 - left.var() / max(ppm[ok].var(), 1e-12)):.0f}% of the movement and leaves sd {left.std():.2f} ppm')
        else:
            left, ok = ppm - ppm.mean(), np.ones(len(ppm), bool)
            print('  too few temperatures yet to say (6 readings over 3 \u00b0C or more)')
        for key, words in (('screen', {'true': 'screen on', 'false': 'screen off'}), ('saver', {'true': 'battery saver', 'false': 'no battery saver'})):
            for v, w in words.items():
                m = np.array([f.get(key) == v for f in rate])[ok]
                if m.sum() >= 3:
                    print(f'  what temperature leaves, {w}: {left[m].mean():+.2f} ppm (n {m.sum()})')
        for w, m in (('on a charger', [num(f, 'plugged') > 0 for f in rate]), ('off it', [num(f, 'plugged') == 0 for f in rate]), ('slept in it', [num(f, 'slept_s') > 30 for f in rate])):
            m = np.array(m)[ok]
            if m.sum() >= 3:
                print(f'  what temperature leaves, {w}: {left[m].mean():+.2f} ppm (n {m.sum()})')
    checks = collections.defaultdict(list)
    for _, t, f in rows:
        if t == 'CHECK':
            for k, v in f.items():
                if k.startswith('p_') and v.count('|') == 2:
                    checks[k[2:]].append([float(x) if x else np.nan for x in v.split('|')])
    for name, v in checks.items():
        v = np.array(v)
        old = v[v[:, 2] >= 600] if np.isfinite(v[:, 2]).any() else v
        if len(old):
            line = f'  {name}, {len(old)} checks: error median {np.median(np.abs(old[:, 0])):.1f}, most {np.abs(old[:, 0]).max():.1f} ms'
            if np.isfinite(old[:, 2]).any():
                line += f'; {np.nanmedian(np.abs(old[:, 0]) / old[:, 2]) * 1e3:.1f} ppm of its age (median), age up to {np.nanmax(old[:, 2]) / 3600:.1f} h'
            if np.isfinite(old[:, 1]).any():
                line += f'; inside its own bound {np.mean(np.abs(old[:, 0]) <= old[:, 1]) * 100:.0f}%'
            print(line)


def main():
    folders = sys.argv[1:] or ['~/.cache/brocast-sat']
    phones = load(folders)
    audits = audit(folders)
    if not phones and not audits:
        sys.exit('EARLY-FAIL: logs: no run-*-gps.csv, run-*-ntp.csv or holdaudit*.csv found')
    for model, rows in audits.items():
        report_audit(model, rows)
    for phone in sorted(phones):
        bs = boots(phones[phone])
        print(f'\n=== {phone}: {len(phones[phone])} runs in {len(bs)} boots')
        rates = []                                                         # (boot, up h, ppm, se, what)
        flat = False
        for bi, bt in enumerate(bs):
            g = bt['gps']
            for i, run in enumerate(bt['runs']):
                a = g[g[:, 3] == i] if len(g) else g
                if len(a) >= 100 and a[-1, 0] - a[0, 0] >= 120:
                    if synthetic(a):
                        flat = True
                        continue
                    _, _, s, se, rms, _ = fit(a[:, 0], a[:, 1])
                    rates.append((bi, a[0, 0] / 3600, s * 1e6, se * 1e6, f'GPS {a[-1, 0] - a[0, 0]:5.0f} s, scatter {rms * 1e9:4.0f} ns', run))
            if len(g) and not flat and g[-1, 0] - g[0, 0] > 7200 and len(np.unique(g[:, 3])) > 1:
                a, b = g[g[:, 0] < g[0, 0] + 120], g[g[:, 0] > g[-1, 0] - 120]
                span = b[:, 0].mean() - a[:, 0].mean()
                rates.append((bi, a[0, 0] / 3600, (np.median(b[:, 1]) - np.median(a[:, 1])) / span * 1e6, 0.1 / span * 1e6 * 1e-3, f'GPS ends, {span / 3600:.1f} h with sleep between', ''))
            n = bt['ntp']
            if len(n) and n[-1, 0] - n[0, 0] > 7200:
                _, _, s, se, rms, _ = fit(n[:, 0], n[:, 1])
                rates.append((bi, n[0, 0] / 3600, s * 1e6, se * 1e6, f'internet {(n[-1, 0] - n[0, 0]) / 3600:.1f} h, scatter {rms * 1e3:.1f} ms', ''))
        if flat:
            print('  its GPS stamps are worked out from the chip\'s own time, so GPS says nothing of the boot clock; internet time only')
        for r in rates:
            print(f'  boot {r[0] + 1:2d}  up {r[1]:5.1f} h  {r[2]:+8.3f} ± {r[3]:.3f} ppm  {r[4]}  {r[5]}')
        held = np.concatenate([ntp_replay(bt) for bt in bs])
        for lo, hi in ((1800, 7200), (7200, 43200)):
            v = held[(held[:, 1] >= lo) & (held[:, 1] < hi)]
            if len(v) >= 10:
                e = np.abs(v[:, 0])
                print(f'  internet time held {lo / 3600:g} to {hi / 3600:g} h: error median {np.median(e) * 1e3:.1f}, 95% {np.percentile(e, 95) * 1e3:.1f}, most {e.max() * 1e3:.1f} ms; '
                      f'sure to be outside the old bound {np.mean(e > v[:, 2] + v[:, 3]) * 100:.0f}%, with the 5 ppm the app adds now {np.mean(e > v[:, 2] + v[:, 3] + 5e-6 * v[:, 1]) * 100:.0f}% (n {len(v)})')
        if flat:
            continue
        # How much the rate moves inside runs, by window.
        for win in (60, 300, 900):
            d = []
            for bt in bs:
                g = bt['gps']
                for i in np.unique(g[:, 3]) if len(g) else []:
                    a = g[g[:, 3] == i]
                    rs = []
                    for s0 in np.arange(a[0, 0], a[-1, 0] - win + 1, win):
                        k = a[(a[:, 0] >= s0) & (a[:, 0] < s0 + win)]
                        if len(k) >= win * 0.4:
                            rs.append(fit(k[:, 0], k[:, 1])[2] * 1e6)
                    d += list(np.diff(rs))
            if len(d) >= 3:
                d = np.abs(d)
                print(f'  rate, one {win} s window to the next: median change {np.median(d):.3f} ppm, 95% {np.percentile(d, 95):.3f}, most {d.max():.3f}  (n {len(d)})')
        # Replays, with the phone's rate learnt from its other boots only.
        by = collections.defaultdict(list)
        for r in rates:
            by[r[0]].append(r[2])
        total = collections.defaultdict(lambda: collections.defaultdict(list))
        for bi, bt in enumerate(bs):
            others = [np.median(v) for k, v in by.items() if k != bi]
            for w, bins in replay(bt, np.median(others) * 1e-6 if others else None).items():
                for k, e in bins.items():
                    total[w][k] += e
        if total:
            print('  hold error in ms by age, median / 95% / most (n); under it, the ppm a bound would need for 95% and for all:')
            print('    ' + ''.ljust(22) + ''.join(f'{lo // 60}-{hi // 60} min'.rjust(WIDE) for lo, hi in AGES))
            for w in total:
                line = need = ''
                for k in range(len(AGES)):
                    v = np.array(total[w].get(k, [])).reshape(-1, 2)
                    e = np.abs(v[:, 0]) * 1e3
                    line += (f'{np.median(e):.2f} / {np.percentile(e, 95):.2f} / {e.max():.2f} ({len(e)})' if len(e) >= 5 else '-').rjust(WIDE)
                    q = np.abs(v[:, 0]) / np.maximum(v[:, 1], 1) * 1e6
                    need += (f'{np.percentile(q, 95):.1f}, {q.max():.1f} ppm' if len(e) >= 5 else '').rjust(WIDE)
                print('    ' + w.ljust(22) + line)
                print('    ' + ''.ljust(22) + need)


if __name__ == '__main__':
    main()
