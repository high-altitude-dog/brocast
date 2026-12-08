#!/usr/bin/env python3
"""The bass preset test: every Woofer preset in turn on the Galaxy, recorded by the Pixel's microphone. Background: docs/bass-analysis.md.

    python3 measure/bass_presets.py --volume 11              # run only after Go: 10 s countdown, then 15 s per preset
    python3 measure/bass_presets.py --volume 11 --ab         # adds the classic chain as an A/B reference (it is also the first preset)
    python3 measure/bass_presets.py --presets small@14,lim6,hp80h50@10 --seconds 12   # round 2: named configs (CONFIGS), each at its own volume
    python3 measure/bass_presets.py --presets lowmid_off,lowmid_mod,lowmid_strong       # round 3: the low-mid / rumble band
    python3 measure/bass_presets.py --check                  # silent: phones, volume, the Galaxy's run and output, nothing else

Before: the Galaxy is playing (any set) through its speaker on Bluetooth or a cable; the Pixel lies next to the speaker, its app
installed (same build) but not playing. The script makes the Galaxy silent (media volume 0, read back) before the countdown, switches
the Galaxy to Woofer and each preset with an adb broadcast (BassTestReceiver, adb only), raises the volume to --volume for the presets,
has the Pixel record 15 s for each (MicCapture: a WAV in the app's files, pulled over USB, deleted from the phone), sets the volume back
to 0 straight after (also on error or Ctrl-C), and puts the Galaxy's own bass settings back. Total sound is capped at 3 minutes and
the script at 4. Results go to measure/bass-presets.csv; the WAVs (about 1.4 MB each) are deleted after analysis unless --keep.

Per preset: A-weighted level, C minus A (how bass-heavy it is heard), the share below 120 Hz, the crest factor, and a distortion
figure: energy at 300-3000 Hz against 30-200 Hz. The Woofer chain sends almost nothing above 300 Hz, so most of what the microphone
hears there is the speaker distorting (or the room's noise, which the 1 s before the sound measures).
"""
import argparse
import csv
import math
import os
import re
import shlex
import signal
import subprocess
import sys
import time
import wave

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
WORK = os.path.expanduser("~/.cache/brocast-bass")
RESULTS = os.path.join(HERE, "bass-presets-r4.csv")
PACKAGE = "org.beachsync.proto"
FILES = f"/sdcard/Android/data/{PACKAGE}/files"
RECEIVER = f"{PACKAGE}/.BassTestReceiver"
RATE = 48000
PRESETS = ["classic", "small", "woofer", "loudsafe", "warm"]
MAX_SOUND_S = 180
HARD_LIMIT_S = 240

# Round 2 (clipping): custom chains sent as WooferParams.encode() strings. All at a 120 Hz LR4 crossover, flat EQ, level 0, no
# loudness contour, so only the named variable changes: limiter ceiling (headroom) and knee, subsonic high-pass, harmonic bass, protection.
BASE = dict(xo=120, lvl=0, flip="false", lps=24, hp=0, hps=24, eq="100:0.0:0.707;50:0.0:1.0;80:0.0:1.0;120:0.0:1.0",
            loud=0, prot=0, harm=0, ceil=-3.0, knee=6.0, byp="false", guard="true",
            lm="false", lml=-3, lmlo=120, lmhi=400, lms=24, lmp=0, lma="true", lmab="false")
