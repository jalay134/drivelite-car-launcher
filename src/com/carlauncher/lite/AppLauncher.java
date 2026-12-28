package com.carlauncher.lite;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Smart app detector & launcher for aftermarket and stock Android car stereos.
 * Supports custom per-tile overrides saved in TripStore.
 */
public final class AppLauncher {
    public static final String TILE_ANDROID_AUTO = "android_auto";
    public static final String TILE_MAPS = "maps";
    public static final String TILE_MUSIC = "music";
    public static final String TILE_BLUETOOTH = "bluetooth";
    public static final String TILE_SETTINGS = "settings";

    private static final String[] CANDIDATES_AA = {
            "com.zjinnova.zlink",       // ZLink / ZLink5 (most common on TS10/FYT/UIS7862)
            "com.zjinnova.zlink5",
            "com.tlink.carplay",        // TLink
            "com.carlink.app",          // CarLink
            "gb.xxy.hr",                // Headunit Reloaded (HUR)
            "com.google.android.projection.gearhead", // Android Auto
            "com.nstudio.carplay",
            "net.easyconn",             // EasyConnection
            "cn.manstep.phonemirrorBox" // AutoKit (Carlinkit)
    };

    private static final String[] CANDIDATES_MAPS = {
            "com.google.android.apps.maps",
            "com.waze",
            "net.osmand.plus",
            "net.osmand",
            "app.organicmaps",
            "com.sygic.aura",
            "com.navitel",
            "com.here.app.maps",
            "com.autonavi.amapauto"
    };

    private static final String[] CANDIDATES_MUSIC = {
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "org.videolan.vlc",
            "com.maxmpz.audioplayer",
            "com.jio.media.jiobeats",
            "com.gaana",
            "com.bsbportal.music",
            "com.syu.music",            // FYT/SYU stock music
            "com.microntek.music",      // MTCD/MTCE stock music
            "com.tw.music",             // Topway stock music
            "com.xy.music",             // XYAUTO stock music
            "com.android.music"
    };

    private static final String[] CANDIDATES_BT = {
            "com.syu.bt",               // FYT/SYU Bluetooth phone
            "com.syu.bt.app",
            "com.microntek.bluetooth",  // MTCD/MTCE Bluetooth
            "com.goodocom.gocsdk",      // GocSDK BT dialer
            "com.autochips.bluetooth",  // MediaTek/AC8227L BT
            "com.tw.bt",                // Topway BT
            "com.xy.bt",                // XYAUTO BT
            "com.zbt.bluetooth",
            "com.bt.phone"
    };

    public static final class AppEntry {
        public final String label;
        public final String packageName;
        public final Drawable icon;

        public AppEntry(String label, String packageName, Drawable icon) {
            this.label = label;
            this.packageName = packageName;
            this.icon = icon;
        }
    }

    private static volatile List<AppEntry> cachedApps = null;
    private static volatile boolean loadingCache = false;

    public interface CacheCallback {
        void onAppsLoaded(List<AppEntry> apps);
    }

    private AppLauncher() {}

    public static String resolvePackage(Context context, String tileId) {
        PackageManager pm = context.getPackageManager();
        String custom = TripStore.get(context).getTilePackage(tileId);
        if (custom != null && isLaunchable(pm, custom)) {
            return custom;
        }
        String[] list = candidatesFor(tileId);
        if (list != null) {
            for (String pkg : list) {
                if (isLaunchable(pm, pkg)) {
                    return pkg;
                }
            }
        }
        return null;
    }

    public static String getTileSubtitle(Context context, String tileId) {
        if (TILE_SETTINGS.equals(tileId)) {
            String custom = TripStore.get(context).getTilePackage(tileId);
            if (custom != null) return getAppLabel(context, custom);
            return "Stereo & System";
        }
        String pkg = resolvePackage(context, tileId);
        if (pkg != null) {
            return getAppLabel(context, pkg);
        }
        switch (tileId) {
            case TILE_ANDROID_AUTO:
                return "Hold to pick AA / ZLink app";
            case TILE_MAPS:
                return "Navigation";
            case TILE_MUSIC:
                return "Audio Player";
            case TILE_BLUETOOTH:
                return "Bluetooth Settings";
            default:
                return "Tap to open";
        }
    }

