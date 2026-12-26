#!/usr/bin/env python3
"""all.json (dump.mjs) -> tides.bin for Tides.kt. Little-endian. See README.md for how, docs/tides-research.md for why."""
import json, re, struct, sys, unicodedata
TERMS = 'SA SSA MM MSF MF MTM MSQM 2Q1 SGM Q1 RHO O1 M1 P1 S1 K1 J1 OO1 3N2 EP2 2N2 MU2 N2 NU2 MA2 M2 MB2 LAM2 L2 T2 S2 R2 K2 S3 M3 2SM2 MK3 2MK3 MN4 M4 MS4 S4 M6 S6 M8 N4 2MS6 2MK5 2MO5 MKS2 SO3 MK4 MO3 SK3 2MN6 2SM6'.split()
SAME = {'LAMBDA2': 'LAM2', 'RHO1': 'RHO', 'Mm': 'MM', 'Mf': 'MF', 'eps2': 'EP2', 'mu2': 'MU2', 'nu2': 'NU2', 'lambda2': 'LAM2', 'rho1': 'RHO', 'sigma1': 'SGM', 'SIGMA1': 'SGM', 'Ssa': 'SSA', 'SA_KV': 'SA', 'M(KS)2': 'MKS2'}
SMALLEST = 0.002    # metres: a smaller term isn't kept
TIDELESS = 0.10     # metres: the five main terms together. Lakes and rivers have a daily ripple of a few cm that isn't a tide.
MAIN = ('M2', 'S2', 'N2', 'K1', 'O1')

def plain(s): return re.sub(r'[^a-z]', '', unicodedata.normalize('NFKD', s).encode('ascii', 'ignore').decode().lower())
def name(s):
    """Seven English stations carry each other's names (Brighton is called Teignmouth Pier). Where an id made of words shares none of them with the name, the id is right."""
    if not s['id'].startswith('ticon/'): return s['name']
    slug = s['id'].split('/')[1].split('-')[0]; words = [w for w in slug.split('_') if len(w) > 3 and w not in ('pier', 'harbour', 'bridge', 'river', 'port', 'navd88')]
    if not words or re.search(r'\d', slug) or any(plain(w)[:4] in plain(s['name']) for w in words): return s['name']
    renamed.append((s['id'], s['name'])); return slug.replace('_', ' ').title()

def level(s):
    """Mean water above the level that charts and tide tables count from, in metres. For Canada the source's zero is already that level (ten ports checked)."""
    d = s['datums']; msl = d.get('MSL'); reach = sum(h[1] for h in s['h'])
    v = None if msl is None else msl if s['cc'] == 'CA' else msl - d.get(s['cd'], d.get('LAT', 1e9))
    if v is None or not -0.05 <= v <= 1.3 * reach: guessed.append(s['id']); v = sum(h[1] for h in s['h'] if SAME.get(h[0], h[0]) in MAIN)
    return v

renamed, guessed = [], []
use = [s for s in json.load(open(sys.argv[1])) if s['com'] and s['h']]
own = {s['id']: s for s in use if s['type'] == 'reference' and sum(h[1] for h in s['h'] if h[0] in MAIN) >= TIDELESS}
use = list(own.values()) + [s for s in use if s['type'] != 'reference' and s['off']['reference'] in own]
at = {s['id']: i for i, s in enumerate(use)}; credits = sorted({s['credit'] for s in use})
def text(s, f): b = s.encode(); return struct.pack(f, len(b)) + b
rec, idx, lost = b'', b'', {}
for s in use:
    r = text(name(s)[:60], '<B') + (s['cc'] or '??').encode()[:2] + struct.pack('<B', credits.index(s['credit']))
    if s['id'] in own:
        terms = {}
        for n, a, g, _ in s['h']:
            n = SAME.get(n, n)
            if n in TERMS and n not in terms: terms[n] = (a, g)
            elif a > 0.03: lost[n] = lost.get(n, 0) + 1
        keep = [(TERMS.index(n), round(a * 1e4), round(g % 360 * 100) % 36000) for n, (a, g) in terms.items() if a >= SMALLEST]
        r += struct.pack('<BhB', 0, round(level(s) * 1000), len(keep)) + b''.join(struct.pack('<BHH', *k) for k in keep)
    else:
        o = s['off']; ratio = o['height']['type'] == 'ratio'
        r += struct.pack('<BHhhhh', 1 if ratio else 2, at[o['reference']], round(o['time']['high']), round(o['time']['low']), round(o['height']['high'] * 1000), round(o['height']['low'] * 1000))
    idx += struct.pack('<iii', round(s['lat'] * 1e5), round(s['lon'] * 1e5), len(rec)); rec += r
out = b'BTID' + struct.pack('<BBB', 1, len(TERMS), len(credits)) + b''.join(text(t, '<B') for t in TERMS) + b''.join(text(c, '<H') for c in credits) + struct.pack('<H', len(use)) + idx + rec
open(sys.argv[2], 'wb').write(out)
print(f'{len(use)} places, {len(own)} with their own constants, {len(out)//1024} KB, {len(credits)} credits')
print('renamed', renamed); print('level guessed', len(guessed), guessed[:6]); print('terms over 3 cm left out', lost)