# Round 3 (low-mid / rumble, 6 Dec 2026): the Small speaker chain with the 120-400 Hz band off, modest, and strong.
SMALL = dict(hp=65, harm=40, loud=6, prot=9, eq="100:0.0:0.707;80:3.0:1.0;50:0.0:1.0;120:0.0:1.0")
CONFIGS = {
    "lim3":     dict(ceil=-3.0, knee=6.0),
    "lim6":     dict(ceil=-6.0, knee=6.0),
    "lim9":     dict(ceil=-9.0, knee=9.0, hp=70),
    "hp60":     dict(ceil=-6.0, hp=60),
    "hp80":     dict(ceil=-6.0, hp=80),
    "hp80h50":  dict(ceil=-6.0, hp=80, harm=50),
    "hp80h100": dict(ceil=-6.0, hp=80, harm=100),
    "hp60p9":   dict(ceil=-6.0, hp=60, prot=9),
    "hp80h50p6": dict(ceil=-6.0, hp=80, harm=50, prot=6),
    "lowmid_off":    dict(SMALL, lm="false"),
    "lowmid_mod":    dict(SMALL, lm="true", lml=-3, lmlo=120, lmhi=400, lms=24, lmp=30),
    "lowmid_strong": dict(SMALL, lm="true", lml=3, lmlo=120, lmhi=450, lms=24, lmp=60),
    # Round 5 (6 Dec 2026): the app's new named presets (Woofer.kt TIGHT, RUMBLE, CLUB, NIGHT, SAFE_MAX), sent as full settings so
    # they also run on builds before them. Reasons: docs/bass-analysis.md "More presets". Suggested: --presets tight,rumble,club,safemax
    # at the overload volume, then night@6 for the quiet case.
    "tight":   dict(hp=60, prot=9, ceil=-3.0, knee=6.0, lm="false"),
    "rumble":  dict(hp=60, loud=3, prot=6, harm=20, ceil=-3.0, knee=6.0, lm="true", lml=-3, lmlo=120, lmhi=350, lms=24, lmp=30),
    "club":    dict(hp=50, eq="100:3.0:0.707;50:0.0:1.0;80:0.0:1.0;120:0.0:1.0", loud=9, prot=9, harm=30, ceil=-3.0, knee=6.0,
                    lm="true", lml=-2, lmlo=120, lmhi=300, lms=24, lmp=60),
    "night":   dict(hp=55, loud=12, prot=12, harm=50, ceil=-6.0, knee=6.0, lm="false"),
    "safemax": dict(lvl=-2, hp=80, prot=12, harm=50, ceil=-6.0, knee=8.0, lm="false"),
}


def encoded(name):
    d = {**BASE, **CONFIGS[name]}
    return "v=1," + ",".join(f"{k}={v}" for k, v in d.items()) + f",pre=R2 {name}"


def stats(serial):
    """The Woofer limiter's cumulative statistics (BassTestReceiver bassStats); resets its smallest gain."""
    m = re.search(r'data="([^"]*)"', adb(serial, "shell", "am", "broadcast", "-n", RECEIVER, "--ez", "bassStats", "true"))
    if not m or "=" not in m.group(1):
        return None
    return {k: float(v) for k, v in (kv.split("=") for kv in m.group(1).split())}


def ramp(serial, target):
    """Moves the media volume one step at a time (about 0.15 s a step), never jumping."""
    now = volume(serial) or 0
    step = 1 if target > now else -1
    for v in range(now + step, target + step, step) if target != now else []:
        set_volume(serial, v)
        time.sleep(0.15)
    return volume(serial)


def adb(serial, *args):
    return subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=True, timeout=20).stdout


def volume(serial):
    m = re.search(r"- STREAM_MUSIC:.*?streamVolume:(\d+)", adb(serial, "shell", "dumpsys", "audio"), re.S)
    return int(m.group(1)) if m else None


def set_volume(serial, v):
    adb(serial, "shell", "cmd", "media_session", "volume", "--stream", "3", "--set", str(v))
    return volume(serial)


def silence(serial):
    for _ in range(3):
        if set_volume(serial, 0) == 0:
            return True
        time.sleep(0.3)
    print(f"WARNING {serial}: volume did not read back 0, turn it down by hand", flush=True)
    return False


def send(serial, *extras):
    # adb shell joins its arguments into one shell line: quote them (the encoded settings hold ';' and spaces).
    adb(serial, "shell", "am", "broadcast", "-n", RECEIVER, *(shlex.quote(e) for e in extras))


