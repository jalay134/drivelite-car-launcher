package com.carlauncher.lite;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Restarts offline GPS tracking cleanly when the car stereo boots up (ACC ON)
 * — only starting the foreground service when location permission is granted.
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
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(gps);
                } else {
                    context.startService(gps);
                }
            } catch (Exception ignored) {
            }
        }
    }
}
