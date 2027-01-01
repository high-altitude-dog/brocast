#!/usr/bin/env python3
"""Packs the pencil drawings of hand-off 98 for the app: every view of each thing, since they turn in the app (user, 31 Dec 2026), and how each line moves on to the next view, so that they turn smoothly.

    python3 tools/pencils/pack.py          (after design/assets/bluetooth changes; needs numpy and gcc; a minute or two)

Writes android/app/src/main/assets/pencils.bin: "BPK2", u8 count, then for each: u8 length, name, u8 views, and for each view u32 length and its strokes as in a .bpd file. An outline or inner line
(kind 0 or 1) is followed by i8 dx, i8 dy for each of its points, in 2/4095 of the side: how far the turning takes it in one view. It comes from the depth of the same 3D form that was traced
(make/shapes.c). Hatching and shadow stay where they are on the paper.
Writes android/app/src/main/assets/pencil-rules.txt: which drawing a Bluetooth name gets, "drawing<TAB>pattern", first match wins.
"""
import concurrent.futures, json, math, os, pathlib, re, struct, subprocess, tempfile
import numpy as np
root = pathlib.Path(__file__).resolve().parents[2]
src = root / "design/assets/bluetooth"; out = root / "android/app/src/main/assets"
N, F, D, G = 448, 96, 5.2, 4095
NAMES = ["over-ear", "on-ear", "stem-buds", "round-buds", "hook-buds", "open-band", "neckband", "tube-speaker", "can-speaker", "box-speaker", "round-speaker", "big-speaker", "hold-cup", "hold-bud", "hold-speaker", "car", "pickup"]
# The camera of trace.py, read from it so that they can't drift apart.
fit = json.loads((src / "make/fit.json").read_text()); code = (src / "make/trace.py").read_text()
tail = re.search(r"FIT\['SC'\]\[:12\] \+ (\[[^\]]*\]), FIT\['CY'\]\[:12\] \+ (\[[^\]]*\]); EL = (\[[^\]]*\])", code)
num = lambda s: [float(x) for x in s.strip("[]").split(",")]
SC, CY, EL = fit["SC"][:12] + num(tail[1]), fit["CY"][:12] + num(tail[2]), num(tail[3])

def views(path):
    b = path.read_bytes(); assert b[:4] == b"BPD1", path
    n = struct.unpack_from("<H", b, 4)[0]; at = struct.unpack_from("<%dI" % (n + 1), b, 8)
    return [b[at[i]:at[i + 1]] for i in range(n)]

def strokes(x):
    """(kind, bytes, points) of each stroke."""
    o = 0
    while o < len(x):
        n = x[o + 1]; end = o + 6 + 2 * (n - 1); p = np.empty((n, 2)); p[0] = struct.unpack_from("<HH", x, o + 2)
        if n > 1: p[1:] = p[0] + np.cumsum(np.frombuffer(x, "i1", 2 * (n - 1), o + 6).reshape(-1, 2).astype(int) * 2, 0)
        yield x[o] >> 6, x[o:end], p; o = end

def turn(s, px, t, deg):
    """Where what's seen at pixel [px], at distance [t], is once the thing has turned by [deg]."""
    u = (2 * (px[:, 0] + .5) / N - 1) * SC[s]; w = -(2 * (px[:, 1] + .5) / N - 1) * SC[s]; r = np.stack([u, w, np.full(len(u), -D)], 1); r /= np.linalg.norm(r, axis=1, keepdims=True)
    x, y, z = (r * t[:, None]).T; z = z + D; e = EL[s]; a = math.radians(deg)
    y, z = math.cos(e) * y + math.sin(e) * z, -math.sin(e) * y + math.cos(e) * z
    x, z = math.cos(a) * x - math.sin(a) * z, math.sin(a) * x + math.cos(a) * z
    y, z = math.cos(e) * y - math.sin(e) * z, math.sin(e) * y + math.cos(e) * z
    k = D / (D - z) / SC[s]; return np.stack([(x * k + 1) / 2 * N - .5, (1 - y * k) / 2 * N - .5], 1)

def one(job):
    exe, tmp, name, f, x, turns = job; s = NAMES.index(name); t = None
    if turns:
        o = f"{tmp}/{name}-{f}.bin"; subprocess.run([exe, str(s), str(f), str(F), str(N), o, str(F), str(SC[s]), str(CY[s])], check=True)
        b = np.fromfile(o, "f4").reshape(N, N, 6); os.remove(o); t = np.where(b[..., 0] > .5, b[..., 1], np.inf)
        # A line belongs to the nearer of the two things it parts: the nearest within 3 px.
        q = np.pad(t, 3, constant_values=np.inf); t = np.min([q[3 + j:3 + j + N, 3 + i:3 + i + N] for j in range(-3, 4) for i in range(-3, 4)], 0)
    r = b""
    for kind, raw, p in strokes(x):
        r += raw
        if kind > 1: continue
        m = np.zeros(p.shape)
        if turns:
            px = p / G * N; i = np.clip(np.rint(px).astype(int), 0, N - 1); d = t[i[:, 1], i[:, 0]]; ok = np.isfinite(d)
            if ok.any():
                d = np.where(ok, d, np.median(d[ok])); m = (turn(s, px, d, 360 / F) - turn(s, px, d, -360 / F)) / 2 / N * G
        r += np.clip(np.rint(m / 2), -127, 127).astype("i1").tobytes()
    return r

if __name__ == "__main__":
    files = sorted(src.glob("*.bpd")); body = b"BPK2" + bytes([len(files)])
    with tempfile.TemporaryDirectory() as tmp, concurrent.futures.ProcessPoolExecutor() as pool:
        exe = f"{tmp}/shapes"; subprocess.run(["gcc", "-O3", "-ffast-math", "-o", exe, str(src / "make/shapes.c"), "-lm"], check=True)
        for f in files:
            v = views(f); name = f.stem; body += bytes([len(name)]) + name.encode() + bytes([len(v)])
            for x in pool.map(one, [(exe, tmp, name, i, x, len(v) > 2) for i, x in enumerate(v)]): body += struct.pack("<I", len(x)) + x
    (out / "pencils.bin").write_bytes(body)
    rules = json.loads((src / "devices.json").read_text())["rules"]
    (out / "pencil-rules.txt").write_text("".join(f"{r['drawing']}\t{r['match']}\n" for r in rules))
    print(len(files), "drawings,", len(body), "bytes;", len(rules), "rules")
