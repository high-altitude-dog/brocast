#!/usr/bin/env python3
"""Satellite tests on every connected Android phone, over USB adb, silently.

    python3 measure/sat_session.py blackout                 # 3 to 10 min, phones stay on USB
    python3 measure/sat_session.py blackout --unplugged     # start, unplug, carry into the room, replug
    python3 measure/sat_session.py balcony                  # about 60-75 min, phones on USB with a view of the sky,
                                                            # ending with the transition below (--no-transition skips it)
    python3 measure/sat_session.py transition               # trusted GPS fix outdoors, then you carry phones + laptop
                                                            # into the shielded room when told (bell + desktop notice)
    python3 measure/sat_session.py collect DIR                           # later: restore settings, pull logs, analyse
    python3 measure/sat_session.py balcony --dry-run        # print the steps; no adb command is run

The app only writes GNSS logs during a run, so after a 10 s countdown the script taps START RUN on the test bench,
launched with a tick pattern (--es tickPattern A), and stops the run as soon as the phase ends. Media volume stays at 0
throughout: the logs need no sound, and the tick broadcast is never sent. --manual-start waits for you to tap START RUN
instead. It never installs, uninstalls or clears data. Test features are switched on (--ez testFeatures true), which the
app needs for ntp-vs-gps-*.csv. Volume, Wi-Fi, mobile data, location, stay-awake, Test features and the app's Use
satellites switch are put back on exit, Ctrl-C included. Volume is only restored once the app has been closed. Results
go outside the repo (~/.cache/brocast-sat/). USB adb only.

Every phase length is a maximum: a phase ends as soon as its result is settled (the logs are read over USB every 20 s).
One RESULT line is printed per phone per phase; -v shows every step.

BL-015 verdict: FAIL (at once) if a clock sample was fitted from a report with no or over-1-ms bias uncertainty. PASS
needs 3 min and 150 clock reports with full bias and no satellite in use, so the gate was really tried. Inconclusive if
there is too little data, if the room wasn't dark to satellites, or if samples were fitted with no satellite in use.

Transition (BL-015 after a good fix): each phone waits for a trusted GPS clock (30 samples with bias uncertainty
<= 1 ms, 4+ satellites, flowtime on GPS), then, once every phone is ready, you are told to move. Judged like blackout,
counted from when satellites drop under 4. The final summary adds a time-to-first-fix table (cold / assisted / warm-up /
hot), and the laptop clock against NPL at start and end. Precise location is granted by adb before every launch (a
one-time grant lapses when the app closes). Screen timeout is 30 min during the session and put back after.

Phones on mobile data: the launcher screen (which syncs the library) is only opened with the network off, and a bench
left on Stream mode is switched to Tick so nothing is streamed (set it back by hand).
"""
import argparse
import csv
import io
import json
import os
import re
import signal
import statistics
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET

# --- Names to adjust when the app changes --------------------------------------------------------------------------
LOGS = {                       # key: file-name suffix after "run-<stamp>-". Every file of a new run is pulled anyway.
    "diag": "gnss-diag.csv",
    "gps": "gps.csv",
    "ntp": "ntp.csv",
    "status": "status.csv",
    "events": "events.csv",
    "info": "info.txt",
    "guard": "gps-guard.csv",  # the app's BL-001/BL-006 guard (stamp step, restart, recovery), in builds that have it
    "ntpgps": "ntp-vs-gps-",   # BL-081 (Test features on): a file-name PREFIX, then <yyyyMMdd-HHmmss>.csv; not "run-"
}
SLIP_WORDS = r"clock link|suspect gps|slip"    # BL-001 detection lines in events.csv
GUARD_ROUTINE = {"start_gate", "fit_started", "leap_missing", "leap_back", "out_of_band"}    # guard rows that aren't a caught step
ASSIST_WORDS = r"satellite assistance requested"
START_VARIANTS = ("start run", "start", "run starten")    # BL-083: the label, matched whole first, then as the start of a merged node
UI = {"start": "START RUN", "stop": "STOP RUN", "sats": "Use satellites", "features": "Test features"}
COUNTDOWN_S = 10
HOLD_WORDS = r"\bHOLD(ING)?\b"

PKG = "org.beachsync.proto"
def app_version():
    """The version name in android/version.properties: what a phone with the latest build has."""
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "android", "version.properties"), encoding="utf-8") as f:
        return re.search(r"^name=(\S+)", f.read(), re.M).group(1)


EXPECTED_VERSION = os.environ.get("SAT_EXPECTED_VERSION") or app_version()    # BL-082: versionName every phone must have
EVIDENCE_TAGS = r"GnssLocationProvider|GnssHAL|LocationManagerService|BrocastGPS"
GNSS_DROP_S = 30                            # satellites in use and seen both 0 this long after a fix: 'GNSS dropped after a fix'
NO_SATS_ALERT_S = 60                       # BL-082: no satellite seen this long after launch is an ALERT
ACTIVITY = PKG + "/.MainActivity"
FILES = f"/sdcard/Android/data/{PKG}/files"
UIXML = "/data/local/tmp/brocast-sat-ui.xml"
WARM_JOB_ID = "7101"
EXPECTED = {"Pixel_10_Pro": "Pixel 10 Pro", "SM_A166B": "Galaxy A16", "moto_g32": "Moto g32"}
RESULTS_ROOT = os.path.expanduser("~/.cache/brocast-sat")
RETRY_S, RETRY_FOR_S = 30, 90
FILE_CAP, TOTAL_CAP = 20_000_000, 30_000_000      # per file, per phone: all three phones stay under 100 MB

# Phase lengths in seconds. All are maximums: a phase ends once its result is settled.
COLD_NONET_S = 420
COLD_ASSIST_S = 360
SLIP_TRIES, SLIP_OFF_S, SLIP_ON_S = 3, 45, 195
WARM_JOB_S, WARM_GAP_S, WARM_RUN_S = 90, 180, 240
OFFSET_S = 1200
BLACKOUT_S = 600

# When a phase counts as settled.
POLL_S = 20
BLACKOUT_MIN_S, GATE_REPORTS = 180, 150     # BL-015 PASS: this long, and this many zero-satellite reports with full bias
FIX_SETTLE_S = 60                           # tracking time after the first fix
SLIP_STABLE = 90                            # fitted samples without a move to call one off/on try clean
OFFSET_MIN_S, OFFSET_MIN_N = 300, 30        # NTP-vs-GPS: time and values
TRUST_N = 30                                # transition: trusted GPS samples (fit published, 4+ sats, bias unc <= 1 ms)
TRANSITION_FIX_S = 600                      # transition: most time to wait for a trusted GPS clock outdoors
SCREEN_OFF_MS = 1_800_000                   # screen timeout during the session, in case a phone leaves USB
FINE, COARSE = "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"
START_TYPE = {"cold-no-network": "cold", "cold-assisted": "cold+assist", "slip": "hot", "after-warm-up": "warm-up job",
              "ntp-gps-offset": "hot+net", "transition": "hot", "blackout": "as found"}
NTP_REF = ("ntp1.npl.co.uk", "ntp2.npl.co.uk", "ntp3.npl.co.uk")    # stratum 1, the app's own NTP servers

GROUP = {"active": set(), "ready": set(), "told": False}             # transition: move only when every phone is ready
GROUP_COND = threading.Condition()

VERBOSE = False
STOP = threading.Event()
DRY = False
AB_EXTRAS = ""      # --extras: ' --ez abNetAid true ...' on every launch
AB_RESET = ""       # the same keys set false, for the restore launch
BT_OFF = set()      # --bt-off: serials with Bluetooth off for the run
PHASES = None       # --phases: balcony phases to run (None: all)
PREFLIGHT_ONLY = False
PRINT_LOCK = threading.Lock()
BYTES_LOCK = threading.Lock()


class Abort(Exception):
    pass


class Gone(Exception):
    """The phone isn't answering."""


def say(who, text):
    with PRINT_LOCK:
        print(f"{time.strftime('%H:%M:%S')} {who:<13} {text}", flush=True)


def alert(who, text):
    say(who, "ALERT: " + text)
    if not DRY:
        sys.stderr.write("\a")


def early(who, text):
    """One grep-able line when a test can't start or stops before its results: the coordinator alerts the user at once."""
    say(who, "EARLY-FAIL: " + text)


def notify(text):
    """A message the user must see away from the screen: bell, desktop notice. No speech (phones and laptop stay silent)."""
    alert("laptop", text)
    if DRY:
        return
    sys.stderr.write("\a\a")
    try:
        subprocess.run(["notify-send", "-u", "critical", "Brocast satellite test", text], timeout=5, capture_output=True)
    except (OSError, subprocess.TimeoutExpired):
        pass


