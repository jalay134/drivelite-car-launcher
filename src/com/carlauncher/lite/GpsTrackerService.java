package com.carlauncher.lite;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Pure offline GPS foreground service (zero internet / zero Play Services).
 * Uses a PARTIAL_WAKE_LOCK + screen-state receiver + 30s watchdog so speed,
 * Today distance, Trip distance, and avg speed continue updating even when
 * Android Auto is in the foreground or the car screen is turned off.
 */
public class GpsTrackerService extends Service implements LocationListener {
    public static final String ACTION_GPS_UPDATE = "com.carlauncher.lite.GPS_UPDATE";
    public static final String ACTION_NEW_TRIP = "com.carlauncher.lite.NEW_TRIP";
    public static final String ACTION_RESET_DAY = "com.carlauncher.lite.RESET_DAY";

    public static final String EXTRA_SPEED_KMH = "speed_kmh";
    public static final String EXTRA_ACCURACY_M = "accuracy_m";
    public static final String EXTRA_GPS_LOCKED = "gps_locked";

    private static final String CHANNEL_ID = "drivelite_gps";
    private static final int NOTIF_ID = 1001;

    private static final float MAX_ACCURACY_METERS = 28f;
    private static final float MIN_MOVE_METERS = 5f;
    private static final float MIN_SPEED_MPS = 0.75f;   // ~2.7 km/h to suppress parked drift
    private static final float MAX_SPEED_MPS = 72f;     // ~260 km/h spike guard
    private static final long WATCHDOG_INTERVAL_MS = 30_000L;
    private static final long NOTIF_MIN_INTERVAL_MS = 2_000L;

    // Shared in-process state so MainActivity displays live values immediately on resume
    public static volatile float latestSpeedKmh = 0f;
    public static volatile float latestAccuracyM = -1f;
    public static volatile boolean latestGpsLocked = false;

    private LocationManager locationManager;
    private PowerManager.WakeLock wakeLock;
    private Location lastAcceptedLocation;
    private float currentSpeedKmh = 0f;
    private float currentAccuracyM = -1f;
    private boolean gpsLocked = false;
    private boolean trackingActive = false;
    private long lastFixWallMs = 0L;
    private long lastNotifUpdateMs = 0L;
    private boolean screenReceiverRegistered = false;
    private ConnectivityManager.NetworkCallback wifiCallback;
    private boolean wifiCallbackRegistered = false;
    private volatile boolean shuttingDown = false;
    private volatile boolean allowRealSleepOnce = false;

    private final float[] distResult = new float[1];
    private final Handler watchdogHandler = new Handler(Looper.getMainLooper());

