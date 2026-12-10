#!/usr/bin/env bash
# Starts the minified build on a running emulator and checks that it stays up (issue #82).
#
#   ./gradlew :androidApp:assembleMinified && scripts/smoke-test-minified.sh
#
# The minified build is the release build (R8, same code) signed with the debug key. R8 can
# break at run time what compiles fine (reflection, serialization): this catches a crash at
# start. It installs the APK, starts the main activity, waits, then fails if the app crashed,
# is no longer running, or is not the resumed activity. It uninstalls the app at the end.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
apk="$root/androidApp/build/outputs/apk/minified/androidApp-minified.apk"
package=com.randompic
activity=com.randompic.android.MainActivity
wait_seconds=${SMOKE_WAIT_SECONDS:-10}

[ -f "$apk" ] || { echo "No APK at $apk: run ./gradlew :androidApp:assembleMinified" >&2; exit 1; }

cleanup() { adb uninstall "$package" > /dev/null 2>&1 || true; }
trap cleanup EXIT

adb uninstall "$package" > /dev/null 2>&1 || true
adb install "$apk"
adb logcat -c
adb logcat -b crash -c || true
adb shell am start -W -n "$package/$activity"
sleep "$wait_seconds"

status=0
crashes=$(adb logcat -b crash -d)
if [ -n "$crashes" ]; then
  echo "The minified build crashed:"
  echo "$crashes"
  status=1
fi
if ! adb shell pidof "$package" > /dev/null; then
  echo "The minified build is no longer running after ${wait_seconds} s."
  status=1
fi
resumed=$(adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" || true)
if ! printf '%s\n' "$resumed" | grep -q "$package/"; then
  echo "The main activity is not in front. Resumed: $resumed"
  status=1
fi
if [ "$status" -ne 0 ]; then
  echo "Errors logged during the run:"
  adb logcat -d '*:E' | tail -200
  exit 1
fi
echo "The minified build started and stayed up for ${wait_seconds} s."
