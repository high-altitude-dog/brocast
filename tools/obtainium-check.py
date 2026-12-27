#!/usr/bin/env python3
"""Which of our GitHub releases would Obtainium offer, with its normal settings?
  tools/obtainium-check.py            as GitHub is now
  tools/obtainium-check.py v0.3.0     if a release with this tag and one APK were published now; exit 1 if it wouldn't be the one offered
  tools/obtainium-check.py --live v0.3.0   just after publishing: waits up to a minute for GitHub's list to have it; exit 1 if it never does
The rules are Obtainium's own (lib/app_sources/github.dart and lib/services/version_service.dart, read 27 Dec 2026): releases are ordered by the longest
version shape their tags have in common, else by date; pre-releases and drafts are left out; the first one with an APK is offered."""
import functools, json, re, sys, time, urllib.request

REPO = "high-altitude-dog/brocast"


def shapes():
    out = []
    for basic in (r"[0-9]+", r"[0-9]+\.[0-9]+", r"[0-9]+\.[0-9]+\.[0-9]+", r"[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+"):
        out.append(basic)
        for pre in ("-", r"\+"):
            for suffix in ("alpha", "beta", "rc", "pre", "dev", "snapshot", "nightly", "ose", "[0-9]+"):
                out += [basic + suffix, basic + pre + suffix]
                for last in (r"\+[0-9]+", "[0-9]+"):
                    out += [basic + suffix + last, basic + pre + suffix + last]
    return list(dict.fromkeys(out))


SHAPES = shapes()


def parts(text):
    return [(0, int(x), "") if x.isdigit() else (1, 0, x) for x in re.findall(r"\d+|\D+", text)]


def order(a, b):
    x, y = a["tag_name"], b["tag_name"]
    common = [s for s in SHAPES if re.search(s, x) and re.search(s, y)]
    if common:
        s = max(common, key=len)
        p, q = parts(re.search(s, x)[0]), parts(re.search(s, y)[0])
    else:
        p, q = a["published_at"], b["published_at"]
    return (p > q) - (p < q)


def offered(releases):
    """The tag offered. Releases that tie stay in GitHub's order, newest first, and are then turned round: of two equal ones the older is offered."""
    for r in reversed(sorted(releases, key=functools.cmp_to_key(order))):
        apks = [a for a in r["assets"] if a["name"].lower().endswith(".apk")]
        if apks and not r["prerelease"] and not r["draft"]:
            return r["tag_name"], len(apks)
    return None, 0


def live(tag):
    """GitHub's list can be behind by some seconds after a release."""
    end = time.time() + 60
    while True:
        got = offered(fetch())
        if got == (tag, 1):
            return print("Obtainium offers %s" % tag)
        if time.time() > end:
            sys.exit("a minute after publishing Obtainium offers %s with %d APKs, not %s" % (got + (tag,)))
        time.sleep(5)


def fetch():
    # GitHub gives the same answer to everyone for a minute; the time in the address asks for a new one.
    with urllib.request.urlopen("https://api.github.com/repos/%s/releases?per_page=100&now=%d" % (REPO, time.time()), timeout=30) as f:
        return json.load(f)


def main():
    if sys.argv[1:2] == ["--live"]:
        return live(sys.argv[2])
    releases = fetch()
    new = sys.argv[1] if len(sys.argv) > 1 else None
    if new:
        if any(r["tag_name"] == new for r in releases):
            sys.exit("there is a release %s already" % new)
        releases.insert(0, {"tag_name": new, "published_at": "9999", "prerelease": False, "draft": False, "assets": [{"name": "brocast.apk"}]})
    tag, apks = offered(releases)
    print("Obtainium offers %s%s" % (tag, "" if apks == 1 else ", with %d APKs to choose from" % apks))
    if new and tag != new:
        sys.exit("%s would stay hidden behind %s: mark that one as a pre-release" % (new, tag))
    if apks != 1:
        sys.exit("there must be exactly one APK")


if __name__ == "__main__":
    main()
