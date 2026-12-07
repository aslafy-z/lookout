#!/bin/sh
# return.sh <name> <seconds away> [recents]: records a return to the app and names its frames.
# With Lookout in front on its content, takes the content reference, leaves with HOME, takes the
# launcher reference, stays away, then records while the task comes back (am start, or its card
# in Recents) and hands the recording to return-frames.py. Files go to build/return/.
# With the app lock on, a return within the chosen time must reach content and one after it
# must show no frame of content. Set ANDROID_SERIAL when several devices are attached.
set -eu
pkg=casa.nerds.lookout
name=$1
away=$2
how=${3:-start}
here=$(dirname "$0")
out=build/return
mkdir -p "$out"
adb exec-out screencap -p > "$out/$name-content.png"
adb shell input keyevent HOME
sleep 5
adb exec-out screencap -p > "$out/$name-launcher.png"
[ "$away" -gt 10 ] && sleep $((away - 10))
adb shell "screenrecord --bit-rate 16000000 --time-limit 15 /sdcard/$name.mp4" &
recorder=$!
sleep 5
if [ "$how" = recents ]; then
  adb shell input keyevent KEYCODE_APP_SWITCH
  sleep 3
  adb exec-out screencap -p > "$out/$name-recents.png"
  size=$(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p' | tail -n 1)
  adb shell input tap $((${size% *} / 2)) $((${size#* } / 2))
else
  adb shell am start -n $pkg/.MainActivity >/dev/null 2>&1
fi
wait $recorder
sleep 1
adb pull "/sdcard/$name.mp4" "$out/$name.mp4" >/dev/null
adb shell rm "/sdcard/$name.mp4"
"$here/return-frames.py" "$out/$name.mp4" "$out/$name-launcher.png" "$out/$name-content.png" "$out/$name-sheet.png"