def laptop_ntp():
    """The laptop clock against NPL (stratum 1): per server the lowest-delay of 4 SNTP samples, values outside the IQR
    dropped, then the mean. Plus timesyncd's own offset. Returns a short text."""
    import socket
    import struct
    best = []
    for host in NTP_REF:
        samples = []
        for _ in range(4):
            try:
                with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
                    s.settimeout(2)
                    t1 = time.time()
                    s.sendto(b"\x23" + 47 * b"\0", (host, 123))
                    data = s.recv(48)
                    t4 = time.time()
                ts = lambda i: struct.unpack("!I", data[i:i + 4])[0] - 2208988800 + struct.unpack("!I", data[i + 4:i + 8])[0] / 2**32
                t2, t3 = ts(32), ts(40)
                samples.append((t4 - t1 - (t3 - t2), ((t2 - t1) + (t3 - t4)) / 2))
            except (OSError, struct.error):
                pass
            time.sleep(0.3)
        if samples:
            best.append(min(samples))
    text = "no NPL reply"
    if best:
        offs = sorted(o for _, o in best)
        if len(offs) >= 4:
            q1, q3 = offs[len(offs) // 4], offs[(3 * len(offs)) // 4]
            offs = [o for o in offs if q1 - 1.5 * (q3 - q1) <= o <= q3 + 1.5 * (q3 - q1)] or offs
        text = (f"NPL minus laptop {statistics.mean(offs) * 1e3:+.2f} ms ({len(best)} servers, "
                f"best delay {min(d for d, _ in best) * 1e3:.0f} ms)")
    try:
        m = re.search(r"Offset:\s*(\S+)", subprocess.run(["timedatectl", "timesync-status"], capture_output=True,
                                                         text=True, timeout=5).stdout)
        if m:
            text += f"; timesyncd offset {m.group(1)}"
    except (OSError, subprocess.TimeoutExpired):
        pass
    return text


def devices():
    """serial -> (state, model, over USB)."""
    try:
        out = subprocess.run(["adb", "devices", "-l"], capture_output=True, text=True, timeout=20, start_new_session=True).stdout
    except (subprocess.TimeoutExpired, OSError):
        return {}
    found = {}
    for line in out.splitlines()[1:]:
        p = line.split()
        if len(p) < 2:
            continue
        model = next((x[6:] for x in p if x.startswith("model:")), "?")
        tcp = ":" in p[0] or "_adb-tls" in p[0] or p[0].startswith("emulator-")
        found[p[0]] = (p[1], model, not tcp)
    return found


class Phone:
    def __init__(self, serial, model, out, deadline, manual):
        self.serial, self.model, self.manual = serial, model, manual
        self.name = EXPECTED.get(model, model)
        self.dir = os.path.join(out, re.sub(r"\W+", "_", f"{model}-{serial[-4:]}"))
        self.deadline = deadline
        self.restoring = False
        self.no_retry = False          # set while phones may be off USB on purpose (no dropout alerts then)
        self.pulled = 0
        self.mon = None                # BL-082: the run being watched for anomalies
        self.expect_sats = True        # False while satellites are off on purpose, or in the shielded room
        self.anomaly = None
        self.no_rows = False           # set when the 'no GNSS log rows' alert fired in the current run
        self.aided = {}                # label -> result of delete_aiding_data: it runs at most once per phase
        self.state = {"serial": serial, "model": model, "saved": {}, "baseline": [], "phases": [], "results": [], "notes": [], "restored": False}

    # -- plumbing -----------------------------------------------------------------------------------------------------
    def say(self, text):
        """A step: shown with -v or in a dry run."""
        if DRY or VERBOSE:
            say(self.name, text)

    def result(self, label, text, took=None):
        if self.anomaly:
            text += f"; ALERT: {self.anomaly}"
            self.anomaly = None
        line = f"{label}: {text}" + ("" if took is None else f" [{took:.0f} s]")
        self.evidence(f"gnss-end-{label}", 150)      # small log of the GNSS tags at the end of every phase
        self.state["results"].append(line)
        say(self.name, "RESULT " + line)
        self.save()

    def alert(self, text):
        alert(self.name, text)

    def note(self, text):
        self.state["notes"].append(text)
        say(self.name, text)
        self.save()

    def save(self):
        if DRY:
            return
        os.makedirs(self.dir, exist_ok=True)
        tmp = os.path.join(self.dir, "state.json.tmp")
        with open(tmp, "w") as f:
            json.dump(self.state, f, indent=1)
        os.replace(tmp, os.path.join(self.dir, "state.json"))

    def check(self):
        if self.restoring:
            return
        if STOP.is_set():
            raise Abort("stopped by you")
        if time.time() > self.deadline:
            raise Abort("overall time cap reached")

    def sleep(self, s, why):
        self.say(f"wait {s:.0f} s: {why}")
        if DRY:
            return
        end = time.time() + s
        while time.time() < end:
            self.check()
            if self.restoring:
                time.sleep(min(1, max(0, end - time.time())))
            else:
                STOP.wait(min(1, max(0, end - time.time())))

    def adb(self, *args, timeout=20, quiet=False):
        """One adb call with a timeout. Returns stdout+stderr. Raises Gone if the phone can't be reached. A USB dropout
        (device missing/offline: the command never ran, so a retry is safe) waits for the phone and retries once."""
        try:
            return self._adb(*args, timeout=timeout, quiet=quiet)
        except Gone as e:
            if DRY or "timed out" in str(e) or self.no_retry or not self.wait_present():
                raise
            self.say(f"USB dropout ({e}); phone back, retrying")
            return self._adb(*args, timeout=timeout, quiet=quiet)

    def _adb(self, *args, timeout=20, quiet=False):
        self.check()
        if DRY:
            if not quiet:
                self.say("adb -s <serial> " + " ".join(args))
            return ""
        try:
            r = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True, text=True, errors="replace",
                               timeout=timeout, start_new_session=True)   # Ctrl-C must not kill restore commands
        except subprocess.TimeoutExpired:
            raise Gone(f"adb timed out after {timeout} s: {' '.join(args[:4])}")
        out = r.stdout + r.stderr
        if r.returncode and re.search(r"device .*not found|device offline|unauthorized|no devices|closed$", r.stderr, re.M):
            raise Gone(r.stderr.strip())
        return out

    def sh(self, cmd, **kw):
        return self.adb("shell", cmd, **kw)

    def present(self):
        return DRY or devices().get(self.serial, ("",))[0] == "device"

    def wait_present(self, for_s=RETRY_FOR_S):
        if self.present():
            return True
        end = time.time() + for_s
        while time.time() < end:
            state = devices().get(self.serial, ("missing",))[0]
            self.alert(f"phone is {state}: check cable / unlock and tap Allow; retrying every {RETRY_S} s")
            t = min(end, time.time() + RETRY_S)
            while time.time() < t:
                self.check()
                time.sleep(1)
            if self.present():
                self.say("phone is back")
                return True
        return False

    def watch(self, max_s, why, until, settled):
        """Waits at most max_s, calling until(elapsed) every POLL_S; ends at its first answer. Returns (answer, seconds)."""
        self.say(f"wait up to {max_s:.0f} s: {why}; ends early when {settled}")
        if DRY:
            return None, max_s
        start = time.time()
        while True:
            left = start + max_s - time.time()
            if left <= 0:
                return None, time.time() - start
            end = time.time() + min(POLL_S, left)
            while time.time() < end:
                self.check()
                STOP.wait(max(0, min(1, end - time.time())))
            try:
                answer = until(time.time() - start)
                if answer is None and self.watch_anomaly():
                    return "anomaly", time.time() - start
            except Gone as e:
                self.say(f"poll failed: {e}")
                continue
            if answer is not None:
                return answer, time.time() - start

    def live(self, run, key):
        """The rows so far of one of a run's logs, read over USB."""
        if key == "ntpgps":     # no run- prefix: take the files stamped at or after this run's start
            return [r for f in self.ntpgps_files() if f[len(LOGS[key]):-4] >= run[4:]
                    for r in parse_csv(self.sh(f"cat {FILES}/{f} 2>/dev/null", timeout=40, quiet=True))]
        return parse_csv(self.sh(f"cat {FILES}/{run}-{LOGS[key]} 2>/dev/null", timeout=40, quiet=True))

    def tick_if_mobile(self):
        """On mobile data, a bench left in Stream mode would fetch audio during a run: switch it to Tick."""
        if DRY:
            self.say("if not on Wi-Fi and the bench is in Stream mode: tap Tick (nothing streamed on mobile data)")
            return
        if "Wifi is connected" in self.sh("cmd wifi status"):
            return
        chain = self.find("Stream", scrolls=1)
        if chain and any(n.get("selected") == "true" or n.get("checked") == "true" for n in chain[:3]):
            tick = self.find("Tick", scrolls=1)
            if tick:
                self.tap(tick[0])
                self.note("bench was in Stream mode on mobile data: switched to Tick; set it back by hand if wanted")

    def watch_anomaly(self):
        """BL-082: during a run, ALERT at once on what voids it: system location off, no GNSS log rows, 0 satellites seen
        for 60 s. True ends the phase early."""
        m = self.mon
        if not m or DRY:
            return False
        age = time.time() - m["t"]
        why = None
        if self.sh("settings get secure location_mode", quiet=True).strip() == "0":
            why = "system location was switched off during the run"
        elif age >= NO_SATS_ALERT_S:
            diag = self.live(m["run"], "diag")
            if not diag:
                why = f"no GNSS log rows {age:.0f} s after launch (app not logging, or GNSS off)"
                if not m.get("evidence"):
                    m["evidence"] = True
                    self.no_rows = True
                    self.evidence(f"gnss-norows-{m['run']}", 600, dump=True)
            elif self.expect_sats and not any((num(r.get("sats_seen")) or 0) > 0 for r in diag):
                why = f"0 satellites seen {age:.0f} s after launch (sky blocked, or Use satellites off)"
            if not why and self.expect_sats and diag:
                # a fix was already obtained in this phase, then everything went to 0 for DROP_S
                if any((num(r.get("sats_used")) or 0) > 0 for r in diag):
                    m["fixed"] = True
                last = diag[-1]
                if m.get("fixed") and num(last.get("sats_used")) == 0 and num(last.get("sats_seen")) == 0:
                    m.setdefault("zero_since", time.time())
                    if time.time() - m["zero_since"] >= GNSS_DROP_S:
                        why = f"GNSS dropped after a fix: sats_used=0 and sats_seen=0 for {GNSS_DROP_S} s"
                        self.evidence(f"gnss-dropped-{m['run']}", 600, dump=True)
                else:
                    m.pop("zero_since", None)
        if why and not m.get("told"):
            m["told"] = True
            self.anomaly = why
            self.alert(why + ": ending this phase early")
        return bool(why)

    def preflight(self, mode, fix=True):
        """BL-082: read-only checks over adb, and a few safe fixes (pm grant, stay-awake, screen timeout, volume 0). Prints ONE
        line. Returns (problems, fatal): a fatal one can't be fixed over adb, so the phone is not launched."""
        if DRY:
            self.say("PRE-FLIGHT (read-only; fixes only pm grant precise location, stay-awake, screen timeout, volume 0): USB, "
                     "system Location + GNSS, precise-location grant (one-time?), background location, screen awake and "
                     f"unlocked, app version {EXPECTED_VERSION}, Wi-Fi / mobile data, volume 0, warm-up job. One line: OK or "
                     "problems; an unfixable one aborts this phone before launch")
            return [], False
        problems, fatal, info = [], [], []
        sh = lambda c: self.sh(c, quiet=True)
        st = devices().get(self.serial, ("missing", "", False))
        if st[0] != "device":
            fatal.append(f"USB not authorised ({st[0]}): unlock the phone and tap Allow USB debugging")
        else:
            if sh("settings get secure location_mode").strip() in ("0", "", "null"):
                fatal.append("system Location is OFF: turn Location on in the quick settings, then rerun")
            elif "true" not in sh("cmd location is-location-enabled").lower():
                fatal.append("system Location is OFF (cmd location): turn it on, then rerun")
            gps = re.search(r"gps provider:.*?enabled=(\w+)", self.sh("dumpsys location", timeout=30, quiet=True), re.S)
            if gps and gps.group(1) != "true":
                fatal.append("GNSS (GPS provider) is disabled: Settings > Location, turn it on, then rerun")
            elif not gps:
                info.append("GNSS state unreadable")
            if "Awake" not in sh("dumpsys power | grep -m1 mWakefulness="):
                sh("input keyevent KEYCODE_WAKEUP")
                time.sleep(1)
                if "Awake" not in sh("dumpsys power | grep -m1 mWakefulness="):
                    fatal.append("screen would not wake: press the power button")
            sh("wm dismiss-keyguard")
            time.sleep(1)
            # Locked only if the keyguard is really showing. dumpsys trust lists every user (Pixel's secondary users are always
            # deviceLocked=1), so only the "(current)" user counts, and only as a second opinion after a short wait.
            sh("input keyevent KEYCODE_WAKEUP")
            time.sleep(1.5)
            win = sh("dumpsys window")
            kg = re.search(r"isKeyguardShowing=(\w+)", win)
            if kg:
                locked = kg.group(1) == "true"
            else:
                locked = bool(re.search(r"KeyguardServiceDelegate\s+showing=true", sh("dumpsys window policy")))
            if locked and re.search(r"\(current\)[^\n]*deviceLocked=0", sh("dumpsys trust")) and \
                    re.search(r"mDreamingLockscreen=false", win) and not re.search(r"mShowingLockscreen=true|isKeyguardShowing=true", sh("dumpsys window")):
                locked = False
            if locked:
                fatal.append("screen is LOCKED (PIN): unlock it by hand and leave it unlocked (adb can't enter a PIN)")
            pkg = self.sh(f"dumpsys package {PKG}", timeout=30, quiet=True)
            ver = re.search(r"versionName=(\S+)", pkg)
            if not ver:
                fatal.append("Brocast is not installed (this script never installs)")
            else:
                if ver.group(1) != EXPECTED_VERSION:
                    problems.append(f"app version {ver.group(1)}, expected {EXPECTED_VERSION}")
                if not re.search(r"ACCESS_FINE_LOCATION: granted=true", pkg):
                    if fix:
                        self.grant()
                    pkg = self.sh(f"dumpsys package {PKG}", timeout=30, quiet=True)
                    if re.search(r"ACCESS_FINE_LOCATION: granted=true", pkg):
                        info.append("precise location was missing: granted")
                    else:
                        fatal.append("no precise-location permission and pm grant failed: grant it in the app's settings")
                if re.search(r"ACCESS_FINE_LOCATION: granted=true, flags=\[[^]]*ONE_TIME", pkg):
                    problems.append("location is 'Only this time' (re-granted before each launch; set 'while using' by hand)")
                bg = re.search(r"ACCESS_BACKGROUND_LOCATION: granted=(\w+)", pkg)
                info.append("background location " + ("allowed" if bg and bg.group(1) == "true" else "not allowed"))
                # BL-099: permission TYPE. Precise vs approximate from the grants, all-the-time vs while-in-use from background.
                fine = re.search(r"ACCESS_FINE_LOCATION: granted=(\w+)", pkg)
                coarse = re.search(r"ACCESS_COARSE_LOCATION: granted=(\w+)", pkg)
                precise = bool(fine and fine.group(1) == "true")
                approx = bool(coarse and coarse.group(1) == "true") and not precise
                once = bool(re.search(r"ACCESS_(FINE|COARSE)_LOCATION: granted=true, flags=\[[^]]*ONE_TIME", pkg))
                allt = bool(bg and bg.group(1) == "true")
                ops = sh(f"appops get {PKG} FINE_LOCATION").strip().replace("\n", " ")[:60]
                info.append("location permission: " + ("precise" if precise else "approximate" if approx else "none") + ", " +
                            ("one-time" if once else "all the time" if allt else "while in use") + (f" (appops {ops})" if ops else ""))
                if approx:
                    problems.append("location permission is APPROXIMATE only (needs precise)")
            if fix:
                if self.setting("stay_on_while_plugged_in") in ("", "null", "0"):
                    sh("svc power stayon usb")
                sh(f"settings put system screen_off_timeout {SCREEN_OFF_MS}")
            wifi = "Wifi is connected" in sh("cmd wifi status")
            data = self.setting("mobile_data")
            info.append(f"Wi-Fi {'connected' if wifi else 'not connected'}, mobile data {'on' if data == '1' else 'off'}")
            if not wifi and data != "1":
                problems.append("no Wi-Fi and no mobile data (assisted / NTP phases need one)")
            vol = self.volume()
            if vol is None:
                problems.append("media volume unreadable")
            elif vol != 0 and fix:
                sh("cmd media_session volume --stream 3 --set 0")
                info.append(f"media volume was {vol}: set to 0")
            if mode == "balcony" and ver and not re.match(r"[1-9]", sh("dumpsys jobscheduler | grep -c WarmJobService").strip()):
                problems.append("Keep satellites warm not scheduled (BL-003 will be skipped; set Allow all the time by hand)")
        if not fatal and not DRY:
            ts = self.time_source()
            info.append(f"Time source: {ts}")
            if ts != "Auto":
                problems.append(f"bench Time source is {ts}, expected Auto")
        extra = f" [{'; '.join(info)}]" if info else ""
        if fatal:
            line = "PRE-FLIGHT ABORT: " + "; ".join(fatal) + (f" (also: {'; '.join(problems)})" if problems else "") + ". Fix, then rerun: this phone was not launched" + extra
        else:
            line = "PRE-FLIGHT " + ("OK" if not problems else "; ".join(problems)) + extra
        say(self.name, line)
        return problems, bool(fatal)

    # -- phone state --------------------------------------------------------------------------------------------------
    def volume(self):
        if DRY:
            self.sh("cmd media_session volume --stream 3 --get")
            return 7
        m = re.search(r"volume is (\d+)", self.sh("cmd media_session volume --stream 3 --get"))
        return int(m.group(1)) if m else None

    def mute(self):
        self.sh("cmd media_session volume --stream 3 --set 0")
        if not DRY and self.volume() != 0:      # Pixel 10 ignores media_session --set; AudioManager path works
            self.sh("cmd audio set-volume 3 0")
        if not DRY and self.volume() != 0:
            raise Abort("media volume could not be set to 0: not opening the app")

    def setting(self, name):
        return self.sh(f"settings get global {name}").strip()

    def snapshot(self):
        s = self.state["saved"]
        s["volume"] = self.volume()
        if s["volume"] is None:
            raise Abort("can't read the media volume, so couldn't restore it")
        flag = lambda v, on, off: True if v in on else False if v in off else None     # None: unknown, so never touched
        s["wifi"] = flag("1" if DRY else self.setting("wifi_on"), ("1", "2"), ("0", "3"))
        s["data"] = flag("1" if DRY else self.setting("mobile_data"), ("1",), ("0",))
        s["location"] = flag("true" if DRY else self.sh("cmd location is-location-enabled").strip().lower(), ("true",), ("false",))
        s["stayon"] = self.setting("stay_on_while_plugged_in")
        s["screen_off"] = self.sh("settings get system screen_off_timeout").strip()
        for key in ("wifi", "data", "location"):
            if s[key] is None:
                self.note(f"can't read the {key} setting, so it won't be restored" + ("" if key == "location" else " or changed"))
        self.state["baseline"] = self.run_names() + self.ntpgps_files()
        self.save()
        if not DRY:
            pkg = self.sh(f"dumpsys package {PKG}", timeout=30)
            if "versionName" not in pkg:
                raise Abort("Brocast isn't installed (this script never installs)")
        self.grant()
        if not DRY:
            pkg = self.sh(f"dumpsys package {PKG}", timeout=30)
            if not re.search(r"ACCESS_FINE_LOCATION: granted=true", pkg):
                raise Abort("Brocast has no precise-location permission and pm grant failed: grant it by hand")
            if re.search(r"ACCESS_FINE_LOCATION: granted=true, flags=\[[^]]*ONE_TIME", pkg):
                self.note("location is 'Only this time': re-granted before every launch; better set 'Allow only while "
                          "using the app' by hand")

    def grant(self):
        """Precise location by adb (a one-time grant lapses whenever the app is closed, so this runs before every launch)."""
        self.sh(f"pm grant {PKG} {FINE}; pm grant {PKG} {COARSE}", quiet=True)

    def network(self, on):
        """on=False cuts Wi-Fi and mobile data; on=True puts back what the phone had."""
        s = self.state["saved"]
        for key in ("wifi", "data"):
            if s.get(key) is not None:
                self.sh(f"svc {key} {'enable' if on and s[key] else 'disable'}")

    def location(self, on):
        self.sh(f"cmd location set-location-enabled {'true' if on else 'false'}")

    def uptime_ns(self):
        if DRY:
            self.sh("cat /proc/uptime")
            return 0
        return int(float(self.sh("cat /proc/uptime").split()[0]) * 1e9)

    # -- the app's screen ---------------------------------------------------------------------------------------------
    def ui(self):
        for _ in range(3):
            out = self.sh(f"rm -f {UIXML}; uiautomator dump {UIXML} >/dev/null 2>&1; cat {UIXML}", timeout=30, quiet=True)
            i = out.find("<?xml")
            if i >= 0:
                try:
                    return ET.fromstring(out[i:].encode())
                except ET.ParseError:
                    pass
            time.sleep(1)
        return None

    def screen(self):
        """(width, height) in pixels, for swipes that suit this phone (BL-083)."""
        if not getattr(self, "_wh", None):
            m = re.search(r"(\d+)x(\d+)", self.sh("wm size", quiet=True))
            self._wh = (int(m.group(1)), int(m.group(2))) if m else (1080, 2340)
        return self._wh

    @staticmethod
    def matches(n, wanted):
        """Whole text first; also the start of a node's text or description, because a merged Compose node (a switch row,
        a button) can read 'Test features, Find a station...' (BL-083). Case and extra spaces ignored."""
        for v in (n.get("text", ""), n.get("content-desc", "")):
            v = " ".join(v.lower().split())
            if any(v == w or v.startswith((w + " ", w + ",", w + ".")) for w in wanted):
                return True
        return False

    def find(self, text, scrolls=3, variants=None):
        """The node showing this text and its parents, scrolling the page down then back up to find it."""
        wanted = [text.lower()] + [v for v in (variants or ()) if v != text.lower()]
        self.wake()                    # a screen that went dark (or a phone off USB) gives an empty dump
        w, h = self.screen()
        x, hi, lo = w // 2, int(h * 0.72), int(h * 0.30)    # mid-screen at any size: not over the keyboard or the nav bar
        if "mInputShown=true" in self.sh("dumpsys input_method | grep -m1 mInputShown", quiet=True):
            self.sh("input keyevent KEYCODE_BACK", quiet=True)      # a keyboard hides the lower part of the page
        for direction in [None] + ["down"] * scrolls + ["up"] * (2 * scrolls):
            if direction:
                a, b = (hi, lo) if direction == "down" else (lo, hi)
                self.sh(f"input swipe {x} {a} {x} {b} 400", quiet=True)
                time.sleep(0.7)
            root = self.ui()
            if root is None:
                continue
            self.last_root = root
            parents = {c: p for p in root.iter() for c in p}
            for n in root.iter("node"):
                if self.matches(n, wanted):
                    chain = [n]
                    while chain[-1] in parents:
                        chain.append(parents[chain[-1]])
                    return chain
        return None

    def screen_report(self):
        """What was on screen when a label wasn't found: the app on top and its first texts (the dump is saved as ui-fail.xml)."""
        root = getattr(self, "last_root", None)
        if root is None:
            return "no UI dump at all: uiautomator failed, or the screen is off or locked"
        pkgs = sorted({n.get("package", "") for n in root.iter("node")} - {""})
        texts = [t for n in root.iter("node") for t in (n.get("text"), n.get("content-desc")) if t][:12]
        try:
            os.makedirs(self.dir, exist_ok=True)
            with open(os.path.join(self.dir, "ui-fail.xml"), "w") as f:
                f.write(ET.tostring(root, encoding="unicode"))
        except OSError:
            pass
        return f"screen shows {', '.join(pkgs)}: " + " | ".join(t[:40] for t in texts)

    def tap(self, node):
        x0, y0, x1, y1 = map(int, re.findall(r"\d+", node.get("bounds")))
        self.sh(f"input tap {(x0 + x1) // 2} {(y0 + y1) // 2}")

    def satellites(self, on):
        """Sets the app's Use satellites switch on the test bench. Returns what it was before."""
        if DRY:
            self.say(f"UI: set '{UI['sats']}' {'on' if on else 'off'} (uiautomator dump, input tap, re-read to confirm)")
            return True
        for attempt in range(3):
            chain = self.find(UI["sats"])
            if not chain:
                break
            row = next((n for n in chain if n.get("checkable") == "true"), None)
            if row is None:
                break
            is_on = row.get("checked") == "true"
            if attempt == 0:
                was = is_on
            if is_on == on:
                return was
            self.tap(row)
            time.sleep(1)
        raise Abort(f"couldn't set '{UI['sats']}' to {'on' if on else 'off'} (screen locked, or the layout changed)")

    def wake(self):
        self.sh("input keyevent KEYCODE_WAKEUP")
        self.sh("wm dismiss-keyguard")

    def close_app(self):
        """Stop any run, leave the screen (which saves the holdover clock), then end the process without force-stop."""
        if DRY:
            self.say(f"UI: tap '{UI['stop']}' if shown; HOME; am kill (force-stop only if still alive)")
            return True
        self.mon = None
        if self.sh(f"pidof {PKG}").strip():
            self.wake()
            if f"{PKG}/" in self.sh("dumpsys activity activities | grep -m3 -i resumedactivity"):
                chain = self.find(UI["stop"], scrolls=2)
                if chain:
                    self.tap(chain[0])
                    time.sleep(1)
        self.sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        self.sh(f"am kill {PKG}")
        time.sleep(1)
        if self.sh(f"pidof {PKG}").strip():
            self.sh(f"am force-stop {PKG}")
            time.sleep(1)
        return not self.sh(f"pidof {PKG}").strip()

    def launch(self, bench=True, features=True):
        self.mute()
        self.grant()
        self.wake()
        extra = " --es tickPattern A" if bench else ""     # tick pattern: opens the test bench; silent without a broadcast
        if features is not None:                            # None: leave Test features as they are
            extra += f" --ez testFeatures {'true' if features else 'false'}"
        extra += AB_RESET if self.restoring else AB_EXTRAS      # GNSS A/B arms; switched off again by restore
        t0 = self.uptime_ns()
        out = self.sh(f"am start -W -n {ACTIVITY}{extra}", timeout=40)
        if "Error" in out:
            raise Abort("am start failed: " + out.strip()[-200:])
        self.sleep(2, "screen to settle")
        if bench and not DRY:
            self.ensure_bench()
        return t0

    def on_bench(self):
        root = self.ui()
        if root is None:
            return False
        self.last_root = root
        return any(n.get("text") == "Test bench" for n in root.iter("node"))

    def ensure_bench(self):
        """BL-083: a warm app process ignores the tickPattern extra (the page is chosen once, at creation), so the screen can be
        Now playing. Then: hold the station name ('hold to open the test bench'), then as a last resort end the process and
        launch cold, where the extra always works. Raises Abort if the bench still isn't up."""
        if self.on_bench():
            return
        root = self.last_root
        node = next((n for n in (root.iter("node") if root is not None else ()) if "hold to open the test bench" in n.get("content-desc", "")), None)
        if node is not None:
            x0, y0, x1, y1 = map(int, re.findall(r"\d+", node.get("bounds")))
            x, y = (x0 + x1) // 2, (y0 + y1) // 2
            self.sh(f"input swipe {x} {y} {x} {y} 1200")
            time.sleep(2)
            if self.on_bench():
                self.note("bench opened by holding the station name (app was already running)")
                return
        self.note("bench not shown: ending the app process and launching cold")
        self.close_app()
        self.sh(f"am start -W -n {ACTIVITY} --es tickPattern A", timeout=40)
        time.sleep(3)
        if not self.on_bench():
            raise Abort(f"couldn't open the test bench ({self.screen_report()})")

    def switch(self, label, on, scrolls=6):
        """Reads the bench switch with this label; sets it to `on` when it differs (on=None: read only); re-reads to confirm.
        Returns (before, after); None where the switch can't be found."""
        def read():
            chain = self.find(label, scrolls=scrolls)
            row = next((n for n in chain or [] if n.get("checkable") == "true"), None)
            return row, (None if row is None else row.get("checked") == "true")
        row, before = read()
        after = before
        if before is not None and on is not None and before != on:
            for _ in range(2):
                self.tap(row)
                time.sleep(1)
                row, after = read()
                if after == on or row is None:
                    break
        return before, after

    def time_source(self):
        """BL-099: the bench's 'Time source' segmented control (Auto / GPS only / NTP only / Peer only), read only, by uiautomator
        after a silent bench launch. Returns the selected option, or 'unreadable'."""
        try:
            self.close_app()
            self.launch(features=None)
            chain = self.find("Time source", scrolls=6)
            for anc in (chain or [])[1:4]:
                for n in anc.iter("node"):
                    if n.get("checkable") == "true" and n.get("checked") == "true":
                        txt = n.get("text") or next((c.get("text") for c in n.iter("node") if c.get("text")), "")
                        if txt in ("Auto", "GPS only", "NTP only", "Peer only"):
                            return txt
        except Abort:
            pass
        return "unreadable"

    def inapp(self, fix=True):
        """In-app switches the phases need, read on the test bench (opened by the launch extra, or by holding the station name):
        Use satellites ON (OFF silently voids GNSS logging) and Test features ON. Fixes and re-reads them. One line."""
        if DRY:
            self.say("UI: open the test bench; read and set 'Use satellites' ON and 'Test features' ON, re-read to confirm")
            return True
        self.close_app()
        self.launch(features=None)
        f_before, f_after = self.switch(UI["features"], True if fix else None)
        s_before, s_after = self.switch(UI["sats"], True if fix else None)
        self.state["saved"].setdefault("features", f_before)
        self.save()
        ok = s_after is True and f_after is True
        fmt = lambda b, a: f"{b} -> {a}"
        say(self.name, f"IN-APP {'OK' if ok else 'PROBLEM'}: Use satellites {fmt(s_before, s_after)}; Test features {fmt(f_before, f_after)} (None = switch not found)")
        if not ok and fix:
            self.alert("an in-app switch is not ON and could not be fixed: set it by hand on the test bench")
        return ok

    def read_features(self):
        """Whether Test features were on before this session, read from the test bench's switch; None if unreadable."""
        self.close_app()
        self.launch(features=None)
        if DRY:
            self.say(f"UI: read the '{UI['features']}' switch")
            return False
        chain = self.find(UI["features"], scrolls=6)
        row = next((n for n in chain or [] if n.get("checkable") == "true"), None)
        return None if row is None else row.get("checked") == "true"

    def ntpgps_files(self):
        out = self.sh(f"ls -1 {FILES} 2>/dev/null", quiet=True)
        return sorted(re.findall(rf"^{re.escape(LOGS['ntpgps'])}\d{{8}}-\d{{6}}\.csv", out, re.M))

    def run_names(self):
        out = self.sh(f"ls -1 {FILES} 2>/dev/null", quiet=True)
        return sorted(set(re.findall(r"^(run-\d{8}-\d{6})-", out, re.M)))

    def start_run(self, label):
        """Opens the test bench with satellites on and gets a silent run going. Records the phase."""
        if not self.close_app():
            raise Abort("couldn't close the app before a new run")
        before = set(self.run_names())
        t0 = self.launch()
        was = self.satellites(True)
        self.state["saved"].setdefault("satellites", was)
        self.save()
        self.tick_if_mobile()
        self.mute()
        say(self.name, f"run '{label}' starts in {COUNTDOWN_S} s (media volume 0)")
        self.sleep(COUNTDOWN_S, "countdown")
        if not self.manual:
            if DRY:
                self.say(f"UI: tap '{UI['start']}' (tick-pattern run; no tick broadcast is ever sent)")
            else:
                chain = self.find(UI["start"], variants=START_VARIANTS)
                if not chain:
                    self.sh("input keyevent KEYCODE_WAKEUP", quiet=True)
                    raise Abort(f"couldn't find '{UI['start']}' ({self.screen_report()}); screen {self.screen()[0]}x{self.screen()[1]}")
                node = next((n for n in chain[:4] if n.get("clickable") == "true"), chain[0])
                self.tap(node)
        else:
            self.alert(f"tap {UI['start']} on this phone now (waiting up to 180 s)")
        end = time.time() + (180 if self.manual else 20)
        run = "run-<new>"
        while not DRY:
            new = [r for r in self.run_names() if r not in before]
            if new:
                run = new[-1]
                break
            if time.time() > end:
                raise Abort("no new run log appeared")
            self.sleep(3, "run to start")
        self.mon = {"run": run, "t": time.time()}
        phase = {"label": label, "run": run, "launch_boot_ns": t0}
        self.state["phases"].append(phase)
        self.save()
        self.say(f"phase '{label}': {run}")
        return phase

    # -- restore and pull ---------------------------------------------------------------------------------------------
    def restore(self):
        self.restoring = True
        s = self.state["saved"]
        if "volume" not in s:
            return True
        if not self.wait_present():
            self.alert("NOT restored (unreachable). Media volume is still 0. Replug, then run: sat_session.py collect <dir>")
            return False
        ok = True

        def step(what, fn):
            nonlocal ok
            try:
                fn()
            except Exception as e:          # one failure must not stop the other restores
                ok = False
                self.alert(f"restoring {what} failed: {e}")

        closed = [False]

        def app():
            features = s.get("features")             # None: unreadable or never read, so left on
            if s.get("satellites") is False or features is False or AB_RESET:
                self.location(True)                  # on while the app's switches are put back
                self.close_app()
                self.launch(features=features)
                if s.get("satellites") is False:
                    self.satellites(False)
            closed[0] = self.close_app()

        step("the app", app)                 # first, so a launcher screen never syncs when the network returns
        if s.get("bt") == "1":
            step("bluetooth", lambda: self.sh("cmd bluetooth_manager enable"))
        step("network", lambda: self.network(True))
        if s.get("location") is not None:
            step("location", lambda: self.location(s["location"]))
        if closed[0]:
            step("volume", lambda: self.sh(f"cmd media_session volume --stream 3 --set {s['volume']}"))
        else:
            ok = False
            self.alert(f"app not confirmed closed: volume left at 0 (was {s['volume']})")
        if "stayon" in s:
            if s["stayon"] not in ("", "null"):
                step("stay-awake", lambda: self.sh(f"settings put global stay_on_while_plugged_in {s['stayon']}"))
            else:
                step("stay-awake", lambda: self.sh("settings delete global stay_on_while_plugged_in"))
        if s.get("screen_off", "").isdigit():
            step("screen timeout", lambda: self.sh(f"settings put system screen_off_timeout {s['screen_off']}"))
        step("temp file", lambda: self.sh(f"rm -f {UIXML}"))
        self.state["restored"] = ok
        self.save()
        self.say("settings restored" if ok else "restore INCOMPLETE")
        return ok

    def pull(self):
        self.restoring = True
        self.pulled = 0
        if DRY:
            self.say(f"pull new run-* and ntp-vs-gps-* files from {FILES} (caps {FILE_CAP // 10**6} MB a file, {TOTAL_CAP // 10**6} MB a phone)")
            return
        if not self.wait_present():
            self.alert("logs not pulled; they stay on the phone. Later: sat_session.py collect <dir>")
            return
        os.makedirs(self.dir, exist_ok=True)
        base = set(self.state["baseline"])
        wanted = {p["run"] for p in self.state["phases"]} | (set(self.run_names()) - base)
        extra = set(self.ntpgps_files()) - base
        for line in self.sh(f"cd {FILES} && stat -c '%s %n' run-* {LOGS['ntpgps']}* 2>/dev/null").splitlines():
            size, _, name = line.strip().partition(" ")
            if not size.isdigit() or (name[:19] not in wanted and name not in extra) or os.path.basename(name) != name:
                continue
            if int(size) > FILE_CAP or self.pulled + int(size) > TOTAL_CAP:
                self.alert(f"skipped {name} ({int(size) / 1e6:.1f} MB): over the size cap")
                continue
            self.adb("pull", f"{FILES}/{name}", os.path.join(self.dir, name), timeout=120)
            self.pulled += int(size)
        self.say(f"pulled {self.pulled / 1e6:.1f} MB to {self.dir}")

    def logcat(self, label, pattern):
        """Keeps only matching lines: the full log can hold keys and addresses."""
        out = self.sh("logcat -d -t 3000", timeout=40, quiet=True)
        lines = [x for x in out.splitlines() if re.search(pattern, x, re.I)][-100:]
        if not DRY and lines:
            with open(os.path.join(self.dir, f"{label}.log"), "w") as f:
                f.write("\n".join(lines) + "\n")
        return lines


    def evidence(self, label, lines=150, dump=False):
        """Saves the GNSS/Location tag lines of `logcat -d` (and with dump=True `dumpsys location`) into the phone's folder."""
        if DRY:
            self.say(f"save logcat -d (GNSS/Location tags){' and dumpsys location' if dump else ''} as {label}")
            return
        try:
            out = self.sh("logcat -d -t 6000", timeout=40, quiet=True)
            keep = [x for x in out.splitlines() if re.search(EVIDENCE_TAGS, x)][-lines:]
            os.makedirs(self.dir, exist_ok=True)
            with open(os.path.join(self.dir, f"{label}.log"), "w") as f:
                f.write("\n".join(keep) + "\n")
            if dump:
                with open(os.path.join(self.dir, f"{label}-dumpsys-location.txt"), "w") as f:
                    f.write(self.sh("dumpsys location", timeout=60, quiet=True))
        except Gone as e:
            self.say(f"evidence {label} not saved: {e}")


