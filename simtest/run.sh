#!/bin/bash
# Compiles and runs simtest from the app folder, with the file list in SimTest.kt's header, so there is one list.
#   bash simtest/run.sh ~/kotlinc-2.4.20/kotlinc ~/Android/Sdk/platforms/android-35/android.jar
set -euo pipefail
K=$1; JAR=$2; OUT=${3:-$(mktemp -d)}
cd "$(dirname "$0")/.."
P=android/app/src/main/java/org/beachsync/proto
FILES=$(sed -n '4p' simtest/SimTest.kt | sed 's/.*-d \/tmp\/simtest //' | sed "s#\$P#$P#g")
bash "$K/bin/kotlinc" -nowarn -cp "$JAR" -d "$OUT" $FILES
java -cp "$OUT:$JAR:$K/lib/kotlin-stdlib.jar" SimTestKt | tee "$OUT/result.txt" | { grep -E "FAIL|ALL PASSED|FAILED" || true; }
grep -q "ALL PASSED" "$OUT/result.txt"
