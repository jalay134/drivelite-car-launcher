# DriveLite — Lightweight Offline Car Stereo Launcher

An ultra-lightweight (~105 KB), zero-dependency Android home screen launcher built for aftermarket car stereos (Android 6.0 – 14+). Core driving features work **100% offline**; Wi-Fi is used **only** for optional in-app GitHub updates.

![DriveLite Dashboard](docs/dashboard.png)

## Features

- **Offline GPS Speedometer & Odometers**
  - Smooth 60fps cached Canvas arc gauge (`km/h` or `mph` — tap to toggle)
  - **Today Total** distance (auto-resets at local midnight)
  - **Current Trip** distance (split manually via `NEW`, or auto-splits after 20 min parked)
  - **Average & Max speed** on the gauge, Trip card, inline strip (`T1: 60.0 km (58 avg) • T2: 140.0 km (64 avg)`), and full Trip Log dialog
  - Drift- and spike-filtered `GPS_PROVIDER` foreground service with `PARTIAL_WAKE_LOCK` + 30s watchdog — keeps counting in the background while **Android Auto** is open or the screen is off
- **Clean 5-Tile Home Screen + All Apps Drawer**
  - **Android Auto** (auto-detects ZLink, TLink, CarLink, Headunit Reloaded, Android Auto), **Maps**, **Music**, **Bluetooth**, and **Settings**
  - Long-press any tile to assign any installed app
  - **`APPS`** button opens a preloaded, icon-cached grid of all installed stereo apps (`Car Settings`, `YouTube`, `YT Music`, etc.)
- **BIXY Voice Assistant (Animated Siri/Google Assistant-Style Overlay)**
  - Warm dual-note `E5 → A5` startup chime + offline female TTS welcome greeting (*"Hi! Welcome to the car. Have a safe drive! I'm Bixy, your voice assistant. Please let me know if you need any assistance."*)
  - Live glowing multi-ribbon soundwave animation + real-time speech transcription
  - Works with **Android Auto** & local media players (`skip track`, `previous track`, `10 seconds forward`, `reverse 10 seconds`, `pause`, `play`)
  - Stereo commands: Wi-Fi, Bluetooth, Brightness, Volume, Clock Mode, Wake Up, Trip/Speed readouts, `open <any app>`
  - Toggleable **ON/OFF**, **System Mic** fallback button, and first-launch microphone prompt
- **Night / Screen-Off Clock Mode & 1-Tap Screen Wake**
  - Pitch-black `#000000` dimmed clock (`DIM: ULTRA` / `DIM: LOW`) with burn-in pixel shift and optional whisper-dim trip stats
  - **Instant 1-Tap Wake (`ACTION_DOWN`)** anywhere on the screen — no need to reach for Power or Volume buttons while driving
  - Optional system-wide **1-Tap Wake Standby** (default ON when overlay permission is granted): pressing Power or screen timeout drops into a pitch-black min-brightness overlay so a single tap wakes back into **Android Auto / Maps / Music / DriveLite** (press Power a second time to truly sleep; respects shutdown / `ACC_OFF`)
- **Trip Details with Route Path, Start/End Locations & Companion Mobile App (v1.4.0)**
  - Stereo records **start/end GPS coords**, sampled route breadcrumbs, auto title (`Morning/Afternoon/Evening/Night Drive`), **distance**, **avg/max speed**, and **duration** — 100% offline
  - Tapping any trip shows a dark **Trip Details** view with an offline route polyline preview (`TripRouteView`), green start pin → red end pin timeline, and cached street names
  - **Free Firebase Auth (Google Sign-In) + Firestore Cloud Sync:** Pair once with a **6-digit code** (no passwords on the dash). Whenever the stereo joins Wi-Fi, trips sync automatically to your phone with auto-resolved street names (OpenStreetMap Nominatim + Home/Office nicknames)
  - **DriveLite Mobile Companion App:** Live interactive map app at `https://drivelite-hub-811671792267.asia-southeast1.run.app` (installable PWA) + lightweight **`DriveLiteMobile.apk`** launcher on Releases
- **Wi-Fi Auto-Update with Changelog (Built-in GitHub OTA)**
  - When connected to Wi-Fi, automatically checks `jalay134/drivelite-car-launcher` releases (every 30 min or manually from `⚙ → Check for Updates`)
  - Shows a dark **Update Available** popup with full release changelog, **Update Now** progress bar, **Later**, and **Skip**
  - Verifies the downloaded APK and launches Android's installer right inside the stereo — no need to visit GitHub manually!
- **Steering Wheel Controls (SWC) & Side Buttons**
  - Built-in live `keyCode` / `scanCode` tester and global remapper (`SWC` button)
  - Keeps stereo top system bar visible by default (`Hide Top Status Bar` toggle in Settings)

| BIXY Animated Voice Overlay | Screen-Off Clock Mode |
|---|---|
| ![BIXY Voice Overlay](docs/bixy-voice.png) | ![Night Clock Mode](docs/clock-mode.png) |

## Quick Install via ADB

Download `DriveLite.apk` or `DriveLite-CarStereo-Kit.zip` from the [**Releases**](../../releases) page.

1. Enable **USB Debugging** (or Wireless ADB) in your car stereo's Developer Options.
2. Connect from your computer:
   ```bash
   adb connect <STEREO_IP>:5555   # or plug in via USB
   ```
3. Run the one-click safe installer & optimizer:
   - **Windows:** `replace_launcher_and_optimize.bat`
   - **Linux / macOS:** `./replace_launcher_and_optimize.sh`
4. Or install just the APK:
   ```bash
   adb install -r -g DriveLite.apk
   adb shell am start -n com.carlauncher.lite/.MainActivity
   ```

> **Undo anytime:** `./replace_launcher_and_optimize.sh --restore` re-enables your previous launcher and restores default animations.

## Safe Debloat & SWC Diagnostics

- `scripts/debloat_car_stereo.sh --list` — list all installed packages
- `scripts/debloat_car_stereo.sh --dry-run` — preview reversible bloatware removal (protects MCU, CANBUS, SWC, panel/touch keys, Car Settings, Bluetooth, Radio, Maps, Android Auto)
- `scripts/debloat_car_stereo.sh --apply` — disable with backup log
- `scripts/diagnose_swc.sh` — capture MCU/CANBUS packages, disabled apps, and 10s of live `getevent -lt` presses

## Build from Source

No Gradle/Maven downloads required — builds directly with Android SDK tools (`aapt2`, `javac`, `d8`, `zipalign`, `apksigner`):

```bash
./build.sh
```
*(Note: `build.sh` generates a local `drivelite-release.jks` signing keystore if absent; it is gitignored.)*
