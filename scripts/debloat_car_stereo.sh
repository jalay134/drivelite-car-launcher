#!/usr/bin/env bash
set -euo pipefail

# Safe, reversible ADB debloat script for Android car stereos.
# Uses 'pm disable-user --user 0' (NEVER permanently deletes APKs).
# Always run '--list' or '--dry-run' first!

MODE="${1:---dry-run}"

# Known common bloatware packages (safe to disable ONLY when NOT critical to your stereo)
# Keep this conservative; inspect '--list' first and customize if needed.
SAFE_BLOAT_CANDIDATES=(
  "com.android.browser"
  "com.android.chrome"
  "com.google.android.youtube"
  "com.google.android.apps.youtube.kids"
  "com.google.android.gm"
  "com.google.android.apps.docs"
  "com.google.android.apps.photos"
  "com.google.android.apps.magazines"
  "com.google.android.videos"
  "com.google.android.music"
  "com.google.android.keep"
  "com.google.android.calendar"
  "com.android.calendar"
  "com.android.email"
  "com.android.gallery3d"
  "com.android.calculator2"
  "com.android.deskclock"
  "com.android.contacts"
  "com.android.printspooler"
  "com.android.dreams.basic"
  "com.android.dreams.phototable"
  "com.android.wallpaper.livepicker"
  "com.google.android.marvin.talkback"
  "com.netflix.mediaclient"
  "com.facebook.katana"
  "com.facebook.lite"
  "com.amazon.avod.thirdpartyclient"
  "com.zhiliaoapp.musically"
  "com.baidu.BaiduMap"
  "com.baidu.appsearch"
  "com.tencent.mm"
  "com.qihoo.appstore"
)

# CRITICAL PROTECTED SUBSTRINGS — script refuses to touch anything matching these!
# Preserves MCU, CANBUS, Steering Wheel Controls, Bluetooth, Radio, Audio DSP, AA/ZLink, Maps, Settings, System UI.
PROTECTED_REGEX='(drivelite|carlauncher|android\.settings|systemui|providers|inputmethod|packageinstaller|bluetooth|com\.syu\.|microntek|canbus|mcu|swc|steer|keystudy|panel|touchkey|carsetting|car\.settings|com\.tw\.|com\.xy\.|fyt|zlink|tlink|carlink|easyconn|gearhead|gb\.xxy\.hr|maps|osmand|waze|spotify|vlc|audio|dsp|eq|radio|reverse|camera|backcar|avm)'

require_device() {
  local c
  c="$(adb devices | awk 'NR>1 && $2=="device" {n++} END {print n+0}')"
  if [ "$c" -eq 0 ]; then
    echo "ERROR: No ADB device connected. Run 'adb connect <IP>:5555' or plug in USB first."
    exit 1
  fi
}

case "$MODE" in
  --list)
    require_device
    echo "=== All Installed Packages (user & system) ==="
    adb shell pm list packages -e | sed 's/^package://' | sort
    ;;
  --dry-run)
    require_device
    echo "=== DRY RUN: Packages that would be DISABLED (reversible) ==="
    INSTALLED="$(adb shell pm list packages -e | sed 's/^package://' | tr -d '\r')"
    for pkg in "${SAFE_BLOAT_CANDIDATES[@]}"; do
      if echo "$INSTALLED" | grep -qx "$pkg"; then
        if echo "$pkg" | grep -Eiq "$PROTECTED_REGEX"; then
          echo "  [SKIP-PROTECTED] $pkg"
        else
          echo "  [WOULD DISABLE]  $pkg"
        fi
      fi
    done
    echo ""
    echo "No changes made. Run with '--apply' to disable these, or '--restore <pkg>' to re-enable."
    ;;
  --apply)
    require_device
    BACKUP_FILE="$PWD/disabled_packages_$(date +%Y%m%d_%H%M%S).txt"
    touch "$BACKUP_FILE"
    echo "=== Applying reversible debloat (backup: $BACKUP_FILE) ==="
    INSTALLED="$(adb shell pm list packages -e | sed 's/^package://' | tr -d '\r')"
    for pkg in "${SAFE_BLOAT_CANDIDATES[@]}"; do
      if echo "$INSTALLED" | grep -qx "$pkg"; then
        if echo "$pkg" | grep -Eiq "$PROTECTED_REGEX"; then
          echo "  [SKIP-PROTECTED] $pkg"
        else
          echo "  [DISABLING]      $pkg"
          adb shell pm disable-user --user 0 "$pkg" && echo "$pkg" >> "$BACKUP_FILE"
        fi
      fi
    done
    echo "DONE. Restore anytime with: ./debloat_car_stereo.sh --restore-file $BACKUP_FILE"
    ;;
  --restore-file)
    require_device
    FILE="${2:-}"
    [ -f "$FILE" ] || { echo "Usage: $0 --restore-file <backup.txt>"; exit 1; }
    while IFS= read -r pkg; do
      [ -n "$pkg" ] && echo "  [ENABLING] $pkg" && adb shell pm enable "$pkg"
    done < "$FILE"
    ;;
  --restore)
    require_device
    PKG="${2:-}"
    [ -n "$PKG" ] || { echo "Usage: $0 --restore <package.name>"; exit 1; }
    adb shell pm enable "$PKG"
    ;;
  *)
    echo "Usage: $0 [--list | --dry-run | --apply | --restore <pkg> | --restore-file <file>]"
    exit 1
    ;;
esac
