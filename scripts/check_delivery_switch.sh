#!/usr/bin/env bash
# Exercise the release-blocking transition on the same API 35 emulator as the theme check.
set -euo pipefail
pkg=ua.olex.alerts
# The preceding offline editor test may leave this process in source backoff.
# Start Live in a fresh process, then keep it running through the switch to Saver.
adb shell am force-stop "$pkg"
adb shell svc wifi enable
adb shell svc data enable
adb logcat -b all -c
adb shell am start -W -n "$pkg/.MeasureActivity" --es mode LIVE
for attempt in {1..30}; do
    adb shell dumpsys activity services "$pkg" > emulator-evidence/switch-live.txt
    if grep -q 'isForeground=true foregroundId=800' emulator-evidence/switch-live.txt; then break; fi
    sleep 1
done
grep -q 'isForeground=true foregroundId=800' emulator-evidence/switch-live.txt
# Switch the running app as the owner would. A force-stop kills Live before
# Saver can stop it and makes this a test of a different Android lifecycle.
# Capture the first actual request before switching. Saver can legally reuse
# that reading within the production deduplication window.
for attempt in {1..30}; do
    adb logcat -d -s AlertsPoll:I > emulator-evidence/switch-requests.txt
    if grep -q 'air request' emulator-evidence/switch-requests.txt; then break; fi
    sleep 1
done
grep -q 'air request' emulator-evidence/switch-requests.txt
adb logcat -b all -c
adb shell am start -W -n "$pkg/.MeasureActivity" --es mode SAVER
for attempt in {1..30}; do
    adb logcat -d -s AlertsMeasure:I > emulator-evidence/switch-mode.txt
    if grep -q 'Applied mode: SAVER' emulator-evidence/switch-mode.txt; then break; fi
    sleep 1
done
grep -q 'Applied mode: SAVER' emulator-evidence/switch-mode.txt
adb shell input keyevent KEYCODE_HOME
for attempt in {1..90}; do
    adb logcat -d -s AlertsPoll:I > emulator-evidence/switch-saver.txt
    if grep -q 'Saver worker finished' emulator-evidence/switch-saver.txt; then break; fi
    sleep 1
done
# Identifies the production worker's refresh result even when coalesced.
grep -qE 'air request|air check coalesced' emulator-evidence/switch-saver.txt
grep -q 'Saver worker finished' emulator-evidence/switch-saver.txt
adb logcat -d -b crash > emulator-evidence/switch-crash.txt
if grep -q "Process: $pkg," emulator-evidence/switch-crash.txt; then exit 1; fi
adb shell dumpsys activity services "$pkg" > emulator-evidence/switch-services.txt
if grep -q 'isForeground=true foregroundId=800' emulator-evidence/switch-services.txt; then exit 1; fi