# --- the two tests -------------------------------------------------------------------------------------------------
def blackout(p, args):
    p.network(True)
    p.location(True)
    ph = p.start_run("blackout")
    if args.unplugged:
        p.alert(f"unplug now and take the phone into the shielded room; the count starts in {args.carry} s")
        p.sleep(args.carry, "carry into the room")
        # The phone can't be asked, so the window is fixed from the launch and the laptop's clock.
        ph["window_start_ns"] = ph["launch_boot_ns"] + int((args.carry + 10) * 1e9)
    else:
        ph["window_start_ns"] = ph["launch_boot_ns"]
    ph["window_end_ns"] = ph["window_start_ns"] + int(BLACKOUT_S * 1e9)
    p.save()

    def until(elapsed):
        if args.unplugged:
            return None          # judged at the end: after a replug the newest rows may be from outside the room
        now = p.uptime_ns()
        verdict, settled = judge_blackout(p.live(ph["run"], "diag"), p.live(ph["run"], "gps"),
                                          ph["window_start_ns"], min(now, ph["window_end_ns"]), False)
        if settled:
            ph["window_end_ns"] = min(now, ph["window_end_ns"])
            return verdict

    verdict, took = p.watch(BLACKOUT_S, "blackout (app logs on the phone)", until,
                            "the full time is up (unplugged)" if args.unplugged else
                            f"a bad fit is seen, or after {BLACKOUT_MIN_S} s with {GATE_REPORTS} zero-satellite reports")
    if args.unplugged:
        p.alert(f"blackout over after {took / 60:.0f} min: bring the phone back and replug (waiting up to {args.reconnect_min} min)")
    if not p.wait_present(args.reconnect_min * 60 if args.unplugged else RETRY_FOR_S):
        raise Gone("not reconnected; the run is still going on the phone, at volume 0")
    if verdict is None and not DRY:
        verdict, _ = judge_blackout(p.live(ph["run"], "diag"), p.live(ph["run"], "gps"),
                                    ph["window_start_ns"], ph["window_end_ns"], True)
    ph["done"] = True
    p.close_app()                # stop the run
    p.result("BL-015", verdict or "(dry run)", took)


