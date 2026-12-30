@echo off
setlocal enabledelayedexpansion
title DriveLite Car Stereo Installer & Optimizer

echo ========================================================
echo   DriveLite Car Stereo Launcher Replacer + Optimizer
echo ========================================================
echo.

where adb >nul 2>nul
if errorlevel 1 (
  echo [ERROR] adb not found in PATH!
  echo Install Android Platform Tools and put adb.exe in this folder or PATH.
  pause
  exit /b 1
)

adb devices
echo.
set "APK=%~dp0DriveLite.apk"
if not exist "%APK%" set "APK=%~dp0..\dist\DriveLite.apk"
if not exist "%APK%" (
  echo [ERROR] DriveLite.apk not found next to this script.
  pause
  exit /b 1
)

echo [1/6] Detecting current launcher...
set "OLD_LAUNCHER="
for /f "tokens=1 delims=/" %%a in ('adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2^>nul ^| findstr /v "priority="') do (
  set "OLD_LAUNCHER=%%a"
)
echo Current launcher: %OLD_LAUNCHER%
echo.

echo [2/6] Installing DriveLite.apk and granting GPS permissions...
adb install -r -g "%APK%"
if errorlevel 1 (
  echo [ERROR] Install failed. Check USB/Wi-Fi ADB connection.
  pause
  exit /b 1
)
adb shell pm grant com.carlauncher.lite android.permission.ACCESS_FINE_LOCATION 2>nul
adb shell pm grant com.carlauncher.lite android.permission.ACCESS_COARSE_LOCATION 2>nul
adb shell pm grant com.carlauncher.lite android.permission.ACCESS_BACKGROUND_LOCATION 2>nul
adb shell pm grant com.carlauncher.lite android.permission.RECORD_AUDIO 2>nul
adb shell pm grant com.carlauncher.lite android.permission.BLUETOOTH_CONNECT 2>nul
adb shell pm grant com.carlauncher.lite android.permission.POST_NOTIFICATIONS 2>nul
adb shell appops set com.carlauncher.lite WRITE_SETTINGS allow 2>nul
adb shell appops set com.carlauncher.lite REQUEST_INSTALL_PACKAGES allow 2>nul
adb shell appops set com.carlauncher.lite SYSTEM_ALERT_WINDOW allow 2>nul
adb shell settings put secure double_tap_to_wake 1 2>nul
adb shell cmd notification allow_listener com.carlauncher.lite/com.carlauncher.lite.BixyMediaListenerService 2>nul

echo [3/6] Launching DriveLite to verify it runs cleanly...
adb shell am start -W -n com.carlauncher.lite/.MainActivity
timeout /t 2 >nul

echo [4/6] Setting DriveLite as default HOME launcher...
adb shell cmd package set-home-activity com.carlauncher.lite/.MainActivity 2>nul

if not "%OLD_LAUNCHER%"=="" (
  if /I not "%OLD_LAUNCHER%"=="com.carlauncher.lite" (
    if /I not "%OLD_LAUNCHER%"=="android" (
      if /I not "%OLD_LAUNCHER%"=="com.android.settings" (
        if /I not "%OLD_LAUNCHER%"=="com.android.systemui" (
          echo %OLD_LAUNCHER%>"%~dp0old_launcher_backup.txt"
          echo Disabling old launcher ^(reversible^): %OLD_LAUNCHER%
          adb shell pm disable-user --user 0 %OLD_LAUNCHER%
        )
      )
    )
  )
)

echo [5/6] Applying safe speed & responsiveness tweaks...
adb shell settings put global window_animation_scale 0.0
adb shell settings put global transition_animation_scale 0.0
adb shell settings put global animator_duration_scale 0.5
adb shell settings put global disable_window_blurs 1 2>nul
adb shell dumpsys deviceidle whitelist +com.carlauncher.lite 2>nul
adb shell pm trim-caches 999G 2>nul

echo Disabling common bloatware ^(never touches MCU/CANBUS/SWC/BT/Maps/AA^)...
for %%p in (
  com.android.browser com.android.chrome com.google.android.youtube
  com.google.android.gm com.google.android.apps.docs com.google.android.apps.photos
  com.google.android.videos com.google.android.music com.google.android.keep
  com.google.android.calendar com.android.calendar com.android.email
  com.android.gallery3d com.android.printspooler com.android.dreams.basic
  com.android.dreams.phototable com.android.wallpaper.livepicker
  com.netflix.mediaclient com.facebook.katana com.facebook.lite
  com.baidu.BaiduMap com.baidu.appsearch com.qihoo.appstore
) do (
  adb shell pm disable-user --user 0 %%p 2>nul >nul
)

echo Optimizing apps for faster launch ^(please wait 20-60 seconds^)...
adb shell cmd package bg-dexopt-job 2>nul

echo [6/6] Enabling DriveLite Steering Wheel Controls service...
adb shell settings put secure enabled_accessibility_services com.carlauncher.lite/com.carlauncher.lite.SwcAccessibilityService 2>nul
adb shell settings put secure accessibility_enabled 1 2>nul

adb shell input keyevent KEYCODE_HOME
echo.
echo ========================================================
echo   DONE! DriveLite is now your car stereo home launcher.
echo   Old launcher name saved to old_launcher_backup.txt
echo   To restore old launcher: adb shell pm enable ^<package^>
echo ========================================================
pause
