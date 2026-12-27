#!/usr/bin/env python3
"""How closely do two phones agree, on whatever clock they have? (BL-013, 26 Dec 2026)

    python3 measure/sync_proof.py --a SERIAL --b SERIAL --prepare      # silent: starts both phones' tick runs and waits for their clocks
    python3 measure/sync_proof.py --a SERIAL --b SERIAL                # 10 s countdown, then 4 s of ticks every 50 s, 6 times: about 5 minutes
    python3 measure/sync_proof.py --a SERIAL --b SERIAL --finish       # ends the runs and opens Brocast as usual
    python3 measure/sync_proof.py --self-test                          # the sums only, no phones

Unlike quicktest.py it works with the released app, changes no setting, and takes internet time as well as satellites: indoors that is what listeners have.
Each round falls after another reading of the clocks, so the spread over the rounds is what a listener would meet. Put the phones either side of the
centre of the laptop's screen, level, facing it; quiet room, volume about 70%. A positive gap means phone B is later, as in the rest of the repo.

A tick run doesn't use the speaker delays saved in Calibration. Give them with --delay-a and --delay-b (from the speaker test), and the result is also
shown as a listener would hear it. It can only tell the phones apart at raw gaps under 30 ms.

Stops early (EARLY-FAIL) if a phone isn't in tick mode or has no clock after 150 s, or if the first round hears fewer than 10 pairs of clicks.
"""
import argparse, csv, os, re, sys, tempfile, time
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import beachsync_measure as bm  # noqa: E402
import quicktest as q  # noqa: E402

LOG = os.path.join(q.HERE, "sync-proof.csv")
ENGINE = False   # --engine: start the Pears engine in a tick run too, so a phone set to Peer only on the test bench can borrow the time (BL-011)
MAX_ERR_MS, HALF_MS, MOST_MS = 60.0, 5.0, 15.0
MAX_HELD_MS = 3.0   # On internet time a phone is nearly always closing some gap after its last round, and a listener hears it, so it counts. A big one means it has only just started.


def fail(text):
    print("EARLY-FAIL:", text, flush=True)
    sys.exit(1)


def info(s):
    t = q.adb(s, "shell", f"cat {q.FILES}/{q.latest(s, 'info')}")
    m = re.search(r"headphone lag: ([-0-9.]+) ms", t)
    return dict(tick=(re.search(r"tick pattern ([AB])", t) or [None, None])[1], lag=float(m[1]) if m else 0.0, mode=(re.search(r"mode: (.*)", t) or ["", "?"])[1])


def fresh(s):
    age = q.adb(s, "shell", f"cd {q.FILES}; echo $(( $(date +%s) - $(stat -c %Y {q.latest(s, 'status')}) ))").strip()
    return age.lstrip("-").isdigit() and int(age) < 5


