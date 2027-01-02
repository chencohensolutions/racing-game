#!/usr/bin/env bash
# Starts the game on a running emulator or phone and saves pictures of it, to check how it looks.
#   tools/emulator/screenshots.sh racing-game.apk pictures
set -euo pipefail
apk="$1"
out="$2"
mkdir -p "$out"
trap 'adb logcat -d > "$out/log.txt" || true' EXIT
adb install -r "$apk"
adb logcat -c
adb shell am start -W -n com.racinggame.app/.MainActivity
size="$(adb shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+')"
a="${size%x*}"; b="${size#*x}"
w=$(( a > b ? a : b )); h=$(( a > b ? b : a ))
picture() { adb exec-out screencap -p > "$out/$1.png"; }

# A slow emulator needs a while to load. Touch nothing before that.
for _ in $(seq 1 90); do adb logcat -d -s Racing:I | grep Ready > /dev/null && break; sleep 1; done
adb logcat -d -s Racing:I | grep Ready
sleep 1; picture 1-home
adb shell input tap $((w * 9 / 40)) $((h * 2 / 5))
sleep 7; picture 2-racing
adb shell input swipe $((w / 4)) $((h / 2)) $((w / 4 + 150)) $((h / 2)) 2500 & sleep 2; picture 3-steering; wait
adb shell input swipe $((w - 170)) $((h - 170)) $((w - 169)) $((h - 170)) 2500 & sleep 1.5; picture 4-boost; wait
sleep 12; picture 5-later
adb shell input keyevent KEYCODE_BACK; sleep 2; picture 6-paused
adb shell pidof com.racinggame.app
