#!/usr/bin/env bash
# Runs the instrumented test suite on the CI emulator, including CapturePermissionDeviceTest without -g.
set -euo pipefail

adb install -r ankidroid.apk
bash scripts/ci-ankidroid-init.sh
./gradlew connectedDebugAndroidTest

# CapturePermissionDeviceTest requires RECORD_AUDIO to start denied, while connectedDebugAndroidTest installs with -g.
adb uninstall com.vpr.screenlate.overlay.test >/dev/null 2>&1 || true
adb install -r -t overlay/build/outputs/apk/androidTest/debug/overlay-debug-androidTest.apk

set +e
raw_output="$(adb shell am instrument -w -r \
  -e class com.vpr.screenlate.overlay.capture.CapturePermissionDeviceTest#screenshotSurvivesAudioDenialAndReusesProjectionAfterGrant \
  com.vpr.screenlate.overlay.test/androidx.test.runner.AndroidJUnitRunner 2>&1)"
status=$?
set -e

output="$(printf '%s\n' "$raw_output" | tr -d '\r')"
printf '%s\n' "$output"
adb uninstall com.vpr.screenlate.overlay.test >/dev/null 2>&1 || true

test "$status" -eq 0
printf '%s\n' "$output" | grep -q '^INSTRUMENTATION_STATUS_CODE: 0$'
printf '%s\n' "$output" | grep -q '^OK (1 test)$'
if printf '%s\n' "$output" | grep -qE '^INSTRUMENTATION_STATUS_CODE: -(1|2|4)$|FAILURES!!!|AssumptionViolatedException'; then
  echo "CapturePermissionDeviceTest failed or was skipped." >&2
  exit 1
fi
