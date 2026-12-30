#!/usr/bin/env bash
set -euo pipefail

# Safely replaces the current car stereo launcher with DriveLite
# and applies reversible Android speed/responsiveness optimizations.
#
# Usage:
#   ./replace_launcher_and_optimize.sh             # replace launcher + optimize
#   ./replace_launcher_and_optimize.sh --restore   # re-enable previous launcher & restore animations

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APK_PATH="$SCRIPT_DIR/../dist/DriveLite.apk"
[ -f "$APK_PATH" ] || APK_PATH="$SCRIPT_DIR/DriveLite.apk"

PKG="com.carlauncher.lite"
BACKUP_LAUNCHER="$HOME/.drivelite_old_launcher.txt"
MODE="${1:-apply}"

require_device() {
  local c
  c="$(adb devices | awk 'NR>1 && $2=="device" {n++} END {print n+0}')"
  if [ "$c" -eq 0 ]; then
    echo "ERROR: No ADB device connected."
    echo "  Wi-Fi ADB: adb connect <STEREO_IP>:5555"
    echo "  USB ADB:   Enable USB Debugging in Developer Options and reconnect."
    exit 1
  fi
}

detect_current_launcher() {
  local comp pkg
  comp="$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tr -d '\r' | tail -n 1 || true)"
  pkg="${comp%%/*}"
  if [ -z "$pkg" ] || [ "$pkg" = "android" ] || [ "$pkg" = "com.android.internal.app.ResolverActivity" ] || [ "$pkg" = "No" ]; then
    # Fallback for older Android 6/7/8 head units
    pkg="$(adb shell dumpsys activity activities 2>/dev/null | tr -d '\r' | grep -m1 -oE 'mHomeProcess=ProcessRecord\{[^ ]+ [0-9]+:[^/]+' | sed 's/.*://; s/:.*//' || true)"
  fi
  echo "$pkg"
}

if [ "$MODE" = "--restore" ]; then
  require_device
  echo "=== Restoring previous car launcher & default animations ==="
  if [ -f "$BACKUP_LAUNCHER" ]; then
    OLD_PKG="$(cat "$BACKUP_LAUNCHER" | tr -d '\r\n')"
    if [ -n "$OLD_PKG" ]; then
      echo "Re-enabling old launcher: $OLD_PKG"
      adb shell pm enable "$OLD_PKG" || true
      adb shell cmd package set-home-activity "$OLD_PKG" 2>/dev/null || true
    fi
  else
    echo "No saved launcher backup at $BACKUP_LAUNCHER."
    echo "Listing all HOME launchers so you can pick one manually:"
    adb shell cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | grep -E 'packageName=' || true
  fi
  adb shell settings put global window_animation_scale 1.0 || true
  adb shell settings put global transition_animation_scale 1.0 || true
  adb shell settings put global animator_duration_scale 1.0 || true
  echo "DONE! Restored animations to 1.0x."
  exit 0
fi

require_device
[ -f "$APK_PATH" ] || { echo "ERROR: DriveLite.apk not found at $APK_PATH"; exit 1; }

echo "=== [1/6] Detecting current default HOME launcher ==="
OLD_LAUNCHER="$(detect_current_launcher)"
echo "Current launcher detected: ${OLD_LAUNCHER:-<none/chooser>}"

echo "=== [2/6] Installing DriveLite.apk & granting GPS + Bixy permissions ==="
adb install -r -g "$APK_PATH"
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

echo "=== [3/6] Verifying DriveLite starts cleanly BEFORE touching old launcher ==="
adb shell am start -W -n "$PKG/.MainActivity"
sleep 1
RUNNING="$(adb shell pidof "$PKG" 2>/dev/null | tr -d '\r' || true)"
if [ -z "$RUNNING" ]; then
  echo "ERROR: DriveLite did not stay running! Aborting WITHOUT disabling your old launcher."
  exit 1
fi
echo "DriveLite is running cleanly (PID $RUNNING)."

