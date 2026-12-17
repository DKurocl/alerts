#!/usr/bin/env bash
# The M6 measurement, on the CI emulator: the debug build with a made-up token, Live then Saver, each for $MINUTES
# (default 30), with batterystats reset before each run. A made-up token makes alerts.in.ua answer 401, which costs
# the same network round trip as a real answer, so the request count and the wake locks are what a real run would see.
# Emulator numbers: it has no real power profile, so milliamp hours are not reported, only counts and times.
set -euo pipefail
MINUTES="${MINUTES:-30}"
mkdir -p emulator-evidence
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
./gradlew :app:installDebug
adb shell pm grant ua.olex.alerts android.permission.POST_NOTIFICATIONS || true
adb shell dumpsys battery unplug
adb shell dumpsys deviceidle disable all >/dev/null 2>&1 || true
adb logcat -G 16M || true

measure() {
    mode="$1"
    # Each mode starts with its setup activity visible. Live left the emulator asleep.
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell wm dismiss-keyguard
    # Switch to Saver in the running process, exactly as in check_delivery_switch.sh.
    # Otherwise force-stop kills the Live service before we can verify its shutdown.
    if [ "$mode" = LIVE ]; then adb shell am force-stop ua.olex.alerts; fi
    adb shell dumpsys batterystats --reset >/dev/null
    adb logcat -b all -c
    adb shell am start -n ua.olex.alerts/.MeasureActivity --es mode "$mode" --es token "measurement-token-401"
    for attempt in $(seq 1 30); do
        adb logcat -d -s AlertsMeasure:I > "emulator-evidence/mode-$mode.txt"
        if grep -Fq "Applied mode: $mode" "emulator-evidence/mode-$mode.txt"; then break; fi
        sleep 1
    done
    grep -Fq "Applied mode: $mode" "emulator-evidence/mode-$mode.txt"
    sleep 10
    adb shell dumpsys activity services ua.olex.alerts > "emulator-evidence/services-start-$mode.txt"
    adb shell input keyevent KEYCODE_HOME
    adb shell input keyevent KEYCODE_SLEEP
    sleep "$((MINUTES * 60))"
    stats="emulator-evidence/batterystats-$mode.txt"
    adb shell dumpsys batterystats --charged ua.olex.alerts > "$stats"
    adb logcat -d -s AlertsPoll:I > "emulator-evidence/polls-$mode.txt"
    adb shell dumpsys activity services ua.olex.alerts > "emulator-evidence/services-$mode.txt"
    air=$(grep -c "air request" "emulator-evidence/polls-$mode.txt" || true)
    schedule=$(grep -c "schedule request" "emulator-evidence/polls-$mode.txt" || true)
    locks=$(grep -E "Wake lock .*source-request" "$stats" | head -3 | tr -s ' ' | tr '\n' ';' || true)
    net=$(grep -iE "(Wi-Fi|Mobile) network:" "$stats" | head -2 | tr -s ' ' | tr '\n' ';' || true)
    adb logcat -d -b crash > "emulator-evidence/crash-$mode.txt" || true
    echo "ALERTS_BATTERY mode=$mode minutes=$MINUTES air_requests=$air schedule_requests=$schedule wake_locks=[$locks] network=[$net]"
    # A run that never polled measured nothing: fail instead of reporting zeros as a result.
    adb shell dumpsys jobscheduler ua.olex.alerts > "emulator-evidence/jobs-$mode.txt"
    if grep -Fq 'Process: ua.olex.alerts,' "emulator-evidence/crash-$mode.txt"; then exit 1; fi
    if [ "$mode" = SAVER ]; then
        grep -q 'Saver worker finished' "emulator-evidence/polls-$mode.txt"
        if grep -q 'isForeground=true foregroundId=800' "emulator-evidence/services-$mode.txt"; then exit 1; fi
    fi
    if [ "$air" -eq 0 ]; then cat "emulator-evidence/services-start-$mode.txt" "emulator-evidence/crash-$mode.txt"; exit 1; fi
}
# Start through the launcher, as on a clean phone. The measurement helper explicitly
# sets the mode, so by itself it cannot catch a missing default service or update receiver.
wait_for_live() {
    for attempt in $(seq 1 45); do
        adb shell dumpsys activity services ua.olex.alerts > emulator-evidence/restore-service.txt
        if grep -q 'isForeground=true foregroundId=800' emulator-evidence/restore-service.txt; then return 0; fi
        sleep 1
    done
    cat emulator-evidence/restore-service.txt
    return 1
}
adb shell am start -W -n ua.olex.alerts/.MainActivity
wait_for_live
adb shell input keyevent KEYCODE_HOME
adb install -r apps/alerts/build/outputs/apk/debug/*.apk
wait_for_live
echo "Default Live service present after launch and APK replacement"
measure LIVE
measure SAVER
adb shell am start -n ua.olex.alerts/.MeasureActivity --es mode OFF >/dev/null || true
