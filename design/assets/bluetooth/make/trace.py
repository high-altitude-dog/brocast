"""3D form -> pencil strokes. A stroke is (kind, pressure 0-1, points in 0..1). kind: 0 outline, 1 inner line, 2 hatching, 3 shadow."""
import numpy as np, subprocess, sys, math, struct
from scipy.ndimage import gaussian_filter, map_coordinates
from scipy.sparse import coo_matrix
from scipy.sparse.csgraph import connected_components
from skimage.measure import find_contours, approximate_polygon
N = 448; F = 96
NAMES = ["over-ear", "on-ear", "stem-buds", "round-buds", "hook-buds", "open-band", "neckband", "tube-speaker", "can-speaker", "box-speaker", "round-speaker", "big-speaker"]
L = np.array([-.52, .66, .54]); L /= np.linalg.norm(L)
FOOT = {7: (.62, .26, -.375), 8: (.36, .36, -.66), 9: (.70, .28, -.37), 10: (.42, .16, -.66), 11: (.46, .34, -.77), 15: (.86, .36, -.445), 16: (.95, .38, -.49)}   # half width, half depth, floor
import json, os
FIT = json.load(open('fit.json')) if os.path.exists('fit.json') else {'SC': [1.13, 1.13, 1, 1, 1, 1.03, 1.05, 1, 1, 1, .96, 1.14], 'CY': [-.02, -.05, -.10, 0, 0, 0, -.12, 0, 0, .04, .03, 0]}
SC, CY = FIT['SC'][:12] + [.98, .98, 1.22, 1.20, 1.28], FIT['CY'][:12] + [.0, .0, -.16, -.075, -.075]; EL = [.22, .22, .20, .22, .22, .42, .40, .30, .32, .30, .20, .26, .10, .10, .42, .24, .24]
idx = np.arange(N * N).reshape(N, N)


def regions(i, t):
    def pairs(a, b, ia, ib, ta, tb): k = (ia == ib) & (ia > 0) & (np.abs(ta - tb) < .055); return a[k], b[k]
    p = pairs(idx[:, :-1], idx[:, 1:], i[:, :-1], i[:, 1:], t[:, :-1], t[:, 1:]); q = pairs(idx[:-1], idx[1:], i[:-1], i[1:], t[:-1], t[1:])
    r, c = np.concatenate([p[0], q[0]]), np.concatenate([p[1], q[1]]); n, lab = connected_components(coo_matrix((np.ones(len(r), bool), (r, c)), (N * N, N * N)), False)
    lab = lab.reshape(N, N); lab = np.where(i > 0, lab + 1, 0); return lab


def outlines(i, t, lab):
    out = []; ids, cn = np.unique(lab[lab > 0], return_counts=True)
    for r, c in zip(ids, cn):
        if c < 26: continue
        ys, xs = np.where(lab == r); y0, y1, x0, x1 = max(ys.min() - 6, 0), min(ys.max() + 7, N), max(xs.min() - 6, 0), min(xs.max() + 7, N)
        m = gaussian_filter((lab[y0:y1, x0:x1] == r).astype(float), 1.05); gy, gx = np.gradient(m); me = i[ys[0], xs[0]]
        for ct in find_contours(m, .5):
            if len(ct) < 9: continue
            g = np.stack([map_coordinates(gy, ct.T, order=1), map_coordinates(gx, ct.T, order=1)], 1); g /= np.linalg.norm(g, axis=1, keepdims=True) + 1e-9
            o = np.rint(ct - g * 2.6).astype(int) + (y0, x0); n = np.rint(ct + g * 1.8).astype(int) + (y0, x0); o = np.clip(o, 0, N - 1); n = np.clip(n, 0, N - 1)
            li, ti, tn = lab[o[:, 0], o[:, 1]], t[o[:, 0], o[:, 1]], t[n[:, 0], n[:, 1]]; oi = i[o[:, 0], o[:, 1]]
            bg = li == 0; near = tn < ti - .03; touch = ~bg & (np.abs(tn - ti) <= .03) & (li != r) & (me > oi); st = np.where(bg, 1, np.where(near & ~bg & (li != r), 2, np.where(touch, 3, 0)))
            for k in range(1, len(st) - 1):       # one-pixel flickers
                if st[k] != st[k - 1] and st[k - 1] == st[k + 1]: st[k] = st[k - 1]
            closed = np.allclose(ct[0], ct[-1]); own = st > 0
            if closed and not own.all() and own.any(): s = int(np.argmin(own)); ct, st, own = np.roll(ct[:-1], -s, 0), np.roll(st[:-1], -s), np.roll(own[:-1], -s)
            k = 0
            while k < len(own):
                if not own[k]: k += 1; continue
                e = k
                while e < len(own) and own[e]: e += 1
                seg = ct[k:e] + (y0, x0); w = st[k:e]
                if np.linalg.norm(np.diff(seg, axis=0), axis=1).sum() > 9:
                    # split where the kind changes for a good stretch
                    pr = .95 if (w == 1).mean() > .5 else .8 if (w == 2).mean() > .4 else .5
                    out.append((0 if pr > .9 else 1, pr, smooth(seg, closed and own.all())))
                k = e
    return out


