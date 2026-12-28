# DriveLite Car Stereo Kit

Ultra-lightweight offline car stereo launcher (`DriveLite.apk`, 58 KB, zero `INTERNET` permission).

## Features
- Live GPS speedometer (km/h or mph — tap the gauge to toggle)
- **Today Total** distance (auto-resets at midnight) + **Trip** distance (split manually with `NEW TRIP` or automatically after 20 min parked)
- Only 5 essential tiles: **Android Auto**, **Maps**, **Music**, **Bluetooth**, **Settings** (long-press any tile to rebind to any installed app)
- Built-in **SWC** (Steering Wheel Controls) tester & global remapper

## Quick Setup via ADB

1. Enable **Developer Options** -> **USB Debugging** (or Wireless/Wi-Fi ADB) on your car stereo.
2. Connect from your computer:
   - USB: plug in and verify with `adb devices`
   - Wi-Fi: `adb connect <STEREO_IP>:5555`
3. Replace current launcher & optimize stereo:
   - **Linux / macOS:** `./replace_launcher_and_optimize.sh`
   - **Windows:** double-click `replace_launcher_and_optimize.bat`
4. Undo / restore your previous launcher anytime:
   - **Linux / macOS:** `./replace_launcher_and_optimize.sh --restore`
   - **Windows:** check `old_launcher_backup.txt` and run `adb shell pm enable <old_pkg>`
5. If steering wheel buttons don't respond:
   - Run `./diagnose_swc.sh` and press your steering buttons during the 10-second capture.
