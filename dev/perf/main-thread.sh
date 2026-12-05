#!/bin/sh
# main-thread.sh <seconds> [lines]: samples the running profile build (./gradlew assembleProfile)
# with simpleperf for that long, 1000 times a second, then prints the CPU each thread used
# (one sample is 1 ms) and where the main thread's went, callees included: the app's own
# functions and the frame, composition, layout, JSON and regex entry points.
# Use the app while it samples. Set ANDROID_SERIAL when several devices are attached.
set -eu
pkg=casa.nerds.lookout
seconds=$1
lines=${2:-40}
data=/data/local/tmp/lookout-perf.data
pid=$(adb shell pidof $pkg | tr -d '\r')
[ -n "$pid" ] || { echo "$pkg is not running" >&2; exit 1; }
adb shell "simpleperf record --app $pkg -e cpu-clock -f 1000 -g --duration $seconds -o $data" >/dev/null 2>&1
echo "== CPU by thread"
adb shell "simpleperf report -i $data --sort comm 2>/dev/null" | sed -n '/^Samples/,$p' | head -n 14
echo "== main thread, callees included"
adb shell "simpleperf report -i $data --tids $pid --children --sort symbol 2>/dev/null" |
  grep -E "^Samples|casa\.nerds\.lookout|Choreographer\.doFrame|Recomposer\.performRecompose|measureAndLayout|dispatchDraw|kotlinx\.serialization\.json\.Json\.|kotlin\.text\.Regex\." |
  head -n "$lines"
adb shell rm $data
