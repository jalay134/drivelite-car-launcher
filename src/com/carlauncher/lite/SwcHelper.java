package com.carlauncher.lite;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;

/**
 * Steering Wheel Control (SWC) action dispatcher, standard media-key forwarder,
 * and live key-event capture bridge for the in-app tester/remapper dialog.
 */
public final class SwcHelper {
    public static final String ACT_VOL_UP = "vol_up";
    public static final String ACT_VOL_DOWN = "vol_down";
    public static final String ACT_VOL_MUTE = "vol_mute";
    public static final String ACT_PLAY_PAUSE = "play_pause";
    public static final String ACT_NEXT = "next";
    public static final String ACT_PREV = "prev";
    public static final String ACT_STOP = "stop";
    public static final String ACT_HOME = "home";
    public static final String ACT_OPEN_AA = "open_aa";
    public static final String ACT_OPEN_MAPS = "open_maps";
    public static final String ACT_OPEN_MUSIC = "open_music";
    public static final String ACT_OPEN_BT = "open_bt";
    public static final String ACT_OPEN_SETTINGS = "open_settings";
    public static final String ACT_NEW_TRIP = "new_trip";
    public static final String ACT_VOICE = "voice";
    public static final String ACT_CLOCK_MODE = "clock_mode";
    public static final String ACT_BIXY_LISTEN = "bixy_listen";

    public static final String[] ACTION_IDS = {
            ACT_VOL_UP, ACT_VOL_DOWN, ACT_VOL_MUTE,
            ACT_PLAY_PAUSE, ACT_NEXT, ACT_PREV,
            ACT_HOME, ACT_OPEN_AA, ACT_OPEN_MAPS,
            ACT_OPEN_MUSIC, ACT_OPEN_BT, ACT_OPEN_SETTINGS,
            ACT_NEW_TRIP, ACT_VOICE, ACT_CLOCK_MODE, ACT_BIXY_LISTEN
    };

    public static final String[] ACTION_LABELS = {
            "Volume Up", "Volume Down", "Mute / Unmute",
            "Play / Pause", "Next Track", "Previous Track",
            "Go Home (DriveLite)", "Open Android Auto", "Open Maps",
            "Open Music", "Open Bluetooth", "Open Settings",
            "Start New Trip", "Voice Assistant (System)", "Screen Off (Show Clock)", "Ask Bixy (Listen Now)"
    };

    public interface KeyCaptureListener {
        void onKeyCaptured(int keyCode, int scanCode, String keyName, String deviceName);
    }

    private static volatile KeyCaptureListener captureListener;

    private SwcHelper() {}

    public static void setCaptureListener(KeyCaptureListener listener) {
        captureListener = listener;
    }