def smooth(s, closed):
    if closed: q = np.vstack([s[-8:-1], s, s[1:8]]); q = gaussian_filter(q, (1.6, 0)); s = q[7:-7]; s[-1] = s[0]
    elif len(s) > 8: e0, e1 = s[0].copy(), s[-1].copy(); s = gaussian_filter(s, (1.6, 0), mode="nearest"); s[0], s[-1] = e0, e1
    p = approximate_polygon(s, .42); o = [p[0]]
    for a, b in zip(p[:-1], p[1:]):
        d = np.linalg.norm(b - a); n = int(d // 24) + 1
        for j in range(1, n + 1): o.append(a + (b - a) * j / n)
    return np.array(o)[:, ::-1]


def hatch(i, n, lab, seed):
    lum = gaussian_filter(np.where(i > 0, n @ L, 0), 1.2) / np.maximum(gaussian_filter((i > 0).astype(float), 1.2), .2); inside = gaussian_filter((i > 0).astype(float), 1.5) > .93
    edge = np.zeros((N, N), bool); edge[:, 1:] |= lab[:, 1:] != lab[:, :-1]; edge[1:] |= lab[1:] != lab[:-1]
    out = []; an = math.radians(56); d = np.array([math.cos(an), -math.sin(an)]); q = np.array([math.sin(an), math.cos(an)]); C = N / 2
    def layer(gap, off, ok, pr, mn, br):
        for k in range(-int(N * .75 / gap), int(N * .75 / gap) + 1):
            rn = np.random.default_rng((k + 500) * 97 + seed * 7 + int(off * 10)); s = np.arange(-N * .72, N * .72, 1.5); c = (k * gap + off) + rn.uniform(-.7, .7); x = C + q[0] * c + d[0] * s; y = C + q[1] * c + d[1] * s
            xi, yi = np.rint(x).astype(int), np.rint(y).astype(int); v = (xi > 2) & (xi < N - 3) & (yi > 2) & (yi < N - 3); on = np.zeros(len(s), bool); on[v] = ok[yi[v], xi[v]]; j = 0
            while j < len(on):
                if not on[j]: j += 1; continue
                e = j
                while e < len(on) and on[e]: e += 1
                a, b = j, e - 1; j = e
                while b - a > mn / 1.5:
                    ln = min(b - a, int(rn.uniform(.75, 1.25) * br / 1.5)); z = a + ln; f0, f1 = rn.uniform(0, 2.2), rn.uniform(0, 2.6)
                    pa = np.array([x[a] + d[0] * f0, y[a] + d[1] * f0]); pb = np.array([x[z] - d[0] * f1, y[z] - d[1] * f1])
                    if np.hypot(*(pb - pa)) > mn: out.append((2, pr * rn.uniform(.8, 1.1), np.array([pa, (pa + pb) / 2 + q * rn.uniform(-.5, .5), pb]) if ln > 26 else np.array([pa, pb])))
                    a = z + int(rn.uniform(2, 4))
    ok = inside & ~edge; gr = i > 16
    layer(8.6, 0, ok & (lum < .47), .42, 6, 74); layer(8.6, 4.3, ok & (lum < .13), .5, 6, 60)
    layer(8.6, 4.3, ok & gr & (lum >= .13) & (lum < .72), .26, 6, 46)
    return out


def shadow(s, f, i):
    if s not in FOOT: return []
    a, b, fl = FOOT[s]; th = 2 * math.pi * f / F; el = EL[s]; o = []; ct, st = math.cos(th), math.sin(th)
    def proj(x, z): # camera-aligned ground point -> pixels
        y = fl - CY[s]; yy = math.cos(el) * y - math.sin(el) * z; zz = math.sin(el) * y + math.cos(el) * z; k = 5.2 / (5.2 - zz); return np.array([(x * k / SC[s] + 1) / 2 * N, (1 - yy * k / SC[s]) / 2 * N])
    dep = math.hypot(a * st, b * ct) * 1.12
    for j in range(9):
        z = dep * (1 - 2 * (j + .5) / 9); A = (ct / a) ** 2 + (st / b) ** 2; B = 2 * z * ct * st * (1 / b ** 2 - 1 / a ** 2) * -1; Cc = z * z * ((st / a) ** 2 + (ct / b) ** 2) - 1.26; D = B * B - 4 * A * Cc
        if D <= 0: continue
        x0, x1 = (-B - math.sqrt(D)) / (2 * A), (-B + math.sqrt(D)) / (2 * A); rn = np.random.default_rng(j + 5); x1 += .20 + rn.uniform(0, .10); x0 += .10; pts = np.array([proj(x, z) for x in np.linspace(x0, x1, 80)]); xi = np.clip(np.rint(pts).astype(int), 0, N - 1); on = gaussian_filter((i > 0).astype(float), 1.5)[xi[:, 1], xi[:, 0]] < .1; k = 0
        while k < 80:
            if not on[k]: k += 1; continue
            e = k
            while e < 80 and on[e]: e += 1
            if e - k > 5: o.append((3, .42, np.array([pts[k], pts[e - 1]])))
            k = e
    return o


def frames(s, fs=None):
    fs = list(range(F)) if fs is None else fs; out = []
    for f in fs:
        subprocess.run(["./shapes", str(s), str(f), str(f + 1) if False else str(F), str(N), f"fr/{s}.bin", str(F), str(SC[s]), str(CY[s])], check=True); b = np.fromfile(f"fr/{s}.bin", "f4").reshape(N, N, 6); i = np.rint(b[..., 0]).astype(int); lab = regions(i, b[..., 1]); out.append(shadow(s, f, i) + hatch(i, b[..., 2:5], lab, s) + outlines(i, b[..., 1], lab))
    return out


def pack(fr):
    G = 4095; parts = []
    for st in fr:
        o = bytearray()
        for k, p, q in st:
            g = np.clip(np.rint(q / N * G), 0, G).astype(int); pt = [g[0]]
            for a, b in zip(g[:-1], g[1:]):
                n = max(1, math.ceil(np.abs(b - a).max() / 254)); pt += [np.rint(a + (b - a) * j / n).astype(int) for j in range(1, n + 1)]
            for c in range(0, max(1, len(pt) - 1), 250):
                q2 = pt[c:c + 251]; x, y = q2[0]; o += struct.pack("<BBHH", k << 6 | min(63, round(p * 63)), len(q2), x, y)
                for u in q2[1:]: dx, dy = int(round((u[0] - x) / 2)), int(round((u[1] - y) / 2)); o += struct.pack("bb", max(-127, min(127, dx)), max(-127, min(127, dy))); x += dx * 2; y += dy * 2
        parts.append(bytes(o))
    head = b"BPD1" + struct.pack("<HH", len(fr), G + 1); off = len(head) + 4 * (len(fr) + 1); tab = b""
    for p in parts: tab += struct.pack("<I", off); off += len(p)
    return head + tab + struct.pack("<I", off) + b"".join(parts)