def start(s, role, name):
    if fresh(s) and info(s)["tick"] == role:
        return
    q.adb(s, "shell", "am", "force-stop", "org.beachsync.proto")
    q.adb(s, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
    q.adb(s, "shell", "wm", "dismiss-keyguard")
    q.adb(s, "shell", "am", "start", "-W", "-n", "org.beachsync.proto/.AdbStart", "--es", "tickPattern", role, *(["--es", "engine", "on"] if ENGINE else []))
    for i in range(12):
        q.adb(s, "shell", "uiautomator", "dump", "/sdcard/ui.xml")
        x = q.adb(s, "shell", "cat", "/sdcard/ui.xml")
        m = re.search(r'(?:text|content-desc)="START RUN[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x, re.I)
        if m:
            x0, y0, x1, y1 = map(int, m.groups())
            q.adb(s, "shell", "input", "tap", str((x0 + x1) // 2), str((y0 + y1) // 2))
            break
        if i % 3 == 2:
            q.adb(s, "shell", "input", "swipe", "540", "1700", "540", "900", "250")
        time.sleep(0.5)
    else:
        fail(f"{name}: no Start run button (is it locked?)")
    q.adb(s, "shell", "rm", "-f", "/sdcard/ui.xml")
    for _ in range(12):
        time.sleep(1)
        if fresh(s):
            break
    got = info(s)
    if got["tick"] != role:
        fail(f"{name}: the run is '{got['mode']}', not ticks: turn Stream off on the test bench")


def ready(d):
    return bool(d) and d["src"] in ("GPS", "NTP", "PEER") and d["err"] < MAX_ERR_MS and abs(d["held"]) < MAX_HELD_MS


def clocks(phones, wait_s=150):
    t0 = time.time()
    while True:
        now = [q.status(s) for s in phones]
        if all(ready(d) for d in now):
            return now
        if time.time() - t0 > wait_s:
            fail("no settled clock: " + "; ".join(q.describe(d) for d in now))
        time.sleep(2)


def one_round(phones, seconds, gain):
    with tempfile.TemporaryDirectory() as folder:
        wav = os.path.join(folder, "t.wav")
        total = int(np.ceil(seconds + 2 * q.LEAD_S))
        rec = q.subprocess.Popen(["arecord", "-q", "-f", "S16_LE", "-r", "48000", "-c", "2", "-d", str(total), wav])
        t0 = time.time()
        try:
            time.sleep(q.LEAD_S)
            q.sound(phones, int(seconds * 1000) + 1500)
            time.sleep(max(0.0, t0 + total - q.LEAD_S - time.time()))
        finally:
            q.sound(phones, 0)
        if rec.wait() != 0:
            fail("the laptop couldn't record")
        x = q.samples(wav)
    mics = [bm.pattern_gap(ch / 32768, 48000) for ch in x]
    heard = [m for m in mics if m]
    peaks = [np.abs(ch[int(t * 48000):int(t * 48000) + 240]).max() for ch, r in zip(x, mics) if r for t in r["times"]]
    level = int(np.median(peaks)) if peaks else int(np.abs(x).max())
    if not heard:
        return None, level
    return dict(gap=float(np.mean([m["gap_ms"] for m in heard])), scatter=max(m["scatter_ms"] for m in heard), clicks=sum(m["clicks"] for m in heard),
                apart=abs(heard[0]["gap_ms"] - heard[1]["gap_ms"]) if len(heard) == 2 else float("nan")), level


def summary(gaps, shift=0.0):
    """Sizes of the gaps once [shift] (the difference the saved speaker delays make) is taken off."""
    g = np.abs(np.array(gaps) - shift)
    half, most = float(np.median(g)), float(np.percentile(g, 95))
    return dict(half=half, most=most, spread=float(np.max(gaps) - np.min(gaps)), ok=half <= HALF_MS and most <= MOST_MS)


def self_test():
    a = summary([-14.8, -14.2, -15.0, -14.6], -14.7)
    assert a["ok"] and a["half"] < 0.4 and abs(a["spread"] - 0.8) < 1e-9
    assert not summary([-14.8, -14.2, -15.0, -14.6])["ok"], "without the delays the same phones fail"
    assert not summary([0, 0, 0, 0, 25.0])["ok"], "one bad round in five isn't hidden"
    assert ready(dict(src="NTP", err=25.0, held=0.0)) and not ready(dict(src="HOLD", err=25.0, held=0.0)) and ready(dict(src="NTP", err=25.0, held=0.9)) and not ready(dict(src="NTP", err=25.0, held=9.0))
    print("self-test passed")


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    p.add_argument("--a"); p.add_argument("--b")
    p.add_argument("--prepare", action="store_true"); p.add_argument("--finish", action="store_true"); p.add_argument("--self-test", action="store_true")
    p.add_argument("--rounds", type=int, default=6); p.add_argument("--every", type=float, default=50.0); p.add_argument("--seconds", type=int, default=4)
    p.add_argument("--delay-a", type=float); p.add_argument("--delay-b", type=float)
    p.add_argument("--engine", action="store_true")
    args = p.parse_args()
    global ENGINE
    ENGINE = args.engine
    if args.self_test:
        return self_test()
    phones = q.find_phones(args.a, args.b)
    if args.finish:
        for s in phones:
            q.adb(s, "shell", "am", "force-stop", "org.beachsync.proto")
            q.adb(s, "shell", "monkey", "-p", "org.beachsync.proto", "-c", "android.intent.category.LAUNCHER", "1")
        return print("Runs ended, Brocast open as usual on both phones.")
    names = [q.adb(s, "shell", "getprop", "ro.product.model").strip() for s in phones]
    for s, role, name in zip(phones, "AB", names):
        start(s, role, name)
    now = clocks(phones)
    lags = [info(s)["lag"] for s in phones]
    for n, d, lag in zip(names, now, lags):
        print(f"{n}: {d['src']} ±{d['err']:.1f} ms, lag set in this run {lag:g} ms", flush=True)
    if args.prepare:
        return print("Ready and silent.")
    shift = None if args.delay_a is None or args.delay_b is None else (args.delay_b - lags[1]) - (args.delay_a - lags[0])
    print(f"Ticks start at {time.strftime('%H:%M:%S', time.localtime(time.time() + q.COUNTDOWN_S))}", flush=True)
    time.sleep(q.COUNTDOWN_S)
    saved = {c: q.gain_now(c) for c in (q.CAPTURE, q.BOOST)}
    gain, gaps, rows = q.remembered_gain(), [], []
    try:
        q.set_gain(q.BOOST, 0)
        for i in range(args.rounds):
            t0 = time.time()
            q.set_gain(q.CAPTURE, gain)
            r, level = one_round(phones, args.seconds, gain)
            gain = q.remember_gain(gain, level)
            st = [q.status(s) for s in phones]
            if i == 0 and (r is None or r["clicks"] < 10):
                fail(f"heard {0 if r is None else r['clicks']} pairs of clicks (level {level}): check both volumes, or the raw gap is over 30 ms")
            if r:
                gaps.append(r["gap"])
                rows.append([time.strftime("%Y-%m-%d %H:%M:%S"), *names, f"{r['gap']:.3f}", "" if shift is None else f"{r['gap'] - shift:.3f}", f"{r['scatter']:.3f}", r["clicks"], f"{r['apart']:.2f}",
                             *[v for d in st for v in ((d["src"], f"{d['err']:.2f}", d["under"], f"{d['held']:.3f}") if d else ("", "", "", ""))]])
                print(f"round {i + 1}: raw {r['gap']:+.2f} ms" + ("" if shift is None else f", as heard {r['gap'] - shift:+.2f} ms") + f", {r['clicks']} pairs, microphones {r['apart']:.1f} ms apart, clocks " + " / ".join(q.describe(d).split(',')[0] + f", {d['held']:+.2f} ms still to close" for d in st if d), flush=True)
            else:
                print(f"EARLY-WARN: round {i + 1}: too few clicks heard", flush=True)
            if i + 1 < args.rounds:
                time.sleep(max(0.0, t0 + args.every - time.time()))
    finally:
        q.sound(phones, 0)
        for c, v in saved.items():
            if v is not None:
                q.set_gain(c, v)
        if rows:
            new = not os.path.exists(LOG)
            with open(LOG, "a", newline="") as f:
                w = csv.writer(f)
                if new:
                    w.writerow(["time", "phone_a", "phone_b", "raw_gap_ms", "heard_gap_ms", "scatter_ms", "pairs", "mics_apart_ms", "src_a", "err_a_ms", "underruns_a", "still_to_close_a_ms", "src_b", "err_b_ms", "underruns_b", "still_to_close_b_ms"])
                w.writerows(rows)
    s = summary(gaps, shift or 0.0)
    print(f"RESULT over {len(gaps)} rounds{'' if shift is not None else ' (raw, no speaker delays)'}: half within {s['half']:.2f} ms, 95 in 100 within {s['most']:.2f} ms, spread {s['spread']:.2f} ms: "
          + ("PASS" if s["ok"] else "FAIL") + f" (needs {HALF_MS:g} and {MOST_MS:g})")


if __name__ == "__main__":
    main()
