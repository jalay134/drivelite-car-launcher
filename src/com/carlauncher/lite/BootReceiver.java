package com.carlauncher.lite;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Restarts offline GPS tracking and Bixy voice assistant (with startup welcome chime)
 * cleanly when the car stereo boots up (ACC ON) — only starting foreground services
 * when the matching runtime permissions are already granted.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        TripStore.get(context).checkAutoNewTrip(System.currentTimeMillis());

        boolean hasLoc = Build.VERSION.SDK_INT < 23
                || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (hasLoc) {
            Intent gps = new Intent(context, GpsTrackerService.class);
            startForegroundCompat(context, gps);
        }

        boolean hasMic = Build.VERSION.SDK_INT < 23
                || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        TripStore store = TripStore.get(context);
        if (hasMic && (store.isBixyEnabled() || store.isBixyGreetingEnabled())) {
            Intent bixy = new Intent(context, BixyService.class);
            bixy.setAction(BixyService.ACTION_GREET_IF_DUE);
            startForegroundCompat(context, bixy);
        }
    }

    private static void startForegroundCompat(Context context, Intent svc) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(svc);
            } else {
                context.startService(svc);
            }
        } catch (Exception ignored) {
        }
    }
}
