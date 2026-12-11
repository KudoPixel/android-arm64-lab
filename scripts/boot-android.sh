#!/usr/bin/env bash
set -euo pipefail

log="$RUNNER_TEMP/diagnostics/emulator.log"
adb start-server
started="$(date +%s)"
emulator -avd lumina-arm64 -port 5554 -accel off \
  -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -feature -Vulkan -memory 3072 -cores 1 \
  -show-kernel -verbose \
  -qemu -machine gic-version=3 -cpu cortex-a57 -no-reboot \
  > "$log" 2>&1 </dev/null &
pid=$!
echo "$pid" > "$RUNNER_TEMP/emulator.pid"

fail_boot() {
  echo "::error::$1"
  tail -n 250 "$log"
  exit 1
}

deadline=$((SECONDS + 2520))
ready=false
while (( SECONDS < deadline )); do
  if grep -Eq 'Kernel panic - not syncing|Internal error: Oops:|Unable to handle kernel paging request' "$log"; then
    grep -nE -B 8 -A 55 'Kernel panic - not syncing|Internal error: Oops:' "$log" \
      > "$RUNNER_TEMP/diagnostics/kernel-crash.log" || true
    fail_boot "Guest kernel crashed"
  fi
  if grep -Eq 'gic-version=host requires KVM|FATAL[[:space:]]*\|' "$log"; then
    fail_boot "Emulator reported a fatal startup error"
  fi
  boots="$(grep -cE 'Linux version [0-9]+\.[0-9]+' "$log" || true)"
  if (( boots > 1 )); then
    fail_boot "Guest unexpectedly rebooted during cold boot"
  fi
  if ! kill -0 "$pid" 2>/dev/null; then
    fail_boot "Emulator exited before boot"
  fi

  completed="$(timeout 15 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  if [[ "$completed" == 1 ]] &&
     timeout 15 adb shell service check package 2>/dev/null | tr -d '\r' | grep -Fxq 'Service package: found'; then
    ready=true
    break
  fi
  echo "Waiting for Android ($SECONDS seconds): $(tail -n 1 "$log" | cut -c1-240)"
  sleep 15
done
[[ "$ready" == true ]] || fail_boot "Android boot timed out"

{
  echo "Boot seconds: $(($(date +%s) - started))"
  adb devices -l
  adb shell uname -a
  adb shell getprop ro.product.cpu.abi
  adb shell getprop ro.build.version.release
  adb shell getprop ro.build.version.sdk
  adb shell getenforce
  adb shell cat /proc/cpuinfo
} | tee "$RUNNER_TEMP/diagnostics/android.log"

[[ "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" == arm64-v8a ]]
[[ "$(adb shell uname -m | tr -d '\r')" == aarch64 ]]
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == 34 ]]
[[ "$(adb shell getenforce | tr -d '\r')" == Enforcing ]]