    public static boolean notifyIfCapturing(KeyEvent event) {
        KeyCaptureListener l = captureListener;
        if (l == null || event == null) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            String dev = event.getDevice() != null ? event.getDevice().getName() : "unknown";
            l.onKeyCaptured(event.getKeyCode(), event.getScanCode(),
                    KeyEvent.keyCodeToString(event.getKeyCode()), dev);
        }
        return true;
    }

    public static String labelForAction(String actionId) {
        if (actionId == null) return "None";
        for (int i = 0; i < ACTION_IDS.length; i++) {
            if (ACTION_IDS[i].equals(actionId)) return ACTION_LABELS[i];
        }
        return actionId;
    }

    /**
     * Checks custom SWC remaps first (by keyCode, then by scanCode),
     * and handles them on ACTION_DOWN.
     * Returns true if consumed.
     */
    public static boolean handleCustomMapping(Context context, KeyEvent event) {
        if (event == null) return false;
        TripStore store = TripStore.get(context);
        String action = store.getSwcActionByKeyCode(event.getKeyCode());
        if (action == null && event.getScanCode() > 0) {
            action = store.getSwcActionByScanCode(event.getScanCode());
        }
        if (action == null) return false;

        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            executeAction(context, action);
        }
        return true;
    }

    /**
     * Ensures standard hardware steering wheel media/volume keys are never swallowed
     * by the launcher home screen.
     */
    public static boolean handleStandardSwcKey(Context context, KeyEvent event) {
        if (event == null) return false;
        int code = event.getKeyCode();
        switch (code) {
            case KeyEvent.KEYCODE_VOLUME_UP:
                if (event.getAction() == KeyEvent.ACTION_DOWN) adjustVolume(context, AudioManager.ADJUST_RAISE);
                return true;
            case KeyEvent.KEYCODE_VOLUME_DOWN:
                if (event.getAction() == KeyEvent.ACTION_DOWN) adjustVolume(context, AudioManager.ADJUST_LOWER);
                return true;
            case KeyEvent.KEYCODE_VOLUME_MUTE:
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) toggleMute(context);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    sendMediaKey(context, code);
                }
                return true;
            case KeyEvent.KEYCODE_VOICE_ASSIST:
            case KeyEvent.KEYCODE_ASSIST:
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    executeAction(context, ACT_VOICE);
                }
                return true;
            default:
                return false;
        }
    }

    public static void executeAction(Context context, String action) {
        switch (action) {
            case ACT_VOL_UP:
                adjustVolume(context, AudioManager.ADJUST_RAISE);
                break;
            case ACT_VOL_DOWN:
                adjustVolume(context, AudioManager.ADJUST_LOWER);
                break;
            case ACT_VOL_MUTE:
                toggleMute(context);
                break;
            case ACT_PLAY_PAUSE:
                sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                break;
            case ACT_NEXT:
                BixyMediaListenerService.nextTrack(context);
                break;
            case ACT_PREV:
                BixyMediaListenerService.previousTrack(context);
                break;
            case ACT_STOP:
                BixyMediaListenerService.stop(context);
                break;
            case ACT_HOME: {
                Intent home = new Intent(context, MainActivity.class);
                home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                context.startActivity(home);
                break;
            }
            case ACT_OPEN_AA:
                AppLauncher.launchTile(context, AppLauncher.TILE_ANDROID_AUTO);
                break;
            case ACT_OPEN_MAPS:
                AppLauncher.launchTile(context, AppLauncher.TILE_MAPS);
                break;
            case ACT_OPEN_MUSIC:
                AppLauncher.launchTile(context, AppLauncher.TILE_MUSIC);
                break;
            case ACT_OPEN_BT:
                AppLauncher.launchTile(context, AppLauncher.TILE_BLUETOOTH);
                break;
            case ACT_OPEN_SETTINGS:
                AppLauncher.launchTile(context, AppLauncher.TILE_SETTINGS);
                break;
            case ACT_NEW_TRIP: {
                try {
                    boolean hasLoc = Build.VERSION.SDK_INT < 23
                            || context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                            == android.content.pm.PackageManager.PERMISSION_GRANTED;
                    if (hasLoc) {
                        Intent svc = new Intent(context, GpsTrackerService.class);
                        svc.setAction(GpsTrackerService.ACTION_NEW_TRIP);
                        if (Build.VERSION.SDK_INT >= 26) {
                            context.startForegroundService(svc);
                        } else {
                            context.startService(svc);
                        }
                    } else {
                        TripStore.get(context).startNewTrip();
                    }
                } catch (Exception ignored) {
                }
                break;
            }
            case ACT_VOICE: {
                Intent voice = new Intent(Intent.ACTION_VOICE_COMMAND);
                voice.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(voice);
                } catch (Exception ignored) {
                }
                break;
            }
            case ACT_CLOCK_MODE: {
                Intent toggle = new Intent(context, MainActivity.class);
                toggle.setAction(MainActivity.ACTION_TOGGLE_CLOCK);
                toggle.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                context.startActivity(toggle);
                break;
            }
            case ACT_BIXY_LISTEN: {
                try {
                    boolean hasMic = Build.VERSION.SDK_INT < 23
                            || context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                            == android.content.pm.PackageManager.PERMISSION_GRANTED;
                    Intent listen = new Intent(context, BixyService.class);
                    listen.setAction(BixyService.ACTION_LISTEN_NOW);
                    if (Build.VERSION.SDK_INT >= 26 && hasMic && TripStore.get(context).isBixyEnabled()) {
                        context.startForegroundService(listen);
                    } else {
                        context.startService(listen);
                    }
                } catch (Exception ignored) {
                }
                break;
            }
        }
    }

    private static void adjustVolume(Context context, int direction) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
        }
    }

    private static void toggleMute(Context context) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        if (Build.VERSION.SDK_INT >= 23) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
        } else {
            am.setStreamMute(AudioManager.STREAM_MUSIC, true);
        }
    }

    private static void sendMediaKey(Context context, int keyCode) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        long now = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }

    public static boolean isAccessibilityEnabled(Context context) {
        try {
            String enabled = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (enabled == null) return false;
            String expected = context.getPackageName() + "/" + SwcAccessibilityService.class.getName();
            String expectedShort = context.getPackageName() + "/.SwcAccessibilityService";
            return enabled.contains(expected) || enabled.contains(expectedShort);
        } catch (Exception e) {
            return false;
        }
    }
}