def delete_aiding(p, label):
    """Cold start. The command gives no reply on success, so look for evidence and say plainly when there is none."""
    if label in p.aided:
        p.say(f"{label}: delete_aiding_data already run in this phase; not repeated")
        return p.aided[label] + " (not repeated)"
    p.aided[label] = _delete_aiding(p, label)
    return p.aided[label]


def _delete_aiding(p, label):
    p.sh("logcat -c")
    out = p.sh("cmd location providers send-extra-command gps delete_aiding_data; echo rc=$?")
    p.note(f"{label}: delete_aiding_data output: {out.strip()!r}")
    if not DRY and ("rc=0" not in out or re.search(r"exception|error|unknown|denied", out, re.I)):
        p.alert(f"{label}: FAILED to clear aiding data: {out.strip()[:200]}")
        return "NOT cleared (command failed)"
    p.sleep(3, "receiver to take the command")
    seen = p.logcat(f"aiding-{label}", r"aiding|deleteAiding|delete_aiding|sendExtraCommand|ExtraCommand|"
                                       r"GnssHal.*delete|delete.*(ephemeris|almanac)|cold.?start")
    # No log line on some phones: the first-fix time then decides (see first_fix: under 8 s to 4 sats = not cold).
    return "aiding cleared (logcat mentions it)" if seen else "clear sent, no logcat line (judged by time to 4 sats)"