    private final Runnable showTapWakeRunnable = new Runnable() {
        @Override
        public void run() {
            if (shuttingDown || allowRealSleepOnce) {
                allowRealSleepOnce = false;
                return;
            }
            TripStore store = TripStore.get(GpsTrackerService.this);
            if (!store.isTapToWakeEnabled()) return;

            if (TapWakeOverlay.canDrawOverlays(GpsTrackerService.this)) {
                TapWakeOverlay.show(GpsTrackerService.this);
            } else {
                // Fallback when overlay permission isn't granted yet: wake into DriveLite's Night Clock
                TapWakeOverlay.pulseWakeScreen(GpsTrackerService.this, false);
                try {
                    Intent i = new Intent(GpsTrackerService.this, MainActivity.class);
                    i.setAction(MainActivity.ACTION_CLOCK_ON);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(i);
                } catch (Exception ignored) {
                }
            }
        }
    };

    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            // If GPS has been silent for >20s (e.g. aggressive head-unit sleep or AA handoff), re-register
            if (!trackingActive || (lastFixWallMs > 0L && now - lastFixWallMs > 20_000L)) {
                ensureWakeLock();
                startGpsUpdates();
            }
            // If no recent fix in >10s, don't freeze stale speed on screen
            if (lastFixWallMs > 0L && now - lastFixWallMs > 10_000L && currentSpeedKmh > 0f) {
                currentSpeedKmh = 0f;
                publishLiveState();
                broadcastUpdate();
            }
            // Auto-sync pending trips/odometer if stereo is on Wi-Fi with real internet
            TripStore store = TripStore.get(GpsTrackerService.this);
            if (store.isCloudPaired() && (store.countUnsyncedTrips() > 0 || store.isOdometerDirty())) {
                CloudSyncManager.syncOnInternetWifi(GpsTrackerService.this);
            }
            watchdogHandler.postDelayed(this, WATCHDOG_INTERVAL_MS);
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SHUTDOWN.equals(action)
                    || "com.xyauto.broadcast.ACC_OFF".equals(action)
                    || "com.syu.ms.ACC_OFF".equals(action)
                    || "com.qf.action.ACC_OFF".equals(action)
                    || "android.intent.action.QUICKBOOT_POWEROFF".equals(action)) {
                shuttingDown = true;
                watchdogHandler.removeCallbacks(showTapWakeRunnable);
                TapWakeOverlay.hideSilently(context);
                return;
            }
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                ensureWakeLock();
                startGpsUpdates();
                broadcastUpdate();

                if (shuttingDown || !TripStore.get(context).isTapToWakeEnabled()) {
                    return;
                }
                long now = System.currentTimeMillis();
                // Pressing Power again while already in 1-Tap Wake standby allows real deep sleep
                if (TapWakeOverlay.canBypassToRealSleep(now)) {
                    allowRealSleepOnce = true;
                    watchdogHandler.removeCallbacks(showTapWakeRunnable);
                    TapWakeOverlay.hideSilently(context);
                    return;
                }
                // Enter pitch-black 1-Tap Wake standby so a single screen tap wakes while driving
                if (!TapWakeOverlay.isShowing()) {
                    watchdogHandler.removeCallbacks(showTapWakeRunnable);
                    watchdogHandler.postDelayed(showTapWakeRunnable, 220L);
                }
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                shuttingDown = false;
                allowRealSleepOnce = false;
                ensureWakeLock();
                startGpsUpdates();
                broadcastUpdate();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        createNotificationChannel();
        if (!startForegroundSafely()) {
            stopSelf();
            return;
        }
        ensureWakeLock();
        registerScreenReceiver();
        registerWifiSyncCallback();
        startGpsUpdates();
        watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_INTERVAL_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!hasLocationPermission()) {
            // Avoid Android 14 FGS crash if started before GPS permission is granted
            if (intent != null && intent.getAction() != null) {
                String action = intent.getAction();
                if (ACTION_NEW_TRIP.equals(action)) {
                    TripStore.get(this).startNewTrip();
                } else if (ACTION_RESET_DAY.equals(action)) {
                    TripStore.get(this).resetDay();
                }
            }
            broadcastUpdate();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!startForegroundSafely()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            if (ACTION_NEW_TRIP.equals(action)) {
                TripStore.get(this).startNewTrip();
                lastAcceptedLocation = null;
                updateNotification(TripStore.get(this).getSnapshot(), true);
                broadcastUpdate();
                CloudSyncManager.syncOnInternetWifi(this);
            } else if (ACTION_RESET_DAY.equals(action)) {
                TripStore.get(this).resetDay();
                lastAcceptedLocation = null;
                updateNotification(TripStore.get(this).getSnapshot(), true);
                broadcastUpdate();
            }
        }
        TripStore.get(this).ensureCurrentDate();
        TripStore.get(this).checkAutoNewTrip(System.currentTimeMillis());
        ensureWakeLock();
        if (!trackingActive) {
            startGpsUpdates();
        }
        broadcastUpdate();
        return START_STICKY;
    }

    private void ensureWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "drivelite:gps_tracking");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                // Keep CPU alive cleanly while stereo is powered on
                wakeLock.acquire();
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    private void registerScreenReceiver() {
        if (screenReceiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SHUTDOWN);
        filter.addAction("android.intent.action.QUICKBOOT_POWEROFF");
        filter.addAction("com.xyauto.broadcast.ACC_OFF");
        filter.addAction("com.syu.ms.ACC_OFF");
        filter.addAction("com.qf.action.ACC_OFF");
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(screenReceiver, filter);
            }
            screenReceiverRegistered = true;
        } catch (Exception ignored) {
        }
    }

    private void unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return;
        try {
            unregisterReceiver(screenReceiver);
        } catch (Exception ignored) {
        }
        screenReceiverRegistered = false;
    }

    private void registerWifiSyncCallback() {
        if (wifiCallbackRegistered || Build.VERSION.SDK_INT < 23) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            wifiCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    watchdogHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            CloudSyncManager.syncOnInternetWifi(GpsTrackerService.this);
                        }
                    }, 1_800L);
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    if (caps != null
                            && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                        watchdogHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                CloudSyncManager.syncOnInternetWifi(GpsTrackerService.this);
                            }
                        });
                    }
                }
            };
            cm.registerNetworkCallback(req, wifiCallback);
            wifiCallbackRegistered = true;
        } catch (Exception ignored) {
        }
    }

    private void unregisterWifiSyncCallback() {
        if (!wifiCallbackRegistered || wifiCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(wifiCallback);
        } catch (Exception ignored) {
        }
        wifiCallbackRegistered = false;
        wifiCallback = null;
    }

    private boolean startForegroundSafely() {
        if (!hasLocationPermission()) {
            return false;
        }
        Notification notif = buildNotification("Tracking offline via GPS");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(NOTIF_ID, notif);
            }
            return true;
        } catch (Exception e) {
            // Try untyped fallback on pre-Android 14 quirky OEM ROMs
            if (Build.VERSION.SDK_INT < 34) {
                try {
                    startForeground(NOTIF_ID, notif);
                    return true;
                } catch (Exception ignored) {
                }
            }
            return false;
        }
    }

    private void startGpsUpdates() {
        if (locationManager == null) return;
        if (!hasLocationPermission()) {
            gpsLocked = false;
            publishLiveState();
            return;
        }
        try {
            // Remove old registration first to prevent duplicate callbacks after watchdog re-bind
            locationManager.removeUpdates(this);
        } catch (Exception ignored) {
        }
        try {
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1000L,  // 1 second cadence
                    0f,
                    this,
                    Looper.getMainLooper()
            );
            trackingActive = true;
            Location last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last != null && last.getAccuracy() <= MAX_ACCURACY_METERS) {
                currentAccuracyM = last.getAccuracy();
                long ageMs = System.currentTimeMillis() - last.getTime();
                if (ageMs < 30_000L) {
                    gpsLocked = true;
                    lastFixWallMs = last.getTime();
                    if (lastAcceptedLocation == null) {
                        lastAcceptedLocation = last;
                    }
                }
            }
            publishLiveState();
        } catch (Exception ignored) {
            trackingActive = false;
        }
    }

    private boolean hasLocationPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location == null) return;

        long nowMs = System.currentTimeMillis();
        lastFixWallMs = nowMs;

        TripStore store = TripStore.get(this);
        store.ensureCurrentDate();
        if (store.checkAutoNewTrip(nowMs)) {
            CloudSyncManager.syncOnInternetWifi(this);
        }

        float accuracy = location.hasAccuracy() ? location.getAccuracy() : 999f;
        currentAccuracyM = accuracy;

        if (accuracy > MAX_ACCURACY_METERS) {
            gpsLocked = false;
            publishLiveState();
            broadcastUpdate();
            return;
        }

        gpsLocked = true;

        float reportedSpeedMps = location.hasSpeed() ? location.getSpeed() : -1f;
        float speedKmh = reportedSpeedMps >= 0f ? reportedSpeedMps * 3.6f : 0f;

        if (lastAcceptedLocation != null) {
            Location.distanceBetween(
                    lastAcceptedLocation.getLatitude(),
                    lastAcceptedLocation.getLongitude(),
                    location.getLatitude(),
                    location.getLongitude(),
                    distResult
            );
            float deltaM = distResult[0];
            long dtMs = Math.max(250L, location.getTime() - lastAcceptedLocation.getTime());
            float impliedSpeedMps = deltaM / (dtMs / 1000f);

            if (reportedSpeedMps < 0f) {
                speedKmh = impliedSpeedMps * 3.6f;
            }

            boolean validSpikeFree = impliedSpeedMps <= MAX_SPEED_MPS && deltaM <= 800f;
            boolean moving = deltaM >= MIN_MOVE_METERS &&
                    ((reportedSpeedMps >= MIN_SPEED_MPS) || (reportedSpeedMps < 0f && impliedSpeedMps >= MIN_SPEED_MPS));

            if (!validSpikeFree) {
                // Re-anchor after a large gap (e.g., tunnel or ACC sleep) without adding bogus distance
                lastAcceptedLocation = location;
                currentSpeedKmh = speedKmh > 250f ? 0f : speedKmh;
                publishLiveState();
                broadcastUpdate();
                return;
            }

            if (moving) {
                store.addDistance(deltaM, speedKmh, nowMs, location.getLatitude(), location.getLongitude());
                lastAcceptedLocation = location;
            } else if (deltaM > 0f && reportedSpeedMps < 0.4f) {
                // Stationary: keep speed cleanly at zero and avoid drift accumulation
                speedKmh = 0f;
            }
        } else {
            lastAcceptedLocation = location;
        }

        if (speedKmh < 2.0f) speedKmh = 0f;
        currentSpeedKmh = speedKmh;

        publishLiveState();
        updateNotification(store.getSnapshot(), false);
        broadcastUpdate();
    }

    private void publishLiveState() {
        latestSpeedKmh = currentSpeedKmh;
        latestAccuracyM = currentAccuracyM;
        latestGpsLocked = gpsLocked;
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {}

    @Override
    public void onProviderEnabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider)) {
            startGpsUpdates();
        }
    }

    @Override
    public void onProviderDisabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider)) {
            gpsLocked = false;
            currentSpeedKmh = 0f;
            publishLiveState();
            broadcastUpdate();
        }
    }

    private void broadcastUpdate() {
        Intent i = new Intent(ACTION_GPS_UPDATE);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_SPEED_KMH, currentSpeedKmh);
        i.putExtra(EXTRA_ACCURACY_M, currentAccuracyM);
        i.putExtra(EXTRA_GPS_LOCKED, gpsLocked);
        sendBroadcast(i);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Offline GPS Tracker",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return builder
                .setContentTitle("DriveLite · Background GPS")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(TripStore.Snapshot s, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (now - lastNotifUpdateMs) < NOTIF_MIN_INTERVAL_MS) {
            return;
        }
        lastNotifUpdateMs = now;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        boolean mph = TripStore.get(this).isUseMph();
        String u = mph ? "mi" : "km";
        String su = mph ? "mph" : "km/h";
        float avgKmh = TripStore.computeAvgKmh(s.tripMeters, s.tripStartMs, now);
        String msg = TripStore.formatSpeed(currentSpeedKmh, mph) + " " + su
                + " · Today " + TripStore.formatDistance(s.todayMeters, mph) + " " + u
                + " · T" + s.tripNumber + " " + TripStore.formatDistance(s.tripMeters, mph) + " " + u
                + " (Avg " + TripStore.formatSpeed(avgKmh, mph) + ")";
        nm.notify(NOTIF_ID, buildNotification(msg));
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        watchdogHandler.removeCallbacks(watchdogRunnable);
        watchdogHandler.removeCallbacks(showTapWakeRunnable);
        TapWakeOverlay.hideSilently(this);
        unregisterScreenReceiver();
        unregisterWifiSyncCallback();
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) {
            }
        }
        releaseWakeLock();
        trackingActive = false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
