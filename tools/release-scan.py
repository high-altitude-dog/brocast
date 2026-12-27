#!/usr/bin/env python3
"""Is this APK safe to publish? Run it on every APK before it goes on GitHub or a store: tools/release-scan.py file.apk [more words to look for]
It looks for the values in android/local.properties, for private keys and for this computer's user name. It names what it finds and where, never the value."""
import os, re, sys, zipfile

here = os.path.dirname(os.path.abspath(__file__))
props = os.path.join(here, "..", "android", "local.properties")
want = {"a private key": re.compile(rb"BEGIN [A-Z ]*PRIVATE KEY"), "this computer's user name": re.compile(re.escape(os.path.basename(os.path.expanduser("~")).encode()))}
if os.path.exists(props):
    for line in open(props, encoding="utf-8"):
        k, eq, v = line.strip().partition("=")
        v = v.strip().replace("\\:", ":").replace("\\=", "=")
        if not eq or k.startswith("#") or k == "sdk.dir" or len(v) < 6: continue
        want["local.properties: " + k] = re.compile(re.escape(v.rstrip("/").encode()))
        host = re.search(r"://([^/:?]+)", v)
        if host and re.fullmatch(r"[0-9.]+", host[1]): want["the address in " + k] = re.compile(re.escape(host[1].encode()))
for w in sys.argv[2:]: want["the word given, no. %d" % (len(want))] = re.compile(re.escape(w.encode()))
bad = 0
with zipfile.ZipFile(sys.argv[1]) as z:
    for name in z.namelist():
        data = z.read(name)
        for what, rx in want.items():
            if rx.search(data): bad += 1; print("FOUND %s in %s" % (what, name))
print("%d things looked for, %d found. %s" % (len(want), bad, "Don't publish it." if bad else "Nothing private found."))
sys.exit(1 if bad else 0)