def output(serial):
    d = adb(serial, "shell", "dumpsys", "audio")
    m = re.search(r"Devices: (\S+)\(", d[d.find("- STREAM_MUSIC:"):]) if "- STREAM_MUSIC:" in d else None
    return m.group(1) if m else "?"


def running(serial):
    return "isForeground=true" in adb(serial, "shell", "dumpsys", "activity", "services", PACKAGE)


def saved_bass(serial):
    xml = adb(serial, "shell", f"run-as {PACKAGE} cat shared_prefs/proto.xml 2>/dev/null")
    m = re.search(r'<string name="wooferEq">([^<]+)</string>', xml)
    return m.group(1) if m else None


def check(a):
    ok = True
    for s, role in ((a.galaxy, "Galaxy (bass)"), (a.pixel, "Pixel (microphone)")):
        if s not in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout:
            print(f"{role} {s}: not on adb"); ok = False; continue
        print(f"{role}: volume {volume(s)}, output {output(s)}, run {'playing' if running(s) else 'not running'}")
    if not running(a.galaxy):
        print("The Galaxy isn't playing: start the music on it first (it stays silent here until the countdown)."); ok = False
    if running(a.pixel):
        print("WARNING the Pixel is playing too: stop it, or its sound is in the recording.")
    if output(a.galaxy) in ("speaker", "?"):
        print("WARNING the Galaxy's output is its own speaker: connect the bass speaker first (Woofer needs it)."); ok = False
    return ok


def wav(path):
    with wave.open(path) as w:
        return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float64) / 32768


def energy(x, lo, hi):
    f = np.fft.rfftfreq(len(x), 1 / RATE)
    P = np.abs(np.fft.rfft(x * np.hanning(len(x)))) ** 2
    return P[(f >= lo) & (f < hi)].sum() + 1e-20


def weighted(x, kind):
    f = np.fft.rfftfreq(len(x), 1 / RATE)
    f2 = np.maximum(f, 1e-3) ** 2
    if kind == "A":
        g = 12194 ** 2 * f2 ** 2 / ((f2 + 20.6 ** 2) * np.sqrt((f2 + 107.7 ** 2) * (f2 + 737.9 ** 2)) * (f2 + 12194 ** 2)) * 10 ** (2.0 / 20)
    else:
        g = 12194 ** 2 * f2 / ((f2 + 20.6 ** 2) * (f2 + 12194 ** 2)) * 10 ** (0.06 / 20)
    return 10 * math.log10(np.sum((np.abs(np.fft.rfft(x)) * g) ** 2) / len(x) ** 2 * 2 + 1e-20)


def bassiest(x, span_s):
    """The span_s window with the most 30-120 Hz energy (0.5 s steps), so presets are compared on bass-heavy passages. Returns start s."""
    hop = RATE // 2
    frames = [energy(x[i:i + hop], 30, 120) for i in range(0, len(x) - hop + 1, hop)]
    k = int(span_s * 2)
    if len(frames) <= k:
        return 0.0
    sums = [sum(frames[i:i + k]) for i in range(len(frames) - k + 1)]
    return sums.index(max(sums)) * 0.5


