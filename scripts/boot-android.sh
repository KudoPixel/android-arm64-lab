#!/usr/bin/env bash
set -euo pipefail
adb start-server
started="$(date +%s)"
emulator -avd lumina-arm64 -port 5554 -accel off \
  -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -feature -Vulkan -memory 3072 -cores 2 \
  -show-kernel -verbose -qemu -machine gic-version=3 -cpu max > "$RUNNER_TEMP/diagnostics/emulator.log" 2>&1 </dev/null &
pid=$!
echo "$pid" > "$RUNNER_TEMP/emulator.pid"
deadline=$((SECONDS + 2520))
ready=false
while (( SECONDS < deadline )); do
  if ! kill -0 "$pid" 2>/dev/null; then
    echo "::error::Emulator exited before boot"
    tail -n 200 "$RUNNER_TEMP/diagnostics/emulator.log"
    exit 1
  fi
  if grep -Eq "gic-version=host requires KVM|FATAL[[:space:]]*\|" "$RUNNER_TEMP/diagnostics/emulator.log"; then
    echo "::error::Emulator reported a fatal startup error"
    tail -n 200 "$RUNNER_TEMP/diagnostics/emulator.log"
    exit 1
  fi
  completed="$(timeout 15 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  if [[ "$completed" == 1 ]] && timeout 15 adb shell service check package | grep -q 'found'; then
    ready=true
    break
  fi
  echo "Waiting for Android ($SECONDS seconds): $(tail -n 1 "$RUNNER_TEMP/diagnostics/emulator.log" | cut -c1-240)"
  sleep 15
done
[[ "$ready" == true ]] || { echo "::error::Android boot timed out"; exit 1; }
{
  echo "Boot seconds: $(($(date +%s) - started))"
  adb devices -l
  adb shell uname -a
  adb shell getprop ro.product.cpu.abi
  adb shell getprop ro.build.version.sdk
  adb shell getenforce
} | tee "$RUNNER_TEMP/diagnostics/android.log"
[[ "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" == arm64-v8a ]]
[[ "$(adb shell uname -m | tr -d '\r')" == aarch64 ]]
[[ "$(adb shell getenforce | tr -d '\r')" == Enforcing ]]
