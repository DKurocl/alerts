#!/usr/bin/env bash
# Exercise the release-blocking transition on the same API 35 emulator as the theme check.
set -euo pipefail
pkg=ua.olex.alerts
adb shell svc wifi enable
adb shell svc data enable
adb shell am start -W -n "$pkg/.MeasureActivity" --es mode LIVE
for attempt in {1..30}; do
    adb shell dumpsys activity services "$pkg" > emulator-evidence/switch-live.txt
    if grep -q 'isForeground=true foregroundId=800' emulator-evidence/switch-live.txt; then break; fi
    sleep 1
done
grep -q 'isForeground=true foregroundId=800' emulator-evidence/switch-live.txt
adb shell am force-stop "$pkg"
adb logcat -b all -c
adb shell am start -W -n "$pkg/.MeasureActivity" --es mode SAVER
adb shell input keyevent KEYCODE_HOME
for attempt in {1..90}; do
    adb logcat -d -s AlertsPoll:I > emulator-evidence/switch-saver.txt
    if grep -q 'Saver worker finished' emulator-evidence/switch-saver.txt; then break; fi
    sleep 1
done
grep -q 'air request' emulator-evidence/switch-saver.txt
grep -q 'Saver worker finished' emulator-evidence/switch-saver.txt
adb logcat -d -b crash > emulator-evidence/switch-crash.txt
if grep -q "Process: $pkg," emulator-evidence/switch-crash.txt; then exit 1; fi
adb shell dumpsys activity services "$pkg" > emulator-evidence/switch-services.txt
if grep -q 'isForeground=true foregroundId=800' emulator-evidence/switch-services.txt; then exit 1; fi