def inject_assistance(p):
    for c in ("force_time_injection", "force_psds_injection"):
        out = p.sh(f"cmd location providers send-extra-command gps {c}; echo rc=$?")
        if not DRY and "rc=0" not in out:
            p.note(f"{c} failed: {out.strip()[:150]}")


def fix_phase(p, ph, max_s):
    """Watches a new run until it has a fix and has tracked for a while, then reports the first-fix times."""
    seen = {}

    def until(elapsed):
        f = fix_times(ph, p.live(ph["run"], "diag"), p.live(ph["run"], "gps"))
        if f["fit"] is not None and f["four"] is not None:
            seen.setdefault("at", elapsed)
            if elapsed - seen["at"] >= FIX_SETTLE_S:
                return True

    p.no_rows = False
    _, took = p.watch(max_s, "first fix and tracking", until, f"{FIX_SETTLE_S} s after a fitted sample with 4 sats in use")
    retry = None
    if p.no_rows and not DRY:
        # GNSS gave no rows: toggle system Location off and on once, then run the phase again (no second delete_aiding_data)
        first = p.anomaly
        p.anomaly = None
        p.close_app()
        ph["done"] = True
        p.alert(f"{ph['label']}: {first}; toggling Location off/on and retrying once")
        p.location(False)
        p.sleep(5, "Location off")
        p.location(True)
        p.sleep(10, "Location on")
        old = ph
        ph = p.start_run(old["label"])
        ph["aiding"] = old.get("aiding")
        ph["retry_of"] = old["run"]
        p.no_rows = False
        _, took2 = p.watch(max_s, "retry: first fix and tracking", until, f"{FIX_SETTLE_S} s after a fitted sample with 4 sats in use")
        took += took2
        came = bool(p.live(ph["run"], "diag"))
        retry = "retried after Location toggle: " + ("rows came back" if came else "still none")
        p.anomaly = None if came else p.anomaly
    p.close_app()                # stop the run; its logs are then complete
    ph["done"] = True
    text = "(dry run)"
    if not DRY:
        text = first_fix(ph, p.live(ph["run"], "diag"), p.live(ph["run"], "gps"))
        events = p.live(ph["run"], "events")
        if ph["label"] == "cold-assisted" and not matching(events, ASSIST_WORDS):
            text += "; no in-app assistance request (at most every 6 h)"
        n = len(matching(events, SLIP_WORDS))
        if n:
            text += f"; {n} slip/step event(s)"
    if retry:
        text += "; " + retry
    p.result(ph["label"], text, took)