    public static String getAppLabel(Context context, String packageName) {
        PackageManager pm = context.getPackageManager();
        try {
            ApplicationInfo ai = pm.getApplicationInfo(packageName, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (cs != null && cs.length() > 0) return cs.toString();
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return packageName;
    }

    public static boolean launchTile(Context context, String tileId) {
        String pkg = resolvePackage(context, tileId);
        if (pkg != null && launchPackage(context, pkg)) {
            return true;
        }

        // Clean fallbacks when no specific package was found
        Intent fallback = null;
        if (TILE_MAPS.equals(tileId)) {
            fallback = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"));
        } else if (TILE_MUSIC.equals(tileId)) {
            fallback = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC);
        } else if (TILE_BLUETOOTH.equals(tileId)) {
            fallback = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
        } else if (TILE_SETTINGS.equals(tileId)) {
            fallback = new Intent(Settings.ACTION_SETTINGS);
        } else if (TILE_ANDROID_AUTO.equals(tileId)) {
            Toast.makeText(context,
                    "No Android Auto / ZLink app found.\nLong-press this tile to choose one.",
                    Toast.LENGTH_LONG).show();
            return false;
        }

        if (fallback != null) {
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(fallback);
                return true;
            } catch (Exception ignored) {
            }
        }
        Toast.makeText(context, "App not found. Long-press tile to assign.", Toast.LENGTH_SHORT).show();
        return false;
    }

    public static boolean launchPackage(Context context, String packageName) {
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage(packageName);
            if (intent == null) return false;
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static List<AppEntry> getCachedApps() {
        return cachedApps;
    }

    public static void preloadAppsAsync(final Context context, final CacheCallback callback) {
        final Context appCtx = context.getApplicationContext();
        if (loadingCache) {
            return;
        }
        loadingCache = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<AppEntry> list = loadAppsWithIcons(appCtx);
                    cachedApps = list;
                    if (callback != null) {
                        callback.onAppsLoaded(list);
                    }
                } finally {
                    loadingCache = false;
                }
            }
        }).start();
    }

    public static List<AppEntry> listLaunchableApps(Context context) {
        List<AppEntry> c = cachedApps;
        if (c != null && !c.isEmpty()) {
            return c;
        }
        List<AppEntry> fresh = loadAppsWithIcons(context);
        cachedApps = fresh;
        return fresh;
    }

    private static List<AppEntry> loadAppsWithIcons(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN, null);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> infos = pm.queryIntentActivities(query, 0);

        Map<String, AppEntry> dedup = new LinkedHashMap<>();
        String selfPkg = context.getPackageName();
        for (ResolveInfo ri : infos) {
            String pkg = ri.activityInfo.packageName;
            if (selfPkg.equals(pkg) || dedup.containsKey(pkg)) continue;
            CharSequence label = ri.loadLabel(pm);
            String name = (label != null && label.length() > 0) ? label.toString() : pkg;
            Drawable icon = null;
            try {
                icon = ri.loadIcon(pm);
            } catch (Exception ignored) {
            }
            dedup.put(pkg, new AppEntry(name, pkg, icon));
        }
        List<AppEntry> list = new ArrayList<>(dedup.values());
        Collections.sort(list, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return list;
    }

    private static boolean isLaunchable(PackageManager pm, String pkg) {
        try {
            return pm.getLaunchIntentForPackage(pkg) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static String[] candidatesFor(String tileId) {
        switch (tileId) {
            case TILE_ANDROID_AUTO: return CANDIDATES_AA;
            case TILE_MAPS: return CANDIDATES_MAPS;
            case TILE_MUSIC: return CANDIDATES_MUSIC;
            case TILE_BLUETOOTH: return CANDIDATES_BT;
            default: return null;
        }
    }
}