def analyse(path, window_s=0):
    x = wav(path)
    x = x[int(0.5 * RATE):]                       # the preset's glide and the volume step
    full = round(10 * math.log10(energy(x, 300, 3000) / energy(x, 30, 200)), 1)
    w0 = 0.0
    if window_s:
        w0 = bassiest(x, window_s)
        x = x[int(w0 * RATE):int((w0 + window_s) * RATE)]
    rms = math.sqrt(np.mean(x ** 2)) + 1e-12
    return {
        "level_dba": round(weighted(x, "A") + 94, 1),   # dB re the mic's full scale + 94: relative only, not calibrated SPL
        "c_minus_a_db": round(weighted(x, "C") - weighted(x, "A"), 1),
        "below_120_pct": round(100 * energy(x, 20, 120) / energy(x, 20, 8000), 1),
        "crest_db": round(20 * math.log10(np.abs(x).max() / rms), 1),
        "distortion_db": round(10 * math.log10(energy(x, 300, 3000) / energy(x, 30, 200)), 1),
        "mic_clipped_pct": round(100 * float(np.mean(np.abs(x) > 0.98)), 3),
        "window_s": f"{w0 + 0.5:.1f}-{w0 + 0.5 + len(x) / RATE:.1f}",   # seconds into the recording
        "distortion_full_db": full,
        "distortion_ex_lowmid_db": round(10 * math.log10(energy(x, 400, 3000) / energy(x, 30, 120)), 1),
        "share_120_400_pct": round(100 * energy(x, 120, 400) / energy(x, 20, 8000), 1),
    }


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    p.add_argument("--galaxy", default="R5CX93ZA1TN")
    p.add_argument("--pixel", default="5A161FDCH00197")
    p.add_argument("--volume", type=int, help="the Galaxy's media volume while the presets play (Bluetooth: 0-15)")
    p.add_argument("--presets", default=",".join(PRESETS))
    p.add_argument("--ab", action="store_true", help="also each non-classic preset with the classic chain (A/B), straight after it")
    p.add_argument("--seconds", type=int, default=15)
    p.add_argument("--window", type=float, default=0, help="analyse only the bassiest N s of each take (0: the whole take)")
    p.add_argument("--label", default="")
    p.add_argument("--keep", action="store_true")
    p.add_argument("--check", action="store_true")
    a = p.parse_args()
    if not check(a) or a.check:
        return
    if a.volume is None:
        sys.exit("--volume is needed: the media volume for the test")
    takes = []
    for tok in a.presets.split(","):
        pr, _, vol = tok.partition("@")
        if pr not in PRESETS and pr not in CONFIGS:
            sys.exit(f"unknown preset or config: {pr}")
        takes.append((pr, False, int(vol) if vol else a.volume))
        if a.ab and pr != "classic":
            takes.append((pr, True, int(vol) if vol else a.volume))
    if any(v is None or not 0 <= v <= 15 for _, _, v in takes):
        sys.exit("each take needs a volume 0-15: --volume, or name@volume")
    sound = len(takes) * (a.seconds + 2.5)
    if sound > MAX_SOUND_S:
        sys.exit(f"{len(takes)} takes of {a.seconds} s is {sound:.0f} s of sound, over the {MAX_SOUND_S} s cap: fewer presets or --seconds")

    g, px = a.galaxy, a.pixel
    before = saved_bass(g)
    silence(g)
    silence(px)
    adb(px, "shell", "pm", "grant", PACKAGE, "android.permission.RECORD_AUDIO")
    adb(px, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb(px, "shell", "wm", "dismiss-keyguard")
    adb(px, "shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")   # Android only lets the app record while it is on screen
    send(g, "--es", "channel", "woofer")
    adb(px, "shell", f"rm -f {FILES}/mic-bass-*.wav")
    print(f"Silent and ready: {len(takes)} takes, {sound:.0f} s of sound at volumes {sorted({v for _, _, v in takes})}.", flush=True)

    def stop(*_):
        silence(g)
        sys.exit("stopped: Galaxy volume back to 0")
    signal.signal(signal.SIGALRM, stop)
    signal.signal(signal.SIGTERM, stop)
    signal.alarm(HARD_LIMIT_S)
    stamp = time.strftime("%Y%m%d-%H%M%S")
    names = []
    try:
        for left in range(10, 0, -1):
            print(left, flush=True)
            time.sleep(1)
        for i, (pr, ab, vol) in enumerate(takes):
            if pr in CONFIGS:
                send(g, "--es", "bassParams", encoded(pr), "--ez", "bassBypass", "true" if ab else "false")
            else:
                send(g, "--es", "bassPreset", pr, "--ez", "bassBypass", "true" if ab else "false")
            if ramp(g, vol) != vol:
                print("WARNING the volume did not read back as asked", flush=True)
            time.sleep(0.6)
            s0 = stats(g)
            name = f"bass-{stamp}-{i}-{pr}{'-ab' if ab else ''}"
            send(px, "--ei", "micMs", str(a.seconds * 1000), "--es", "micName", name)
            print(f"{pr}{' (classic chain, A/B)' if ab else ''} at volume {vol}: recording {a.seconds} s", flush=True)
            time.sleep(a.seconds + 0.6)
            s1 = stats(g)
            lim = None
            if s0 and s1 and s1["chunks"] > s0["chunks"]:
                n = s1["chunks"] - s0["chunks"]
                lim = {"limited_pct": round(100 * (s1["limited"] - s0["limited"]) / n, 1),
                       "gr_mean_db": round((s1["grDbSum"] - s0["grDbSum"]) / max(1, s1["limited"] - s0["limited"]), 2),
                       "gr_max_db": round(-20 * math.log10(max(s1["minGain"], 1e-6)), 2),
                       "clamp_samples": int(s1["clamps"] - s0["clamps"])}
            names.append((pr, ab, vol, name, lim))
    finally:
        silence(g)
        signal.alarm(0)
        if before:
            send(g, "--es", "bassParams", before)
        else:                                          # a release build: run-as can't read the prefs, so back to the default
            send(g, "--es", "bassPreset", "small", "--ez", "bassBypass", "false")
    print(f"Silent again (Galaxy volume {volume(g)}); the Galaxy's own bass settings are back.", flush=True)

    folder = os.path.join(WORK, stamp)
    os.makedirs(folder, exist_ok=True)
    rows = []
    for pr, ab, vol, name, lim in names:
        local = os.path.join(folder, name + ".wav")
        subprocess.run(["adb", "-s", px, "pull", f"{FILES}/mic-{name}.wav", local], capture_output=True)
        adb(px, "shell", f"rm -f {FILES}/mic-{name}.wav")
        if not os.path.exists(local):
            print(f"{pr}: no recording came back (RECORD_AUDIO granted? app on screen?)")
            continue
        r = {"time": time.strftime("%Y-%m-%d %H:%M:%S"), "label": a.label, "volume": vol, "preset": pr, "ab_classic": ab, **analyse(local, a.window),
             **(lim or {"limited_pct": "", "gr_mean_db": "", "gr_max_db": "", "clamp_samples": ""})}
        rows.append(r)
        if not a.keep:
            os.remove(local)
    if not rows:
        return
    print(f"{'preset':<18}{'vol':>4}{'dBA (rel)':>10}{'C-A':>7}{'<120Hz':>8}{'crest':>7}{'distortion':>12}{'lim%':>7}{'GRmean':>8}{'GRmax':>7}{'clamps':>8}{'window':>11}")
    for r in rows:
        print(f"{r['preset'] + (' A/B' if r['ab_classic'] else ''):<18}{r['volume']:>4}{r['level_dba']:>10}{r['c_minus_a_db']:>7}{r['below_120_pct']:>7}%{r['crest_db']:>7}{r['distortion_db']:>10} dB"
              f"  exLM {r['distortion_ex_lowmid_db']:>6} s120-400 {r['share_120_400_pct']:>5}%"
              f"{r['limited_pct']:>7}{r['gr_mean_db']:>8}{r['gr_max_db']:>7}{r['clamp_samples']:>8}{r['window_s']:>11}"
              + ("  MIC CLIPPED" if r["mic_clipped_pct"] > 0.01 else ""))
    print("Lower distortion is cleaner; higher C-A and <120Hz means more bass is heard. Levels are relative to this microphone only.")
    out = RESULTS
    if os.path.exists(out) and open(out).readline().strip() != ",".join(rows[0]):
        out = RESULTS.replace(".csv", "-r2.csv")      # round 2 adds the limiter columns
    fresh = not os.path.exists(out)
    with open(out, "a", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        if fresh:
            w.writeheader()
        w.writerows(rows)
    if not a.keep:
        try:
            os.rmdir(folder)
        except OSError:
            pass


if __name__ == "__main__":
    main()
