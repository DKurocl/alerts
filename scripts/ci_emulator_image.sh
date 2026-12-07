#!/usr/bin/env bash
set -euo pipefail

package='system-images;android-35;google_apis;x86_64'
image="$ANDROID_HOME/system-images/android-35/google_apis/x86_64/system.img"
for wait_seconds in 5 15 30; do
    if sdkmanager --install "$package" && test -s "$image"; then
        exit 0
    fi
    echo "Android SDK image installation did not complete. Retrying in $wait_seconds seconds."
    sleep "$wait_seconds"
done
sdkmanager --install "$package"
test -s "$image"
