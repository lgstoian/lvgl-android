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
# be re-run. The bound is long because a TCG-emulated API 36 image can take ten
# minutes to become usable after `sys.boot_completed=1`.
wait_for_device_ready() {
  rounds="${1:-45}"
  i=0
  while [ "$i" -lt "$rounds" ]; do
    if device_ready; then
      return 0
    fi
    i=$((i + 1))
    sleep 10
  done
  return 1
}

# adb can report "device" while the system is still unusable: a software-emulated
# API 36 image reports boot_completed long before the instrumentation bridge can
# serve a run. Every probe below is a single, cheap property read or a shell round
# trip: enumerating packages with `cmd package` on a TCG-loaded image takes tens
# of seconds per call and made the readiness loop itself the bottleneck.
device_probes() {
  probe_state="$(adb devices | awk '/emulator-/ {print $2; exit}')"
  probe_boot="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
  probe_sdk="$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')"
  probe_zygote="$(adb shell getprop init.svc.zygote 2>/dev/null | tr -d '\r')"
}

device_status() {
  device_probes
  echo "state=$probe_state boot_completed=$probe_boot sdk=$probe_sdk zygote=$probe_zygote"
}

device_ready() {
  device_probes
  [ "$probe_state" = "device" ] || return 1
  [ "$probe_boot" = "1" ] || return 1
  # AGP reads the API level to pick the device. While the system server is
  # starting it answers empty and the run is skipped with "Unknown API Level".
  case "$probe_sdk" in
    ''|*[!0-9]*) return 1 ;;
  esac
  # Zygote up means the runtime and system_server are serving; a device without
  # it is the one that later reports INSTRUMENTATION_ABORTED.
  [ "$probe_zygote" = "running" ] || return 1
  adb shell true >/dev/null 2>&1 || return 1
  return 0
}

# Give a just-booted (or just-rebooted) software-emulated device time to finish
# dexopt and settle before an instrumented run. Starting a test run against a
# device that is still scanning /data is how you get a wedged system server.
settle_device() {
  # Keep the device *quiet*. This used to launch Settings here to force dexopt;
  # that keeps the CPU busy for minutes, and Gradle's ddmlib fetches the device
  # properties (ro.build.version.sdk) in that window. When the fetch times out,
  # ddmlib caches API level 1 and connectedDebugAndroidTest refuses to install:
  #   "Device emulator-5554 API level=1. Cannot install split APKs"
  # The readiness probe above already proves the services answer, so a short
  # idle wait is both sufficient and harmless.
  sleep 20
}

# Recovery that does not kill the emulator process: android-emulator-runner owns
# it, and tearing it down here previously left `adb wait-for-device` blocked for
# hours. A graceful reboot clears a wedged system server in a bounded way.
recover_device() {
  echo "=== rebooting the unhealthy device (bounded)"
  adb reboot >/dev/null 2>&1 || true
  i=0
  while [ "$i" -lt 60 ]; do
    if adb shell getprop sys.boot_completed 2>/dev/null | grep -q 1; then
      break
    fi
    i=$((i + 1))
    sleep 10
  done
  wait_for_device_ready || return 1
  settle_device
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
  grep -Eq "device offline|Can't find service: (package|activity)|no devices/emulators found|Failed to start Emulator console|Unable to connect to adb daemon|DeadSystemException|system_server is dead|system_server_crash|Exit zygote because system server|system server \(pid [0-9]+\) has terminated|INSTRUMENTATION_ABORTED|System has crashed|Starting 0 tests|ShellCommandUnresponsiveException|cannot connect to daemon|daemon still not running|adb server is out of date|instrumentation process died before any test ran" "$1"
}

run_checks() {
  if [ "$SMOKE_ONLY" = "1" ]; then
    pwsh ./tools/dynamic-test.ps1 \
      -ApkPath "$RELEASE_APK" -Variant release -SmokeOnly \
      -ScreenshotDir screenshots/dynamic-release
    return $?
  fi

  # Build the instrumented-test APK and drive it with adb. AGP's
  # connectedDebugAndroidTest installs it through ddmlib's SplitApkInstaller,
  # which refuses to run when its cached device API level is 1 - exactly what
  # happens when ddmlib's property fetch times out on a slow TCG image ("Device
  # emulator-5554 API level=1. Cannot install split APKs"). adb has no such
  # gate, and `am instrument` prints the real failure instead.
  ./gradlew :lvgl-android:assembleDebugAndroidTest --no-daemon || return $?
  test_apk="lvgl-android/build/outputs/apk/androidTest/debug/lvgl-android-debug-androidTest.apk"
  if [ ! -f "$test_apk" ]; then
    echo "=== instrumented test APK missing: $test_apk"
    return 1
  fi
  adb install -r -t "$test_apk" || return $?
  instrument_out="$(adb shell am instrument -w com.lvgl.android.test/androidx.test.runner.AndroidJUnitRunner 2>&1)"
  echo "$instrument_out"
  if ! echo "$instrument_out" | grep -q "OK ("; then
    adb shell logcat -d -b crash | tail -60
    if echo "$instrument_out" | grep -q "INSTRUMENTATION_STATUS: test="; then
      # Tests started: a crash or failure here is the app's, not the emulator's.
      echo "=== a test ran and did not pass (see above)"
      return 1
    fi
    # The process died before the first test. That is a device/runner fault
    # (the TCG image has killed the process at start-up), not an app result:
    # the marker makes the attempt loop retry after recovery instead of
    # failing a healthy build.
    echo "=== instrumentation process died before any test ran"
    return 1
  fi
  pwsh ./tools/dynamic-test.ps1 &&
    pwsh ./tools/dynamic-test.ps1 \
      -ApkPath "$RELEASE_APK" -Variant release -SmokeOnly \
      -ScreenshotDir screenshots/dynamic-release
}

# The first run starts right after the runner's boot wait. A device that reports
# `sys.boot_completed` can still be unusable for several minutes on a
# TCG-emulated image, so wait for it properly and settle before the first
# attempt - starting an instrumented run too early fails with "Unknown API
# Level" / "Starting 0 tests" even though the build is fine.
if ! wait_for_device_ready; then
  echo "=== emulator did not become ready before the first attempt: $(device_status)"
  echo "=== aborting (re-run the workflow)"
  exit 1
fi
if [ "$SMOKE_ONLY" != "1" ]; then
  settle_device || true
fi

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
    echo "=== device state: $(device_status)"
    echo "=== emulator/adb channel is unhealthy; recovering the device"
    if ! recover_device; then
      echo "=== emulator did not become ready: $(device_status)"
      echo "=== aborting (re-run the workflow)"
      exit 1
    fi
    echo "=== device recovered; starting attempt $((attempt + 1))"
  else
    echo "=== device is healthy; this is a real failure, not an emulator flake"
    exit 1
  fi

  attempt=$((attempt + 1))
done

echo "=== dynamic checks failed after $ATTEMPTS attempts"
exit 1
