#!/bin/sh
# Signs a release APK by hand with the key on a stick, checks it, and prints its hash (BL-200). It builds, publishes and installs nothing.
#   1. android/version.properties: raise code by one, set the name.
#   2. cd android && ./gradlew assembleRelease -PunsignedRelease
#   3. tools/sign-release.sh /path/to/keystore [ALIAS]        asks for the password; it's never an argument or a file
# The result is brocast-<name>.apk in the folder RELEASE_OUT, or the current one. A line for it goes in android/releases.txt: commit that.
set -eu
[ $# -ge 1 ] || { sed -n '2,6p' "$0"; exit 1; }
stop() { echo "Stopped: $1" >&2; exit 1; }
STORE=$1
ALIAS=${2:-}
OUT=${RELEASE_OUT:-$(pwd)}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
APK="$ROOT/android/app/build/outputs/apk/release/app-release-unsigned.apk"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
[ -x "$BT/apksigner" ] || stop "no apksigner in $SDK/build-tools"
[ -f "$STORE" ] || stop "no keystore at $STORE"
[ -f "$APK" ] || stop "no unsigned APK. Build it with: cd android && ./gradlew assembleRelease -PunsignedRelease"

# What the APK itself says it is, not what version.properties says now.
BADGE=$("$BT/aapt2" dump badging "$APK" | head -1)
CODE=$(echo "$BADGE" | sed -n "s/.* versionCode='\([0-9]*\)'.*/\1/p")
NAME=$(echo "$BADGE" | sed -n "s/.* versionName='\([^']*\)'.*/\1/p")
[ -n "$CODE" ] && [ -n "$NAME" ] || stop "can't read the version of the APK"
echo "$NAME" | grep -Eq '^[0-9A-Za-z][0-9A-Za-z.-]{0,30}$' || stop "version name $NAME: letters, digits, dots and dashes only"
LAST=$(grep -v '^#' "$ROOT/android/releases.txt" | awk 'NF { if ($1 + 0 > m) m = $1 + 0 } END { print m + 0 }')
[ "$CODE" -gt "$LAST" ] || stop "version code $CODE isn't higher than the last release's, $LAST. Raise it in android/version.properties and build again."
"$BT/aapt2" dump badging "$APK" | grep -q '^application-debuggable' && stop "this is a debuggable build"

NEW="$OUT/brocast-$NAME.apk"
[ ! -e "$NEW" ] || stop "$NEW exists already"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
"$BT/zipalign" -P 16 -f 4 "$APK" "$TMP/aligned.apk"
"$BT/apksigner" sign --ks "$STORE" ${ALIAS:+--ks-key-alias "$ALIAS"} --out "$TMP/signed.apk" "$TMP/aligned.apk"

# Signed by the key listeners' phones know? Any other would make them uninstall.
WANT=$(tr -d ' \n' < "$ROOT/android/release-cert.sha256")
GOT=$("$BT/apksigner" verify --print-certs "$TMP/signed.apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
[ "$GOT" = "$WANT" ] || stop "signed with another certificate ($GOT). Phones that have Brocast would refuse it."
mv "$TMP/signed.apk" "$NEW"
SUM=$(sha256sum "$NEW" | cut -d' ' -f1)
echo "$CODE $NAME $(date +%F) $SUM" >> "$ROOT/android/releases.txt"
echo "Ready: $NEW"
echo "Version $NAME, code $CODE"
echo "SHA-256 $SUM"