def cold_phase(p, label, seconds, assisted):
    p.close_app()
    p.location(True)
    p.network(assisted)
    p.sleep(15 if assisted else 3, "network to settle")
    aiding = delete_aiding(p, label)
    if assisted:
        inject_assistance(p)
    ph = p.start_run(label)
    ph["aiding"] = aiding
    fix_phase(p, ph, seconds)


def slip_phase(p):
    """BL-001: satellites off then on inside one run, from cold each time, looking for the ~720 ms slip."""
    ph = p.start_run("slip")
    ph["toggles"] = []
    p.watch(90, "a fix before the first switch-off", lambda e: True if len(p.live(ph["run"], "gps")) >= 20 else None,
            "20 fitted samples")
    began = time.time()
    clean, slipped, empty, aiding = 0, None, 0, set()
    for i in range(SLIP_TRIES):
        p.expect_sats = False
        p.satellites(False)
        off = p.uptime_ns()
        aiding.add(delete_aiding(p, f"slip{i + 1}"))
        p.sleep(SLIP_OFF_S, "satellites off")
        on = p.uptime_ns()
        p.satellites(True)
        p.expect_sats = True
        ph["toggles"].append({"off_ns": off, "on_ns": on})
        p.save()

        def until(elapsed):
            seg = slips(ph, p.live(ph["run"], "gps"))[-1]
            if seg["moved"]:
                return seg
            if seg["n"] >= SLIP_STABLE:
                return seg

        p.watch(SLIP_ON_S, f"satellites on, try {i + 1} of {SLIP_TRIES}", until,
                f"a slip shows, or {SLIP_STABLE} fitted samples show none")
        if p.anomaly:
            break
        if DRY:
            continue
        seg = slips(ph, p.live(ph["run"], "gps"))[-1]
        if seg["moved"]:
            slipped = f"try {i + 1}: {seg['text']}"
            break                                    # one slip settles it
        if seg["n"] >= 20:
            clean += 1
        else:
            empty += 1
    p.close_app()                # stop the run
    ph["done"] = True
    if DRY:
        text = "(dry run)"
    elif slipped:
        text = f"FAIL: slip on {slipped}"
    elif clean == SLIP_TRIES:
        text = f"PASS: no slip in {clean} off/on tries"
    else:
        text = f"inconclusive: {clean} clean tries, {empty} with under 20 samples"
    if not DRY:
        caught = [r.get("kind", "?") for r in p.live(ph["run"], "guard") if r.get("kind") not in GUARD_ROUTINE]
        n = len(matching(p.live(ph["run"], "events"), SLIP_WORDS))
        if caught:
            text += f"; app guard caught {len(caught)} ({', '.join(sorted(set(caught)))})"
        elif n:
            text += f"; app logged {n} slip/step event(s)"
        text += "; " + ", ".join(sorted(aiding))
    p.result("slip BL-001", text, time.time() - began)


def warm_phase(p):
    """BL-003: between-session warm-up. The setting needs the system's "Allow all the time" page, so it is set by hand."""
    p.close_app()
    p.launch()                   # onCreate re-schedules the job to match the setting
    p.close_app()
    jobs = p.sh("dumpsys jobscheduler | grep -c WarmJobService")
    if not (DRY or re.search(r"^[1-9]", jobs.strip())):
        early(p.name, "warm-up BL-003 skipped: no job scheduled")
        p.result("warm-up BL-003", "SKIPPED: no job scheduled; set Settings > Time > Keep satellites warm (Allow all the time) by hand")
        return
    p.sleep(WARM_GAP_S, "gap between sessions")
    p.sh("logcat -c -b main")                        # so only this forced run's BrocastWarm lines are read below
    out = p.sh(f"cmd jobscheduler run -f {PKG} {WARM_JOB_ID}")
    p.say(out.strip() or "warm-up job forced")
    lines = []

    def until(elapsed):
        # The app's own log is the proof (WarmJob.kt, tag BrocastWarm): "start: importance N[, skipped: why]", then
        # "end: <secs>, TOW, best dB-Hz, fix after N s | no fix, M measurement events | measurements hidden (background)".
        # appops alone missed it: in the background the GPS request is throttled and appops may never show it running.
        lines[:] = [x.split("BrocastWarm", 1)[-1].lstrip(": ").strip() for x in p.sh("logcat -d -s BrocastWarm:I").splitlines()
                    if "BrocastWarm" in x and ("start:" in x or "end:" in x)]
        if any("end:" in x or "skipped" in x for x in lines):
            return True

    _, took = p.watch(WARM_JOB_S, "warm-up job", until, "the app logs the job's end (logcat BrocastWarm)")
    start = next((x for x in lines if x.startswith("start:")), None)
    end = next((x for x in reversed(lines) if x.startswith("end:")), None)
    if not start:
        verdict = "NOT RUN: no BrocastWarm start line (old build, or the job did not start)"
    elif "skipped" in start:
        verdict = "SKIPPED by the app: " + start
    elif not end:
        verdict = f"started ({start}) but no end line within {WARM_JOB_S} s"
    elif "fix after" in end or "measurement events" in end:
        verdict = "USED GNSS: " + end
    else:
        verdict = "ran, GNSS gave nothing: " + end
    if not start or "skipped" in start or not end:
        early(p.name, "warm-up BL-003: " + verdict)
    p.result("warm-up BL-003", "job forced; " + verdict, took)
    fix_phase(p, p.start_run("after-warm-up"), WARM_RUN_S)


def offset_phase(p):
    p.network(True)
    ph = p.start_run("ntp-gps-offset")

    def values():
        """In microseconds, from ntp-vs-gps-*.csv, or ntp.csv if that file isn't there."""
        v = offsets(p.live(ph["run"], "ntpgps"), "ntp_minus_gps_ns", 1000)
        return (v, LOGS["ntpgps"] + "*") if v else (offsets(p.live(ph["run"], "ntp"), "ntp_minus_gps_us", 1), LOGS["ntp"])

    def until(elapsed):
        if elapsed >= OFFSET_MIN_S and len(values()[0]) >= OFFSET_MIN_N:
            return True

    _, took = p.watch(OFFSET_S, "NTP and GPS offsets", until, f"{OFFSET_MIN_S} s and {OFFSET_MIN_N} offset values")
    p.close_app()                # stop the run
    ph["done"] = True
    text = "(dry run)"
    if not DRY:
        v, source = values()
        text = (f"n {len(v)}, median {statistics.median(v) / 1000:+.2f} ms, range {v[0] / 1000:+.2f} to {v[-1] / 1000:+.2f} ms ({source})"
                if v else "inconclusive: no NTP-GPS values")
    p.result("ntp-gps", text, took)


def holdover_phase(p):
    """No network, no satellites, force-stop, reopen: read the screen, never Play."""
    if not p.close_app():
        raise Abort("couldn't close the app before the holdover check")
    p.network(False)
    p.location(False)
    p.sh(f"am force-stop {PKG}")
    p.sleep(30, "closed with no network")
    p.launch(bench=True)       # BL-095: the holdover line is on the test bench, not on Now playing
    texts = []

    def until(elapsed):
        root = p.ui()
        texts[:] = [t for n in (root.iter("node") if root is not None else []) for t in (n.get("text"), n.get("content-desc")) if t]
        return next((t for t in texts if re.search(HOLD_WORDS, t)), None)

    held, took = p.watch(60, "holdover on screen", until, f"the screen matches /{HOLD_WORDS}/")
    text = "(dry run)"
    if not DRY:
        text = f"PASS: '{held[:60]}'" if held else ("inconclusive: screen unreadable" if not texts else "FAIL: no HOLD on screen")
        with open(os.path.join(p.dir, "holdover-screen.txt"), "w") as f:
            f.write("\n".join(texts) + "\n")
        p.sh(f"screencap -p {UIXML}.png")
        p.adb("pull", f"{UIXML}.png", os.path.join(p.dir, "holdover.png"), timeout=60)
        p.sh(f"rm -f {UIXML}.png")
    p.result("holdover", text, took)
    p.close_app()                # before the network returns, so the launcher screen never syncs over mobile data
    p.network(True)
    p.location(True)


BALCONY_PHASES = ("cold-no-network", "cold-assisted", "slip", "warm", "offset", "holdover", "transition")


def balcony(p, args):
    def want(name):
        return PHASES is None or name in PHASES
    if want("cold-no-network"):
        cold_phase(p, "cold-no-network", COLD_NONET_S, False)       # BL-002: without, then with, assistance
    if want("cold-assisted"):
        cold_phase(p, "cold-assisted", COLD_ASSIST_S, True)
    if want("slip"):
        slip_phase(p)
    if want("warm"):
        warm_phase(p)
    if want("offset"):
        offset_phase(p)
    if want("holdover"):
        holdover_phase(p)
    if want("transition") and not args.no_transition:
        transition(p, args)


def trusted_gps(gps, status):
    """(trusted GPS samples, whether flowtime is on GPS now)."""
    good = [r for r in gps if r.get("fit_published") == "true" and (num(r.get("sats_used")) or 0) >= 4
            and 0 < (num(r.get("bias_unc_ns")) or 0) <= 1e6]
    return good, bool(status) and status[-1].get("source") == "GPS"


def group_ready(p, timeout):
    """Marks this phone ready to move and waits for every phone still running. True for the one phone that tells you."""
    with GROUP_COND:
        GROUP["ready"].add(p.serial)
        GROUP_COND.notify_all()
    end = time.time() + timeout
    with GROUP_COND:
        while not GROUP["active"] <= GROUP["ready"] and time.time() < end:
            p.check()
            GROUP_COND.wait(1)
        first, GROUP["told"] = not GROUP["told"], True
    return first


