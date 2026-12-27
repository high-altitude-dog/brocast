#!/usr/bin/env python3
"""Does a phone's boot clock slip against its hardware counter while the phone sleeps? Silent; nothing is installed.

Why: the Pixel's satellite time runs ahead by about 0.69 ms for every hour the phone has been on (47 runs, Nov and Dec 2026), and a restart
puts it right. The chip's stamps seem to come from the hardware counter, which runs on through sleep; Android's boot clock adds up the sleep
by itself. Awake, the two keep the same pace to 0.001 ppm. This tool reads both, before and after a sleep, and says how far they moved apart.

  python3 measure/sleep_clock.py            every phone on USB: read, and compare with the last reading of the same start
  python3 measure/sleep_clock.py SERIAL ...

Read once, unplug the phone with its screen off for 5 minutes or more (USB keeps a phone awake), plug it in, read again.
A 300-byte arm64 program is put in /data/local/tmp, run and removed. Readings go to measure/sleep-clock.csv, which git ignores.
"""
import concurrent.futures as cf, csv, datetime, os, struct, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__)); LOG = os.path.join(HERE, "sleep-clock.csv"); AT = "/data/local/tmp/brocast-clk"
COLS = ["when", "serial", "model", "start_utc", "boot_ns", "boot_minus_counter_ns", "mono_minus_counter_ns", "asleep_s", "good_to_ns"]
SAMPLES, SIZE = 400, 112


def program():
    """400 times: the counter's rate, then boot, raw, monotonic and wall clock, each between two looks at the counter; to stdout."""
    code = []; e = code.append
    def movz(r, v): e(0xD2800000 | (v << 5) | r)
    def counter(off): e(0xD5033FDF); e(0xD53BE049); e(0xF9000000 | ((off // 8) << 10) | (31 << 5) | 9)
    def clock(i, off): movz(8, 113); movz(0, i); e(0x91000001 | (off << 10) | (31 << 5)); e(0xD4000001)
    e(0xD10003FF | (256 << 10)); movz(20, SAMPLES); loop = len(code)
    e(0xD53BE009); e(0xF9000000 | (31 << 5) | 9); off = 8
    for c in (7, 4, 1, 0): counter(off); clock(c, off + 8); off += 24
    counter(off); movz(8, 64); movz(0, 1); e(0x91000001 | (31 << 5)); movz(2, SIZE); e(0xD4000001)
    e(0xF1000400 | (20 << 5) | 20); e(0x54000001 | (((loop - len(code)) & 0x7FFFF) << 5)); movz(8, 93); movz(0, 0); e(0xD4000001)
    body = b"".join(struct.pack("<I", x) for x in code); base, head = 0x400000, 120; n = head + len(body)
    return (b"\x7fELF\x02\x01\x01" + bytes(9) + struct.pack("<HHIQQQIHHHHHH", 2, 183, 1, base + head, 64, 0, 0, 64, 56, 1, 0, 0, 0)
            + struct.pack("<IIQQQQQQ", 1, 5, 0, base, base, n, n, 0x10000) + body)


def adb(serial, *a, **k): return subprocess.run(["adb", "-s", serial, *a], capture_output=True, timeout=20, **k).stdout


def read(serial, exe):
    adb(serial, "push", exe, AT); adb(serial, "shell", "chmod", "755", AT)
    try: raw = adb(serial, "exec-out", AT)
    finally: adb(serial, "shell", "rm", "-f", AT)
    if len(raw) < SIZE * 100: raise RuntimeError(f"EARLY-FAIL: {serial}: the phone gave {len(raw)} bytes")
    seen = {}
    for i in range(0, len(raw) - SIZE + 1, SIZE):
        w = struct.unpack("<14Q", raw[i:i + SIZE])
        for k, name in enumerate(("boot", "raw", "mono", "wall")):
            c0, s, ns, c1 = w[1 + 3 * k:5 + 3 * k]; t = s * 10**9 + ns
            seen.setdefault(name, []).append((c1 - c0, t - (c0 + c1) * 5 * 10**8 // w[0], t))
    best = {k: sorted(v)[:40] for k, v in seen.items()}; mid = {k: sorted(x[1] for x in v)[20] for k, v in best.items()}
    boot = best["boot"][0][2]; start = datetime.datetime.fromtimestamp(round((mid["wall"] - mid["boot"]) / 1e9), datetime.timezone.utc)
    return dict(zip(COLS, [datetime.datetime.now().isoformat(" ", "seconds"), serial, adb(serial, "shell", "getprop", "ro.product.model").decode().strip(), start.isoformat(" "),
                           boot, mid["boot"], mid["mono"], round((mid["boot"] - mid["mono"]) / 1e9, 3), round(best["boot"][20][0] * 1e9 / w[0])]))


def main():
    serials = sys.argv[1:] or [l.split()[0] for l in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()[1:] if l.endswith("device")]
    if not serials: sys.exit("EARLY-FAIL: no phone on USB")
    old = list(csv.DictReader(open(LOG))) if os.path.exists(LOG) else []
    with tempfile.NamedTemporaryFile() as f, cf.ThreadPoolExecutor() as pool:
        f.write(program()); f.flush(); rows = list(pool.map(lambda s: read(s, f.name), serials))
    for r in rows:
        print(f"{r['model']}: on for {r['boot_ns'] / 3.6e12:.2f} h, asleep for {r['asleep_s'] / 3600:.2f} h of it")
        # The same start: the wall clock may have been put right by a second or two since.
        same = [o for o in old if o["serial"] == r["serial"] and int(o["boot_ns"]) < r["boot_ns"] and abs((datetime.datetime.fromisoformat(o["start_utc"]) - datetime.datetime.fromisoformat(r["start_utc"])).total_seconds()) < 60]
        if not same: print("   first reading of this start"); continue
        o = same[-1]; slept = r["asleep_s"] - float(o["asleep_s"]); moved = r["boot_minus_counter_ns"] - int(o["boot_minus_counter_ns"]); passed = (r["boot_ns"] - int(o["boot_ns"])) / 1e9
        print(f"   since {o['when']}: {passed / 60:.1f} min, {slept / 60:.1f} of them asleep; the boot clock moved {moved / 1e3:+.1f} us against the counter (good to {r['good_to_ns'] / 1e3:.1f} us)"
              + (f" = {moved / 1e6 / (slept / 3600):+.3f} ms per hour asleep" if slept > 60 else ""))
    new = not os.path.exists(LOG)
    with open(LOG, "a", newline="") as f:
        w = csv.DictWriter(f, COLS)
        if new: w.writeheader()
        w.writerows(rows)


main()
