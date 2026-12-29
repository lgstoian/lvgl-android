#!/usr/bin/env sh
# Dynamic CI checks for the LVGL Android Framework: the instrumented tests, the
# screen walk in tools/dynamic-test.ps1, and a release-APK smoke over the same
# harness (R8/JNI survival in the published artifact, not just in debug).
#
# The CI emulator has no KVM (software emulation only) and sometimes comes up
# unhealthy: adb reports "device offline", or it reports "device" before the
# system server/package service is ready ("Can't find service: package"). Retry
# the whole sequence for either condition; a failure on a genuinely healthy
# device is a real failure and is never retried.
#
# android-emulator-runner executes every line of its `script` input as a
# separate `sh -c`, so this logic must live in a file rather than inline.
#
# Environment:
#   ANDROID_SDK_ROOT / ANDROID_HOME  SDK location (required)
#   ANDROID_AVD_NAME                AVD to reboot on retry (default: test)
#   DYNAMIC_ATTEMPTS                retries on an unhealthy device (default: 3)
#   RELEASE_APK                     universal release APK (default:
#                                   release-apk/app-universal-release.apk)
#   SMOKE_ONLY                      1 = skip the debug walk, release smoke only
#                                   (used by the release workflow)

set -u

chmod +x gradlew

SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK_ROOT" ]; then
  echo "=== ANDROID_SDK_ROOT or ANDROID_HOME must be set"
  exit 1
fi
EMULATOR="$SDK_ROOT/emulator/emulator"
AVD="${ANDROID_AVD_NAME:-test}"
ATTEMPTS="${DYNAMIC_ATTEMPTS:-4}"
SMOKE_ONLY="${SMOKE_ONLY:-0}"
RELEASE_APK="${RELEASE_APK:-release-apk/app-universal-release.apk}"
case "$RELEASE_APK" in
  /*) ;;
  *) RELEASE_APK="$PWD/$RELEASE_APK" ;;
esac

# Fail closed: a missing release artifact is not a reason to skip the gate.
if [ ! -f "$RELEASE_APK" ]; then
  echo "=== Release APK not found: $RELEASE_APK (release smoke is a required gate)"
  exit 1
fi
echo "=== Release APK under test (variant release): $RELEASE_APK"

wait_for_boot() {
  i=0
  while [ "$i" -lt 120 ]; do
    if adb shell getprop sys.boot_completed 2>/dev/null | grep -q 1; then
      return 0
    fi
    i=$((i + 1))
    sleep 5
  done
  return 1
}

# Do NOT kill or start the emulator here: android-emulator-runner owns the
# process and tearing it down mid-script previously left `adb wait-for-device`
# blocked for hours until the job hit its 6h limit. Just wait, with a bound, for
# the runner's device to become ready; otherwise fail fast and let the workflow
# be re-run.
wait_for_device_ready() {
  i=0
  while [ "$i" -lt 24 ]; do
    if device_ready; then
      return 0
    fi
    i=$((i + 1))
    sleep 15
  done
  return 1
}

# adb can report "device" while Android's package service is still unavailable
# (a software-emulated API 36 image can take a long time after boot_completed).
# Such a device is NOT healthy for instrumented tests.
device_ready() {
  state="$(adb devices | awk '/emulator-/ {print $2; exit}')"
  [ "$state" = "device" ] || return 1
  adb shell getprop sys.boot_completed 2>/dev/null | grep -q 1 || return 1
  for service in package activity; do
    probe="$(adb shell cmd "$service" 2>&1)"
    echo "$probe" | grep -q "Can't find service" && return 1
  done
  return 0
}

# Markers that only appear when the emulator/adb channel itself is broken, not
# when the app under test failed.
#
# The API 36 image is software-emulated (no KVM) and its system server runs with
# a small heap; under the combined instrumented-test + screen-walk load it can
# die ("system_server is dead", "DeadSystemException", "Exit zygote because
# system server has terminated"). That is an emulator/infrastructure failure,
# not an app defect, so it must be retried rather than reported as a real
# failure - otherwise a healthy app fails the gate on a fragile emulator.
unhealthy_log() {
  grep -Eq "device offline|Can't find service: (package|activity)|no devices/emulators found|Failed to start Emulator console|Unable to connect to adb daemon|DeadSystemException|system_server is dead|system_server_crash|Exit zygote because system server|system server \(pid [0-9]+\) has terminated" "$1"
}

run_checks() {
  if [ "$SMOKE_ONLY" = "1" ]; then
    pwsh ./tools/dynamic-test.ps1 \
      -ApkPath "$RELEASE_APK" -Variant release -SmokeOnly \
      -ScreenshotDir screenshots/dynamic-release
    return $?
  fi

  ./gradlew :lvgl-android:connectedDebugAndroidTest --no-daemon &&
    pwsh ./tools/dynamic-test.ps1 &&
    pwsh ./tools/dynamic-test.ps1 \
      -ApkPath "$RELEASE_APK" -Variant release -SmokeOnly \
      -ScreenshotDir screenshots/dynamic-release
}

attempt=1
while [ "$attempt" -le "$ATTEMPTS" ]; do
  echo "=== dynamic attempt $attempt/$ATTEMPTS (SMOKE_ONLY=$SMOKE_ONLY) ==="
  adb logcat -c || true
  attempt_log="screenshots/dynamic/attempt-$attempt.log"
  mkdir -p screenshots/dynamic
  (run_checks) > "$attempt_log" 2>&1
  status=$?
  cat "$attempt_log"
  if [ "$status" -eq 0 ]; then
    echo "=== dynamic checks passed on attempt $attempt"
    exit 0
  fi

  echo "=== attempt $attempt failed"
  if unhealthy_log "$attempt_log" || ! device_ready; then
    echo "=== emulator/adb channel is unhealthy; waiting up to 3 minutes for recovery"
    if ! wait_for_device_ready; then
      echo "=== emulator did not become ready; aborting (re-run the workflow)"
      exit 1
    fi
  else
    echo "=== device is healthy; this is a real failure, not an emulator flake"
    exit 1
  fi

  attempt=$((attempt + 1))
done

echo "=== dynamic checks failed after $ATTEMPTS attempts"
exit 1
