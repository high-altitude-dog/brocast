#!/bin/sh
# Publishes a release on GitHub in the shape that Obtainium and a plain download both need. It builds nothing.
#   1. android/version.properties: raise code by one, set the name to three numbers. Commit.
#   2. cd android && ./gradlew assembleRelease -Ppublic
#   3. tools/publish-release.sh NOTES.md            checks everything, publishes nothing
#      tools/publish-release.sh NOTES.md --publish  writes the line in android/releases.txt, commits, pushes and publishes
# Why the shape matters: Obtainium orders releases by the number in the tag, and compares it with the version inside the app. So the tag is v and the
# app's own version, there is one APK, and dated tags (prototype-2026-12-27) are marked as pre-releases: it takes 2026 for a higher version than 0.2.
set -eu
[ $# -ge 1 ] || { sed -n '2,8p' "$0"; exit 1; }
stop() { echo "Stopped: $1" >&2; exit 1; }
NOTES=$(realpath "$1"); GO=${2:-}
[ -s "$NOTES" ] || stop "no notes at $1"
ROOT=$(cd "$(dirname "$0")/.." && pwd); cd "$ROOT"
APK=${APK:-android/app/build/outputs/apk/release/app-release.apk}
[ -f "$APK" ] || stop "no APK at $APK. Build it with: cd android && ./gradlew assembleRelease -Ppublic"
BT=$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/* 2>/dev/null | sort -V | tail -1)
BADGE=$("$BT/aapt2" dump badging "$APK")
CODE=$(echo "$BADGE" | sed -n "1s/.* versionCode='\([0-9]*\)'.*/\1/p"); NAME=$(echo "$BADGE" | sed -n "1s/.* versionName='\([^']*\)'.*/\1/p")
echo "$NAME" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || stop "the version name is $NAME. It must be three numbers, such as 0.2.0"
grep -qx "name=$NAME" android/version.properties && grep -qx "code=$CODE" android/version.properties || stop "the APK is $NAME ($CODE), version.properties says otherwise. Build again."
LAST=$(grep -v '^#' android/releases.txt | awk 'NF { if ($1 + 0 > m) m = $1 + 0 } END { print m + 0 }')
[ "$CODE" -gt "$LAST" ] || stop "version code $CODE isn't higher than the last release's, $LAST"
echo "$BADGE" | grep -q '^application-debuggable' && stop "this is a debuggable build"
WANT=$(tr -d ' \n' < android/release-cert.sha256); GOT=$("$BT/apksigner" verify --print-certs "$APK" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
[ "$GOT" = "$WANT" ] || stop "signed with another certificate. Phones that have Brocast would refuse it."
python3 -I tools/release-scan.py "$APK" || stop "it holds something private. Was it built with -Ppublic?"
TAG=v$NAME
python3 -I tools/obtainium-check.py "$TAG" || stop "Obtainium wouldn't offer $TAG"
[ "$(git branch --show-current)" ] || stop "not on a branch"
[ -z "$(git status --porcelain)" ] || stop "there are changes that aren't committed"
SUM=$(sha256sum "$APK" | cut -d' ' -f1)
echo "Ready: $TAG, version code $CODE, $(($(stat -c %s "$APK") / 1000000)) MB, SHA-256 $SUM"
[ "$GO" = --publish ] || { echo "Nothing published. Add --publish to do it."; exit 0; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
cp "$APK" "$TMP/brocast-$NAME.apk"
echo "$CODE $NAME $(date +%F) $SUM" >> android/releases.txt
git add android/releases.txt; git commit -q -m "Release $NAME"
git push -q origin HEAD
gh release create "$TAG" "$TMP/brocast-$NAME.apk" --target "$(git rev-parse HEAD)" --title "Brocast $NAME" --notes-file "$NOTES" --latest
python3 -I tools/obtainium-check.py --live "$TAG"
