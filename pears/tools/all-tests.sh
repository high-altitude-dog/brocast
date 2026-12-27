#!/bin/bash
# Every engine test that needs no internet, no phone and no sound, one after another. From pears/: bash tools/all-tests.sh [names]
# The tests build their own small network on this machine. A few make their music with ffmpeg.
cd "$(dirname "$0")/.."
command -v ffmpeg > /dev/null || { echo "EARLY-FAIL: ffmpeg is missing"; exit 1; }
T=("$@"); [ ${#T[@]} -eq 0 ] && T=($(ls tools/*-test.js | sed 's#tools/##; s#-test.js##'))
SET=$(mktemp --suffix=.opus); trap 'rm -f "$SET"' EXIT
ffmpeg -nostdin -v error -y -f lavfi -i "sine=440:duration=40:sample_rate=48000" -ac 2 -c:a libopus -b:a 96k "$SET"
bad=()
for t in "${T[@]}"; do
  a=$SECONDS
  arg=(); [ "$t" = proof ] && arg=("$SET")   # the one that wants a set to work on
  if timeout 240 node "tools/$t-test.js" "${arg[@]}" > "/tmp/brocast-$t.log" 2>&1; then echo "ok   $t ($((SECONDS - a)) s)"
  else echo "FAIL $t ($((SECONDS - a)) s)"; grep -E "FAIL|EARLY|Error" "/tmp/brocast-$t.log" | head -5 || true; tail -n 4 "/tmp/brocast-$t.log"; bad+=("$t"); fi
done
echo; [ ${#bad[@]} -eq 0 ] && echo "ALL PASSED, ${#T[@]} tests" || { echo "FAILED: ${bad[*]}"; exit 1; }
