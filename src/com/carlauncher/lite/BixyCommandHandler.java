package com.carlauncher.lite;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Natural offline command parser & executor for BIXY.
 * Handles Android Auto & local media (skip/change/prev/play/pause/+10s/-10s),
 * Wi-Fi, Bluetooth, Brightness, Volume, Launcher tiles, Screen-Off Clock,
 * live GPS readouts, and Bixy ON/OFF control.
 */
public final class BixyCommandHandler {
    private static final Pattern NUMBER_PATTERN = Pattern.compile("(\\d{1,3})");

    public static final class Result {
        public final boolean matched;
        public final String spokenReply;
        public final boolean disableBixy;

        public Result(boolean matched, String spokenReply, boolean disableBixy) {
            this.matched = matched;
            this.spokenReply = spokenReply;
            this.disableBixy = disableBixy;
        }
    }

    private BixyCommandHandler() {}

    public static Result execute(Context context, String rawCommand) {
        if (rawCommand == null) return new Result(false, null, false);
        String cmd = rawCommand.toLowerCase(Locale.US).trim();
        if (cmd.isEmpty()) return new Result(false, null, false);

        // --- 1. Turn off Bixy itself ---
        if (hasAny(cmd, "turn off bixy", "turn off bixie", "disable bixy",
                "stop listening", "go to sleep", "bixy off", "shutdown bixy")) {
            return new Result(true, "Turning off Bixy. Tap Bixy anytime to turn me back on.", true);
        }

        // --- 2. Seek forward / backward (supports custom seconds, defaults to 10s) ---
        if (hasAny(cmd, "forward", "ahead", "skip ahead", "fast forward", "seek forward")) {
            int secs = extractNumber(cmd, 10, 5, 180);
            String msg = BixyMediaListenerService.seekBy(context, secs * 1000L);
            return new Result(true, msg, false);
        }
        if (hasAny(cmd, "reverse", "rewind", "backward", "go back 10", "back 10", "seek back", "back seconds", "seconds back")) {
            int secs = extractNumber(cmd, 10, 5, 180);
            String msg = BixyMediaListenerService.seekBy(context, -secs * 1000L);
            return new Result(true, msg, false);
        }

        // --- 3. Track navigation (works in Android Auto + local music apps) ---
        if (hasAny(cmd, "next track", "next song", "change track", "change song", "change the track",
                "change the song", "skip track", "skip song", "skip the track", "skip this song",
                "play next", "next music") || cmd.equals("next") || cmd.equals("skip")) {
            return new Result(true, BixyMediaListenerService.nextTrack(context), false);
        }
        if (hasAny(cmd, "previous track", "previous song", "prev track", "prev song",
                "play previous", "last song", "last track", "go back track", "previous music", "back song")
                || cmd.equals("previous") || cmd.equals("prev")) {
            return new Result(true, BixyMediaListenerService.previousTrack(context), false);
        }
        if (hasAny(cmd, "pause music", "pause song", "pause track", "stop music", "stop song", "stop playing")
                || cmd.equals("pause") || cmd.equals("stop")) {
            return new Result(true, BixyMediaListenerService.pause(context), false);
        }
        if (hasAny(cmd, "play music", "resume music", "resume song", "continue music", "start music", "unpause")
                || cmd.equals("play") || cmd.equals("resume")) {
            return new Result(true, BixyMediaListenerService.play(context), false);
        }

        // --- 4. Wi-Fi toggle ---
        if (hasAny(cmd, "turn on wifi", "turn on wi-fi", "wifi on", "wi-fi on", "enable wifi", "enable wi-fi", "switch on wifi")) {
            return new Result(true, setWifiEnabled(context, true), false);
        }
        if (hasAny(cmd, "turn off wifi", "turn off wi-fi", "wifi off", "wi-fi off", "disable wifi", "disable wi-fi", "switch off wifi")) {
            return new Result(true, setWifiEnabled(context, false), false);
        }

        // --- 5. Bluetooth toggle ---
        if (hasAny(cmd, "turn on bluetooth", "bluetooth on", "enable bluetooth", "switch on bluetooth")) {
            return new Result(true, setBluetoothEnabled(context, true), false);
        }
        if (hasAny(cmd, "turn off bluetooth", "bluetooth off", "disable bluetooth", "switch off bluetooth")) {
            return new Result(true, setBluetoothEnabled(context, false), false);
        }

        // --- 6. Brightness control ---
        if (cmd.contains("brightness") || hasAny(cmd, "brighter", "dimmer", "dim screen", "dim display")) {
            return new Result(true, adjustBrightness(context, cmd), false);
        }

        // --- 7. Volume control ---
        if (cmd.contains("volume") || hasAny(cmd, "louder", "quieter", "softer", "mute", "unmute", "silence")) {
            return new Result(true, adjustVolume(context, cmd), false);
        }

        // --- 8. Screen-off Clock Mode / Wake ---
        if (hasAny(cmd, "screen off", "turn off screen", "clock mode", "night clock", "show clock", "show time", "dark screen", "lights out")) {
            Intent i = new Intent(context, MainActivity.class);
            i.setAction(MainActivity.ACTION_CLOCK_ON);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(i);
            return new Result(true, "Showing clock.", false);
        }
        if (hasAny(cmd, "screen on", "wake up", "show screen", "show dashboard", "turn on screen", "wake screen")) {
            wakeScreen(context);
            Intent i = new Intent(context, MainActivity.class);
            i.setAction(MainActivity.ACTION_CLOCK_OFF);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(i);
            return new Result(true, "Dashboard on.", false);
        }

        // --- 9. Trip & GPS voice readouts ---
        if (hasAny(cmd, "new trip", "start new trip", "reset trip")) {
            Intent svc = new Intent(context, GpsTrackerService.class);
            svc.setAction(GpsTrackerService.ACTION_NEW_TRIP);
            startServiceCompat(context, svc);
            return new Result(true, "Started a new trip.", false);
        }
        if (hasAny(cmd, "my speed", "current speed", "how fast")) {
            boolean mph = TripStore.get(context).isUseMph();
            int spd = TripStore.formatSpeed(GpsTrackerService.latestSpeedKmh, mph);
            return new Result(true, "Your speed is " + spd + (mph ? " miles per hour." : " kilometers per hour."), false);
        }
        if (hasAny(cmd, "average speed", "avg speed")) {
            TripStore store = TripStore.get(context);
            TripStore.Snapshot s = store.getSnapshot();
            boolean mph = store.isUseMph();
            int avg = TripStore.formatSpeed(TripStore.computeAvgKmh(s.tripMeters, s.tripStartMs, System.currentTimeMillis()), mph);
            return new Result(true, "Your trip average speed is " + avg + (mph ? " miles per hour." : " kilometers per hour."), false);
        }
        if (hasAny(cmd, "today distance", "today total", "how far today", "total distance")) {
            TripStore store = TripStore.get(context);
            TripStore.Snapshot s = store.getSnapshot();
            boolean mph = store.isUseMph();
            return new Result(true, "Today you travelled " + TripStore.formatDistance(s.todayMeters, mph)
                    + (mph ? " miles." : " kilometers."), false);
        }
        if (hasAny(cmd, "trip distance", "this trip", "current trip")) {
            TripStore store = TripStore.get(context);
            TripStore.Snapshot s = store.getSnapshot();
            boolean mph = store.isUseMph();
            return new Result(true, "Current trip " + s.tripNumber + " is " + TripStore.formatDistance(s.tripMeters, mph)
                    + (mph ? " miles." : " kilometers."), false);
        }

        // --- 10. Open core stereo apps & drawer ---
        if (hasAny(cmd, "all apps", "open apps", "app list", "show apps", "app drawer")) {
            Intent i = new Intent(context, MainActivity.class);
            i.setAction(MainActivity.ACTION_OPEN_APPS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(i);
            return new Result(true, "Opening all apps.", false);
        }
        if (hasAny(cmd, "android auto", "open zlink", "carplay")) {
            AppLauncher.launchTile(context, AppLauncher.TILE_ANDROID_AUTO);
            return new Result(true, "Opening Android Auto.", false);
        }
        if (hasAny(cmd, "open maps", "open map", "navigation", "navigate") || cmd.equals("maps")) {
            AppLauncher.launchTile(context, AppLauncher.TILE_MAPS);
            return new Result(true, "Opening Maps.", false);
        }
        if (hasAny(cmd, "open music", "open spotify", "open player") || cmd.equals("music")) {
            AppLauncher.launchTile(context, AppLauncher.TILE_MUSIC);
            return new Result(true, "Opening Music.", false);
        }
        if (hasAny(cmd, "open bluetooth", "bluetooth settings", "phone calls")) {
            AppLauncher.launchTile(context, AppLauncher.TILE_BLUETOOTH);
            return new Result(true, "Opening Bluetooth.", false);
        }
        if (cmd.equals("open settings") || cmd.equals("settings")) {
            AppLauncher.launchTile(context, AppLauncher.TILE_SETTINGS);
            return new Result(true, "Opening Settings.", false);
        }
        if (hasAny(cmd, "go home", "open home", "home screen") || cmd.equals("home")) {
            Intent home = new Intent(context, MainActivity.class);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(home);
            return new Result(true, "Going home.", false);
        }

        // --- 11. Dynamic "open <any installed app>" (e.g. YouTube, YT Music, Car Settings, BlackHole) ---
        if (cmd.startsWith("open ") || cmd.startsWith("launch ") || cmd.startsWith("start ")) {
            String query = cmd.replaceFirst("^(open|launch|start)\\s+", "").trim();
            if (!query.isEmpty()) {
                for (AppLauncher.AppEntry entry : AppLauncher.listLaunchableApps(context)) {
                    String lbl = entry.label.toLowerCase(Locale.US);
                    if (lbl.equals(query) || lbl.contains(query) || query.contains(lbl)) {
                        AppLauncher.launchPackage(context, entry.packageName);
                        return new Result(true, "Opening " + entry.label + ".", false);
                    }
                }
            }
        }

        return new Result(false, null, false);
    }

    @SuppressWarnings("deprecation")
    private static void wakeScreen(Context context) {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                android.os.PowerManager.WakeLock wl = pm.newWakeLock(
                        android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | android.os.PowerManager.ON_AFTER_RELEASE,
                        "drivelite:bixy_wake"
                );
                wl.acquire(3000L);
            }
        } catch (Exception ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private static String setWifiEnabled(Context context, boolean enable) {
        try {
            if (Build.VERSION.SDK_INT < 29) {
                WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    wm.setWifiEnabled(enable);
                    return enable ? "Wi-Fi turned on." : "Wi-Fi turned off.";
                }
            }
        } catch (Exception ignored) {
        }
        // Android 10+ restricts direct Wi-Fi toggles by non-system apps -> open quick Wi-Fi panel
        try {
            Intent panel = Build.VERSION.SDK_INT >= 29
                    ? new Intent(Settings.Panel.ACTION_WIFI)
                    : new Intent(Settings.ACTION_WIFI_SETTINGS);
            panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(panel);
            return enable ? "Opening Wi-Fi panel to turn on." : "Opening Wi-Fi panel to turn off.";
        } catch (Exception ignored) {
            return "Could not open Wi-Fi settings.";
        }
    }