def transition(p, args):
    """BL-015 the real way: a trusted GPS clock outdoors, then carried into the shielded room so satellites vanish.
    The gate must refuse the reports that lose their uncertainty (or hold over), never fit them."""
    p.network(True)
    p.location(True)
    ph = p.start_run("transition")

    def ready(elapsed):
        good, on_gps = trusted_gps(p.live(ph["run"], "gps"), p.live(ph["run"], "status"))
        if len(good) >= TRUST_N and on_gps:
            return True

    ok, took = p.watch(TRANSITION_FIX_S, "a trusted GPS clock outdoors", ready,
                       f"{TRUST_N} trusted GPS samples and flowtime on GPS")
    if not ok and not DRY:
        p.note(f"transition: no trusted GPS clock after {took:.0f} s; moving anyway, the verdict may be inconclusive")
    if group_ready(p, TRANSITION_FIX_S + 120):
        notify("every phone has a trusted GPS clock (or gave up): carry the phones" +
               (" (unplugged)" if args.unplugged else " and laptop, still on USB,") +
               " into the shielded room NOW")
    ph["moved_ns"] = p.uptime_ns()
    p.save()
    p.no_retry = args.unplugged

    def window(hi, final):
        """Judged from the move: any bad fit fails; the gate count starts when satellites drop under 4."""
        diag, gps = p.live(ph["run"], "diag"), p.live(ph["run"], "gps")
        lo = ph["moved_ns"]
        v, _ = judge_blackout(diag, gps, lo, hi, final)
        if v and v.startswith("FAIL"):
            return v, True
        lost = next((num(r["arrival_boot_ns"]) for r in diag if (num(r.get("arrival_boot_ns")) or 0) >= lo
                     and (num(r.get("sats_used")) or 0) < 4), None)
        if lost is None:
            if not final:
                return None, False
            lost = lo + args.carry * 1e9
        ph["lost_ns"] = int(lost)
        return judge_blackout(diag, gps, int(lost), hi, final)

    def until(elapsed):
        if args.unplugged:
            return None          # judged at the end: after a replug the newest rows are from outside the room
        now = p.uptime_ns()
        v, settled = window(now, False)
        if settled:
            ph["window_end_ns"] = now
            return v

    verdict, took = p.watch(args.carry + BLACKOUT_S, "satellites lost in the room", until,
                            "a bad fit is seen, or the gate is refusing (180 s, 150 zero-sat reports)")
    p.no_retry = False
    if args.unplugged:
        notify(f"transition over on {p.name}: bring the phones back and replug (waiting up to {args.reconnect_min} min)")
    if not p.wait_present(args.reconnect_min * 60 if args.unplugged else RETRY_FOR_S):
        raise Gone("not reconnected; the run is still going on the phone, at volume 0")
    if not DRY:
        end = ph.get("window_end_ns") or min(p.uptime_ns(), ph["moved_ns"] + int((args.carry + BLACKOUT_S) * 1e9))
        if verdict is None:
            verdict = window(end, True)[0]
        status = [r for r in p.live(ph["run"], "status") if (num(r.get("boot_ns")) or 0) <= end]
        if status:
            last = status[-1]
            err = num(last.get("err_ns"))
            verdict += f"; clock at end: {last.get('source') or 'none'}, error {'?' if err is None else f'{err / 1e6:.2f} ms'}"
    ph["done"] = True
    p.close_app()
    p.result("BL-015 transition", verdict or "(dry run)", took)


# --- analysis ------------------------------------------------------------------------------------------------------
def parse_csv(text):
    return [r for r in csv.DictReader(io.StringIO(text, newline="")) if None not in r and None not in r.values()]   # half-written rows dropped


def rows(p, run, key):
    try:
        with open(os.path.join(p.dir, f"{run}-{LOGS[key]}"), newline="", errors="replace") as f:
            return parse_csv(f.read())
    except OSError:
        return []


def num(v):
    try:
        x = float(v)
        return x if x == x else None
    except (TypeError, ValueError):
        return None


def judge_blackout(diag, gps, lo, hi, final):
    """(verdict, settled). With final False, settled means more waiting can't usefully change the verdict."""
    span = max(0.0, (hi - lo) / 1e9)
    inside = lambda r, k: lo <= (num(r.get(k)) or -1) <= hi
    diag = [r for r in diag if inside(r, "arrival_boot_ns")]
    gps = [r for r in gps if inside(r, "boot_ns")]
    unsure = lambda r: not 0 < (num(r.get("bias_unc_ns")) or 0) <= 1e6
    accepted = [r for r in diag if r.get("verdict", "").startswith("accepted")]
    bad, bad_diag = [r for r in gps if unsure(r)], [r for r in accepted if unsure(r)]
    no_sats = max([r for r in accepted if num(r.get("sats_used")) == 0], [r for r in gps if num(r.get("sats_used")) == 0], key=len)
    zero = [r for r in diag if num(r.get("sats_used")) == 0 and r.get("has_full_bias") == "true"]
    old_gate = sum(1 for r in diag if r.get("verdict") == "no_sats_in_use_no_bias_unc")
    new_gate = sum(1 for r in diag if r.get("verdict") == "start_gate")
    lit = sum(1 for r in diag if (num(r.get("sats_used")) or 0) >= 4)
    facts = f"rows {len(diag)}, zero-sat with full bias {len(zero)} (refused: old gate {old_gate}, start gate {new_gate}), fitted {len(gps)}"
    if bad or bad_diag:
        return f"FAIL: {max(len(bad), len(bad_diag))} fit(s) from a report with no or over-1-ms uncertainty; {facts}", True
    if not final and span < BLACKOUT_MIN_S:
        return None, False
    if len(diag) < 0.8 * span or span < BLACKOUT_MIN_S:
        return f"inconclusive: too little data for {span:.0f} s; {facts}", final
    if lit > 0.1 * len(diag):
        return f"inconclusive: room not dark (4+ sats in {lit} rows); {facts}", final or lit > 0.5 * len(diag)
    if no_sats:
        return f"inconclusive: {len(no_sats)} fit(s) with no satellite in use but an uncertainty, inspect; {facts}", True
    if len(zero) < GATE_REPORTS:
        return f"inconclusive: gate hardly tried; {facts}", final
    return f"PASS: no fit from a bad report; {facts}", True


def fix_times(ph, diag, gps):
    t0 = ph["launch_boot_ns"]

    def after(rs, key, test):
        t = next((num(r[key]) for r in rs if num(r.get(key)) and test(r)), None)
        return None if t is None else (t - t0) / 1e9

    return {"full": after(diag, "arrival_boot_ns", lambda r: r.get("has_full_bias") == "true"),
            "four": after(diag, "arrival_boot_ns", lambda r: (num(r.get("sats_used")) or 0) >= 4),
            "fit": after(gps, "boot_ns", lambda r: True)}


def first_fix(ph, diag, gps):
    f = fix_times(ph, diag, gps)
    show = lambda v: "never" if v is None else f"{v:.0f} s"
    s = f"full bias {show(f['full'])}, 4 sats {show(f['four'])}, first fit {show(f['fit'])}"
    if f["fit"] is None or f["four"] is None:
        s = "inconclusive: no full fix; " + s
    if ph["label"].startswith("cold") and f["four"] is not None and f["four"] < 8:
        s += "; COLD START NOT CONFIRMED (fix too fast)"
    if ph.get("aiding"):
        s += "; " + ph["aiding"]
    return s


def slips(ph, gps):
    """One entry per stretch with satellites on. A stretch has moved if either end of it is away from the first one."""
    edges = [0] + [t["on_ns"] for t in ph.get("toggles", [])] + [float("inf")]
    out, ref = [], None
    for a, b in zip(edges, edges[1:]):
        seg = [r for r in gps if a <= (num(r.get("boot_ns")) or -1) < b and num(r.get("utc_minus_boot_ns")) is not None]
        if len(seg) < 5:
            out.append({"n": len(seg), "moved": False, "text": f"{len(seg)} samples"})
            continue

        def end(part):
            return (statistics.median(num(r["arrival_minus_stamp_ns"]) or 0 for r in part) / 1e6,
                    statistics.median(int(r["utc_minus_boot_ns"]) for r in part) / 1e6)

        ref = ref or end(seg[-10:])
        moves = [(d - ref[0], o - ref[1]) for d, o in (end(seg[:10]), end(seg[-10:]))]
        delay, off = max(moves, key=lambda m: abs(m[1]))      # BL-106: only the UTC-boot move fails; the app ignores stamp-only jitter
        out.append({"n": len(seg), "moved": abs(off) > 100,
                    "text": f"arrival-stamp moved {delay:+.0f} ms, UTC-boot {off:+.0f} ms"})
    return out


def offsets(rs, column, per_us):
    return sorted(v / per_us for v in (num(r.get(column)) for r in rs) if v is not None)


def matching(events, pattern):
    return [r.get("text", "") for r in events if re.search(pattern, f"{r.get('text', '')} {r.get('detail', '')}", re.I)]


def summarise(p, mode):
    """One line per phase. A phase that was cut short is judged here from whatever was pulled."""
    out = [f"{p.name}: {line}" for line in p.state["results"]]
    for ph in p.state["phases"]:
        if ph.get("done"):
            continue
        diag, gps = rows(p, ph["run"], "diag"), rows(p, ph["run"], "gps")
        if mode == "blackout" and ph.get("window_start_ns"):
            out.append(f"{p.name}: BL-015 (cut short) {judge_blackout(diag, gps, ph['window_start_ns'], ph['window_end_ns'], True)[0]}")
        elif mode in ("balcony", "transition"):
            out.append(f"{p.name}: {ph['label']} (cut short) {first_fix(ph, diag, gps)}")
    if not out:
        out.append(f"{p.name}: inconclusive: no phase ran")
    out += [f"{p.name}: note: {n}" for n in p.state["notes"]]
    return "\n".join(out)


def ttf_table(phones):
    """One line per phone per run: seconds from launch to full bias, 4 sats, first fit, trusted GPS, flowtime on GPS."""
    head = f"{'phone':<13} {'phase':<16} {'start':<12} {'bias':>6} {'4sats':>6} {'fit':>6} {'trust':>6} {'onGPS':>6}"
    lines = []
    show = lambda v: "-" if v is None else f"{v:.0f}"
    for p in phones:
        for ph in p.state["phases"]:
            if "launch_boot_ns" not in ph or ph.get("run", "").startswith("run-<"):
                continue
            diag, gps, status = rows(p, ph["run"], "diag"), rows(p, ph["run"], "gps"), rows(p, ph["run"], "status")
            f = fix_times(ph, diag, gps)
            t0 = ph["launch_boot_ns"]
            good = trusted_gps(gps, [])[0]
            trust = (num(good[TRUST_N - 1]["boot_ns"]) - t0) / 1e9 if len(good) >= TRUST_N else None
            # BL-095: a saved fit restored at start also reads source GPS; only count it once a live fit was published this run
            live0 = min((num(r["boot_ns"]) for r in gps if r.get("fit_published") == "true" and num(r.get("boot_ns"))), default=None)
            on = next(((num(r["boot_ns"]) - t0) / 1e9 for r in status if r.get("source") == "GPS" and num(r.get("boot_ns"))
                       and live0 is not None and num(r["boot_ns"]) >= live0), None)
            kind = START_TYPE.get(ph["label"], "?")
            if ph["label"].startswith("cold") and f["four"] is not None and f["four"] < 8:
                kind += "?"          # too fast for a real cold start
            lines.append(f"{p.name:<13} {ph['label']:<16} {kind:<12} {show(f['full']):>6} {show(f['four']):>6} "
                         f"{show(f['fit']):>6} {show(trust):>6} {show(on):>6}")
    if not lines:
        return ""
    return ("\nTime from launch, s (trust = " + str(TRUST_N) + "th trusted GPS sample; onGPS = flowtime first on GPS; "
            "'?' = cold start not confirmed)\n" + head + "\n" + "\n".join(lines))


