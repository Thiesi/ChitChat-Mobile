#!/bin/bash
# Store screenshots (diagnostic branch only). 1080x2160 at 420 dpi, a quiet status bar at 6:42 PM, demo content only.
set -eux
adb root; adb wait-for-device
adb shell settings put global auto_time 0
adb shell settings put global auto_time_zone 0
adb shell setprop persist.sys.timezone Europe/London
adb shell date "$(date +%m%d)1842$(date +%Y).00"
adb shell wm size 1080x2160; adb shell wm density 420
# Screenshots only, never a test gate: a hung emulator launcher must not cover the app.
adb shell settings put global hide_error_dialogs 1
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
sleep 20
adb shell wm size; adb shell wm density
demo enter; demo clock -e hhmm 1842; demo battery -e level 100 -e plugged false
demo network -e wifi show -e level 4 -e fully true; demo network -e mobile hide; demo notifications -e visible false
sleep 3
out=0
for t in light pureBlack; do
  adb shell am instrument -w -e class io.github.thiesi.chitchat.theme.StoreScreenshotsTest#$t \
    de.networkxxiii.chitchat.debug.test/androidx.test.runner.AndroidJUnitRunner | tee -a store-out.txt
done
mkdir -p store-shots
adb pull /sdcard/Android/data/de.networkxxiii.chitchat.debug/files/store store-shots/ || out=1
mv store-out.txt store-shots/
ls -R store-shots
grep -q 'FAILURES\|Process crashed' store-shots/store-out.txt && out=1
exit $out