    @SuppressWarnings("deprecation")
    private static String setBluetoothEnabled(Context context, boolean enable) {
        try {
            if (Build.VERSION.SDK_INT < 33) {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter != null) {
                    boolean ok = enable ? adapter.enable() : adapter.disable();
                    if (ok) return enable ? "Bluetooth turned on." : "Bluetooth turned off.";
                }
            }
        } catch (RuntimeException ignored) {
        }
        try {
            Intent bt = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
            bt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(bt);
            return enable ? "Opening Bluetooth to turn on." : "Opening Bluetooth to turn off.";
        } catch (Exception ignored) {
            return "Could not open Bluetooth settings.";
        }
    }

    private static String adjustBrightness(Context context, String cmd) {
        int current = 128;
        try {
            current = Settings.System.getInt(context.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        } catch (Exception ignored) {
        }

        int target = current;
        if (hasAny(cmd, "max brightness", "full brightness", "highest brightness", "100 percent")) {
            target = 255;
        } else if (hasAny(cmd, "min brightness", "lowest brightness", "minimum brightness")) {
            target = 15;
        } else if (hasAny(cmd, "up", "increase", "brighter", "higher", "raise")) {
            target = Math.min(255, current + 50);
        } else if (hasAny(cmd, "down", "decrease", "dim", "lower")) {
            target = Math.max(15, current - 50);
        } else {
            int pct = extractNumber(cmd, -1, 5, 100);
            if (pct > 0) {
                target = Math.max(15, Math.min(255, Math.round(pct * 255f / 100f)));
            }
        }

        int percentOut = Math.round(target * 100f / 255f);
        try {
            if (Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(context)) {
                Settings.System.putInt(context.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(context.getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, target);
                return "Brightness set to " + percentOut + " percent.";
            }
        } catch (Exception ignored) {
        }

        // Fallback: open Display settings and notify MainActivity window brightness
        Intent disp = new Intent(context, MainActivity.class);
        disp.setAction(MainActivity.ACTION_SET_WINDOW_BRIGHTNESS);
        disp.putExtra(MainActivity.EXTRA_BRIGHTNESS, target / 255f);
        disp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            context.startActivity(disp);
        } catch (Exception ignored) {
        }
        return "Screen brightness set to " + percentOut + " percent.";
    }

    private static String adjustVolume(Context context, String cmd) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return "Audio unavailable.";
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);

        if (cmd.contains("unmute")) {
            if (Build.VERSION.SDK_INT >= 23) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI);
            }
            return "Unmuted.";
        }
        if (hasAny(cmd, "mute", "silence", "quiet")) {
            if (Build.VERSION.SDK_INT >= 23) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
            }
            return "Muted.";
        }
        if (hasAny(cmd, "max volume", "full volume")) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI);
            return "Volume at max.";
        }
        if (hasAny(cmd, "up", "increase", "louder", "raise", "higher")) {
            int step = Math.max(1, max / 8);
            int target = Math.min(max, cur + step);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
            return "Volume up.";
        }
        if (hasAny(cmd, "down", "decrease", "lower", "softer", "quieter")) {
            int step = Math.max(1, max / 8);
            int target = Math.max(0, cur - step);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
            return "Volume down.";
        }

        int num = extractNumber(cmd, -1, 0, 100);
        if (num >= 0) {
            int target = cmd.contains("percent") || num > max
                    ? Math.round((num / 100f) * max)
                    : num;
            target = Math.max(0, Math.min(max, target));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
            return "Volume set to " + Math.round(target * 100f / max) + " percent.";
        }

        return "Volume adjusted.";
    }

    private static int extractNumber(String text, int fallback, int min, int max) {
        Matcher m = NUMBER_PATTERN.matcher(text);
        if (m.find()) {
            try {
                int v = Integer.parseInt(m.group(1));
                if (v >= min && v <= max) return v;
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static boolean hasAny(String text, String... phrases) {
        for (String p : phrases) {
            if (text.contains(p)) return true;
        }
        return false;
    }

    private static void startServiceCompat(Context context, Intent intent) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }
}
