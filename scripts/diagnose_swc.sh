#!/usr/bin/env bash
set -euo pipefail

# Diagnoses Steering Wheel Controls (SWC) on Android car stereos over ADB.
# Identifies whether presses reach the Linux kernel (getevent), Android InputManager,
# or are blocked at the MCU / CANBUS / Key1-Key2 wiring layer.

DEVICE_COUNT="$(adb devices | awk 'NR>1 && $2=="device" {c++} END {print c+0}')"
if [ "$DEVICE_COUNT" -eq 0 ]; then
  echo "ERROR: No ADB device connected. Run 'adb connect <IP>:5555' or plug in USB first."
  exit 1
fi

REPORT="$PWD/swc_diagnostic_$(date +%Y%m%d_%H%M%S).txt"

{
  echo "=== DEVICE INFO ==="
  adb shell getprop ro.product.manufacturer
  adb shell getprop ro.product.model
  adb shell getprop ro.build.version.release
  adb shell getprop ro.board.platform
  adb shell getprop ro.product.device

  echo ""
  echo "=== MCU / CANBUS / SWC / KEY PACKAGES ==="
  adb shell pm list packages -f | grep -Ei '(canbus|mcu|swc|steer|key|syu|microntek|tw\.|xy\.|fyt|ts10|topway|mtc|carservice|setting)' || true

  echo ""
  echo "=== DISABLED PACKAGES (CHECK IF SWC/CANBUS WAS ACCIDENTALLY DISABLED!) ==="
  adb shell pm list packages -d || true

  echo ""
  echo "=== INPUT DEVICES (dumpsys input summary) ==="
  adb shell dumpsys input | sed -n '/Input Reader State/,/Input Classifier State/p' | head -n 120 || true
} | tee "$REPORT"

echo ""
echo "=== LIVE BUTTON TEST (10 seconds) ==="
echo "NOW PRESS your steering wheel buttons (Vol+, Vol-, Next, Prev, Mode) repeatedly..."
echo "Capturing raw Linux kernel input events (getevent -lt)..."
timeout 10 adb shell getevent -lt 2>&1 | tee -a "$REPORT" || true

echo ""
echo "=== ENABLED ACCESSIBILITY SERVICES ==="
adb shell settings get secure enabled_accessibility_services | tee -a "$REPORT"

echo ""
echo "Saved full report to: $REPORT"
echo "Paste the report contents (especially the LIVE BUTTON TEST output) here so we can pinpoint the exact fix:"
echo "  - If events appear in getevent: CANBUS/SWC wiring works! Map them in DriveLite's SWC button or fix keylayout (.kl)."
echo "  - If NO events appear: Check Stereo Factory Settings -> CANBUS Protocol/Car Model, SWC Learning app, or Key1/Key2/GND wiring."
