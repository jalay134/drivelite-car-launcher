#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APK_PATH="$SCRIPT_DIR/../dist/DriveLite.apk"
PKG="com.carlauncher.lite"

echo "=== DriveLite Car Stereo Installer ==="
adb devices -l

DEVICE_COUNT="$(adb devices | awk 'NR>1 && $2=="device" {c++} END {print c+0}')"
if [ "$DEVICE_COUNT" -eq 0 ]; then
  echo "ERROR: No ADB device connected. Connect your stereo via USB or 'adb connect <IP>:5555' first."
  exit 1
fi

echo "[1/4] Installing DriveLite.apk (auto-granting runtime permissions)..."
adb install -r -g "$APK_PATH"

echo "[2/4] Ensuring GPS, Bixy mic, Bluetooth, brightness, and Android Auto media permissions..."
adb shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true
adb shell pm grant "$PKG" android.permission.ACCESS_COARSE_LOCATION 2>/dev/null || true
adb shell pm grant "$PKG" android.permission.ACCESS_BACKGROUND_LOCATION 2>/dev/null || true
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO 2>/dev/null || true
adb shell pm grant "$PKG" android.permission.BLUETOOTH_CONNECT 2>/dev/null || true
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell appops set "$PKG" WRITE_SETTINGS allow 2>/dev/null || true
adb shell appops set "$PKG" REQUEST_INSTALL_PACKAGES allow 2>/dev/null || true
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow 2>/dev/null || true
adb shell settings put secure double_tap_to_wake 1 2>/dev/null || true
adb shell cmd notification allow_listener "$PKG/$PKG.BixyMediaListenerService" 2>/dev/null || \
  adb shell settings put secure enabled_notification_listeners "$PKG/$PKG.BixyMediaListenerService" 2>/dev/null || true

echo "[3/4] Setting DriveLite as default HOME launcher (if supported by your Android version)..."
adb shell cmd package set-home-activity "$PKG/.MainActivity" 2>/dev/null || \
  echo "  (Note: pick 'DriveLite' -> 'Always' when pressing Home on the stereo.)"

echo "[4/4] Launching DriveLite..."
adb shell am start -n "$PKG/.MainActivity"

echo ""
echo "Optional: Enable global Steering Wheel Controls (SWC) remapping service via ADB:"
echo "  adb shell settings put secure enabled_accessibility_services $PKG/$PKG.SwcAccessibilityService"
echo "  adb shell settings put secure accessibility_enabled 1"
echo "DONE!"
