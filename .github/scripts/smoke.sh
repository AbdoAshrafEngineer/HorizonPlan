#!/bin/bash
# Installs the optimised test APK over the debug build (its data stays, like on a real phone) and opens every page.
set -u
PKG=com.abdelrahmanashraf.horizonplan.debug
adb install -r app/build/outputs/apk/beta/app-beta.apk || exit 1
adb logcat -c
adb shell am start -W -n $PKG/com.abdelrahmanashraf.horizonplan.MainActivity || exit 1
sleep 6
mkdir -p screens
shot() { adb exec-out screencap -p > "screens/beta_$1.png"; }
SIZE=$(adb shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+'); W=${SIZE%x*}; H=${SIZE#*x}
shot 1
i=2
for n in 3 5 7 9 1; do                       # Week, Tasks, Insights, Settings, Today
  adb shell input tap $((W * n / 10)) $((H * 92 / 100)); sleep 3; shot $i; i=$((i + 1))
  if [ $n = 3 ]; then adb shell input tap $((W * 70 / 100)) $((H * 71 / 100)); sleep 5; fi   # "Plan my week": native solver
done
if adb logcat -d | grep -E "FATAL EXCEPTION|Fatal signal|Startup planning failed" -A 25; then echo "The optimised build crashed"; exit 1; fi
adb shell pidof $PKG || { echo "The app is not running"; exit 1; }
adb shell am start -W -S -n $PKG/com.abdelrahmanashraf.horizonplan.MainActivity | grep TotalTime