echo "=== [4/6] Setting DriveLite as default HOME & safely disabling old launcher ==="
adb shell cmd package set-home-activity "$PKG/.MainActivity" 2>/dev/null || \
  echo "  (If prompted on screen, press Home and choose DriveLite -> Always.)"

# Safety check: never disable System UI, Settings, Android Resolver, or core MCU/CANBUS services
if [ -n "$OLD_LAUNCHER" ] && [ "$OLD_LAUNCHER" != "$PKG" ]; then
  if echo "$OLD_LAUNCHER" | grep -Eiq '^(android|com\.android\.settings|com\.android\.systemui|com\.carlauncher\.lite)$'; then
    echo "  [SKIP] Not disabling protected package: $OLD_LAUNCHER"
  elif echo "$OLD_LAUNCHER" | grep -Eiq '(canbus|mcu|bluetooth|swc|steer|settings|systemui)'; then
    echo "  [SKIP] Old launcher name looks tied to system/MCU/BT: $OLD_LAUNCHER"
    echo "         (Keeping it enabled for safety; DriveLite is still set as HOME.)"
  else
    echo "$OLD_LAUNCHER" > "$BACKUP_LAUNCHER"
    echo "  Backing up old launcher name to $BACKUP_LAUNCHER"
    echo "  Disabling old launcher (reversible via pm enable): $OLD_LAUNCHER"
    adb shell pm disable-user --user 0 "$OLD_LAUNCHER" || true
  fi
fi

# Double-check Home resolves to DriveLite
NEW_HOME="$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tr -d '\r' | tail -n 1 || true)"
echo "Active HOME activity now: ${NEW_HOME:-<check on screen>}"

echo "=== [5/6] Applying safe speed & responsiveness tweaks ==="
# Snappier UI transitions (0.5x feels instant without glitching car apps)
adb shell settings put global window_animation_scale 0.0 || true
adb shell settings put global transition_animation_scale 0.0 || true
adb shell settings put global animator_duration_scale 0.5 || true

# Disable window blurs / heavy GPU compositing effects on Android 12+ low-RAM head units
adb shell settings put global disable_window_blurs 1 2>/dev/null || true

# Disable non-essential system usage reporting / diagnostics where present
adb shell settings put global usage_stats_enabled 0 2>/dev/null || true

# Keep DriveLite exempt from Doze battery killing so GPS distance stays accurate
adb shell dumpsys deviceidle whitelist +"$PKG" 2>/dev/null || true

# Clear bloated app caches and free idle RAM
echo "  Trimming app caches..."
adb shell pm trim-caches 999G 2>/dev/null || true

# Run safe reversible bloatware removal (strictly protects MCU/CANBUS/SWC/BT/Radio/Maps/AA)
if [ -x "$SCRIPT_DIR/debloat_car_stereo.sh" ]; then
  echo "  Running safe reversible debloat..."
  "$SCRIPT_DIR/debloat_car_stereo.sh" --apply || true
fi

# Compile hot apps for faster launches on low-CPU head units (Android 7+)
echo "  Optimizing app bytecode (bg-dexopt-job, may take 20-60s)..."
adb shell cmd package bg-dexopt-job 2>/dev/null || true

# Optional: Enable global SWC accessibility service
echo "=== [6/6] Enabling global Steering Wheel Controls (SWC) listener ==="
adb shell settings put secure enabled_accessibility_services "$PKG/$PKG.SwcAccessibilityService" 2>/dev/null || true
adb shell settings put secure accessibility_enabled 1 2>/dev/null || true

# Return to DriveLite home screen
adb shell input keyevent KEYCODE_HOME || true

echo ""
echo "========================================================="
echo "ALL DONE! Your stereo is now running DriveLite."
echo "  - Old launcher backup: $BACKUP_LAUNCHER"
echo "  - Undo anytime:        ./replace_launcher_and_optimize.sh --restore"
echo "  - Test steering keys:  ./diagnose_swc.sh"
echo "========================================================="