# --- the session ---------------------------------------------------------------------------------------------------
def worker(p, mode, args):
    try:
        if not p.wait_present():
            p.note("missing: gave up")
            early(p.name, "phone missing, not tested")
            return
        problems, fatal = p.preflight(mode, fix=not PREFLIGHT_ONLY)
        if fatal:
            p.note("not launched: pre-flight failed (see the PRE-FLIGHT ABORT line)")
            early(p.name, "pre-flight failed: " + "; ".join(fatal))
            return
        if problems and not PREFLIGHT_ONLY:
            say(p.name, "EARLY-WARN: pre-flight: " + "; ".join(problems))
        p.expect_sats = mode == "balcony"
        p.snapshot()
        if p.serial in BT_OFF and not PREFLIGHT_ONLY:
            p.state["saved"]["bt"] = p.sh("settings get global bluetooth_on").strip()
            p.save()
            p.sh("cmd bluetooth_manager disable")
            p.note(f"Bluetooth turned off for this run (was {'on' if p.state['saved']['bt'] == '1' else 'off'}); restored on exit")
        p.mute()
        p.sh("svc power stayon usb")
        p.sh(f"settings put system screen_off_timeout {SCREEN_OFF_MS}")
        if not PREFLIGHT_ONLY:
            p.inapp()
        if "features" not in p.state["saved"]:
            p.state["saved"]["features"] = p.read_features()
        p.save()
        if p.state["saved"]["features"] is None:
            p.note("couldn't read the Test features switch: it will be left on")
        {"blackout": blackout, "balcony": balcony, "transition": transition}[mode](p, args)
    except (Abort, Gone) as e:
        p.note(f"ended early: {e}")
        early(p.name, f"ended early: {e}")
    except Exception as e:                      # still restore
        p.note(f"ended early, unexpected: {type(e).__name__}: {e}")
        early(p.name, f"crashed: {type(e).__name__}: {e}")
    finally:
        with GROUP_COND:                        # a phone that stopped never holds up the others' move
            GROUP["active"].discard(p.serial)
            GROUP_COND.notify_all()
        for what, step in (("restore", p.restore), ("pull", p.pull)):     # restore first: it also ends the run, so its logs are whole
            try:
                step()
            except Exception as e:
                p.alert(f"{what} failed: {e}")


def find_phones(only):
    """USB phones, waiting for missing or unauthorised ones: alert, retry every 30 s for 90 s."""
    end = time.time() + RETRY_FOR_S
    while True:
        found = devices()
        ready = {s: m for s, (st, m, usb) in found.items() if st == "device" and usb and (not only or s in only)}
        problems = [f"{s} is {st}" for s, (st, m, usb) in found.items() if st != "device" and (not only or s in only)]
        problems += [f"{s} is not on USB: ignored" for s, (st, m, usb) in found.items() if not usb]
        missing = [s for s in only if s not in ready] if only else [n for m, n in EXPECTED.items() if m not in ready.values()]
        if not missing or time.time() >= end or STOP.is_set():
            if missing:
                alert("laptop", f"going on without: {', '.join(missing)}")
                early("laptop", f"going on without: {', '.join(missing)}")
            return ready
        alert("laptop", f"missing: {', '.join(missing)} {'; '.join(problems)} (retry in {RETRY_S} s)")
        STOP.wait(RETRY_S)


def on_signal(signum, frame):
    if not STOP.is_set():
        STOP.set()
        say("laptop", "stopping: restoring the phones, please wait (more Ctrl-C is ignored)")


def finish(phones, mode, out):
    text = "\n".join(summarise(p, mode) for p in phones)
    text += ttf_table(phones)
    session_path = os.path.join(out, "session.json")
    try:
        with open(session_path) as f:
            session = json.load(f)
        if "ntp_end" not in session:
            session["ntp_end"] = laptop_ntp()
            with open(session_path, "w") as f:
                json.dump(session, f)
        text += f"\nLaptop clock: start {session.get('ntp_start', '?')}\nLaptop clock: end   {session['ntp_end']}"
    except (OSError, ValueError):
        pass
    with open(os.path.join(out, "summary.txt"), "w") as f:
        f.write(text + "\n")
    print(f"\n{text}\nResults: {out}")
    left = [p.name for p in phones if p.state["saved"] and not p.state["restored"]]
    if left:
        alert("laptop", f"not fully restored: {', '.join(left)}. Run: python3 {os.path.abspath(__file__)} collect {out}")
    return 1 if left else 0


def collect(out):
    with open(os.path.join(out, "session.json")) as f:
        session = json.load(f)
    phones = []
    for d in sorted(os.listdir(out)):
        path = os.path.join(out, d, "state.json")
        if not os.path.exists(path):
            continue
        with open(path) as f:
            st = json.load(f)
        p = Phone(st["serial"], st["model"], out, float("inf"), True)
        p.state = st
        p.restoring = True
        try:
            if not st["restored"]:
                p.restore()
            p.pull()
        except Exception as e:
            p.alert(f"collect failed: {e}")
        phones.append(p)
    return finish(phones, session["mode"], out)


def main():
    global DRY, VERBOSE, PREFLIGHT_ONLY
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("mode", choices=("blackout", "balcony", "transition", "collect"))
    ap.add_argument("dir", nargs="?", help="results folder, for collect")
    ap.add_argument("--dry-run", action="store_true", help="print the planned steps for one phone; run no adb command")
    ap.add_argument("-v", "--verbose", action="store_true", help="print every step, not just results and alerts")
    ap.add_argument("--manual-start", action="store_true", help="wait for you to tap START RUN instead of tapping it")
    ap.add_argument("--serials", help="comma-separated adb serials; default every USB phone")
    ap.add_argument("--unplugged", action="store_true", help="blackout/transition: phones leave USB in the room")
    ap.add_argument("--carry", type=int, default=90, help="blackout --unplugged: seconds to get into the room")
    ap.add_argument("--reconnect-min", type=int, default=15, help="blackout --unplugged: minutes to wait for the replug")
    ap.add_argument("--cap-min", type=int, help="overall time cap; default 35 (blackout, transition) or 100 (balcony)")
    ap.add_argument("--no-transition", action="store_true", help="balcony: skip the closing fix-then-shielded-room phase")
    ap.add_argument("--extras", help="GNSS A/B arms on every launch, e.g. abNetAid=true,abAssist=true,abFewSat=true (set false again on restore)")
    ap.add_argument("--phases", help="balcony: run only these phases, comma-separated (e.g. cold-assisted)")
    ap.add_argument("--bt-off", help="comma-separated serials: Bluetooth off for the run, back on at exit (Ctrl-C too)")
    ap.add_argument("--preflight-only", action="store_true", help="BL-082: print each phone's pre-flight line (no fixes, no launch) and stop")
    args = ap.parse_args()
    PREFLIGHT_ONLY = args.preflight_only
    global AB_EXTRAS, AB_RESET, BT_OFF, PHASES
    if args.extras:
        keys = {"abassist": "abAssist", "abnetaid": "abNetAid", "abfewsat": "abFewSat"}
        for kv in args.extras.split(","):
            k, _, v = kv.strip().partition("=")
            if k.lower() not in keys or v.lower() not in ("true", "false"):
                ap.error(f"--extras: expected abAssist|abNetAid|abFewSat=true|false, got {kv!r}")
            AB_EXTRAS += f" --ez {keys[k.lower()]} {v.lower()}"
            AB_RESET += f" --ez {keys[k.lower()]} false"
    if args.bt_off:
        BT_OFF = set(args.bt_off.split(","))
    if args.phases:
        PHASES = set(x.strip() for x in args.phases.split(","))
        bad = PHASES - set(BALCONY_PHASES)
        if bad or args.mode != "balcony":
            ap.error(f"--phases: balcony only, one or more of {','.join(BALCONY_PHASES)}")
    DRY, VERBOSE = args.dry_run, args.verbose
    for s in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(s, on_signal)
    if args.mode == "collect":
        if not args.dir:
            ap.error("collect needs the results folder")
        if DRY:
            print("collect: for each phone in DIR: wait for it (30 s steps, 90 s), pull new run logs, restore settings, analyse")
            return 0
        return collect(args.dir)
    cap = (args.cap_min or (100 if args.mode == "balcony" else 35)) * 60
    out = os.path.join(RESULTS_ROOT, f"{args.mode}-{time.strftime('%Y%m%d-%H%M%S')}")
    if DRY:
        print(f"DRY RUN {args.mode}: no adb command is run. Phones expected: {', '.join(EXPECTED.values())} (run in parallel).")
        print(f"Results would go to {out}; time cap {cap // 60} min. Steps for one phone:")
        p = Phone("<serial>", "Pixel_10_Pro", out, float("inf"), args.manual_start)
        GROUP["active"].add(p.serial)
        worker(p, args.mode, args)
        print("Then: analyse the pulled logs and write summary.txt.")
        return 0
    found = find_phones(args.serials.split(",") if args.serials else None)
    if not found:
        alert("laptop", "no usable phone")
        return 1
    if PREFLIGHT_ONLY:
        for s_, m_ in found.items():
            Phone(s_, m_, out, float("inf"), True).preflight(args.mode, fix=False)
        return 0
    os.makedirs(out, exist_ok=True)
    ntp_start = laptop_ntp()
    say("laptop", "clock: " + ntp_start)
    with open(os.path.join(out, "session.json"), "w") as f:
        json.dump({"mode": args.mode, "ntp_start": ntp_start}, f)
    deadline = time.time() + cap
    phones = [Phone(s, m, out, deadline, args.manual_start) for s, m in found.items()]
    GROUP["active"].update(p.serial for p in phones)
    threads = [threading.Thread(target=worker, args=(p, args.mode, args), daemon=True) for p in phones]
    for t in threads:
        t.start()
    hard = deadline + 600          # restoring and pulling after the cap
    for t in threads:
        while t.is_alive() and time.time() < hard:
            t.join(1)
    if any(t.is_alive() for t in threads):
        alert("laptop", "hard time limit: giving up on a phone")
    return finish(phones, args.mode, out)


if __name__ == "__main__":
    sys.exit(main())
