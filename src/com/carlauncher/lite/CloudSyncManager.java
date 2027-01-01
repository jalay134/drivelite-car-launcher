package com.carlauncher.lite;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight zero-dependency HTTPS client for pairing the car stereo with the
 * DriveLite Mobile companion app (6-digit one-time code) and syncing completed
 * trips one-by-one over Wi-Fi with live per-trip progress (0%..100%).
 *
 * All driving features stay 100% offline; this runs ONLY when Wi-Fi is connected
 * or when the user taps "Sync Trips Now" / "Pair Stereo".
 */
public final class CloudSyncManager {
    public static final String DEFAULT_SERVER_URL = "https://drivelite-hub-811671792267.asia-southeast1.run.app";
    public static final String ACTION_SYNC_PROGRESS = "com.carlauncher.lite.SYNC_PROGRESS";

    private static final long AUTO_SYNC_THROTTLE_MS = 3 * 60 * 1000L;
    private static final long PROBE_RETRY_BACKOFF_MS = 20 * 1000L;
    private static final int PROBE_TIMEOUT_MS = 3_500;
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean syncInFlight = new AtomicBoolean(false);
    private static volatile long lastProbeAttemptMs = 0L;

    // Live in-process sync status read by MainActivity status bar and Trip Log rows
    public static volatile boolean isSyncing = false;
    public static volatile String currentTripId = "";
    public static volatile String currentTripTitle = "";
    public static volatile int syncedInRun = 0;
    public static volatile int totalInRun = 0;
    public static volatile int progressPercent = 0;
    public static volatile String statusText = "";
    public static volatile long lastCompletedBannerMs = 0L;

    public interface PairCallback {
        void onSuccess(String accountLabel);
        void onError(String message);
    }

    public interface SyncCallback {
        void onResult(int syncedCount, String message);
    }

    public static final class SyncAck {
        public final String tripId;
        public final String startName;
        public final String endName;
        public final String title;

        public SyncAck(String tripId, String startName, String endName, String title) {
            this.tripId = tripId;
            this.startName = startName;
            this.endName = endName;
            this.title = title;
        }
    }

    private CloudSyncManager() {}

    public static boolean isWifiConnected(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                Network net = cm.getActiveNetwork();
                if (net == null) return false;
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            } else {
                @SuppressWarnings("deprecation")
                NetworkInfo info = cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
                return info != null && info.isConnected();
            }
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Returns true ONLY when connected to a Wi-Fi network that Android has
     * confirmed carries real internet (rejects dashcam/local Wi-Fi hotspots).
     */
    public static boolean hasValidatedWifiInternet(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                Network net = cm.getActiveNetwork();
                if (net == null) return false;
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                return caps != null
                        && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            } else {
                return isWifiConnected(context);
            }
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Called automatically when a Wi-Fi network (e.g. phone hotspot / home Wi-Fi)
     * connects or validates internet. Silently skips dashcam Wi-Fi without internet.
     */
    public static void syncOnInternetWifi(final Context context) {
        final Context app = context.getApplicationContext();
        final TripStore store = TripStore.get(app);
        if (!store.isCloudPaired()) return;
        if (!isWifiConnected(app)) return;
        if (syncInFlight.get()) return;

        long now = System.currentTimeMillis();
        boolean hasPending = store.countUnsyncedTrips() > 0 || store.isOdometerDirty();
        if (!hasPending && (now - store.getLastSyncMs()) < AUTO_SYNC_THROTTLE_MS) {
            return;
        }
        // Avoid hammering offline/dashcam Wi-Fi with repeated probes
        if ((now - lastProbeAttemptMs) < PROBE_RETRY_BACKOFF_MS) {
            return;
        }
        // If Android explicitly knows it is unvalidated (e.g. dashcam Wi-Fi), skip silently
        // unless we haven't probed recently (helps old Android 6-8 head units that lag validation).
        if (!hasValidatedWifiInternet(app) && Build.VERSION.SDK_INT >= 29) {
            return;
        }
        syncTripsInternal(app, false, hasPending, null);
    }

    private static boolean probeInternetReachable(String baseUrl) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(baseUrl + "/api/health");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(PROBE_TIMEOUT_MS);
            conn.setReadTimeout(PROBE_TIMEOUT_MS);
            conn.setUseCaches(false);
            int code = conn.getResponseCode();
            if (code != 200) return false;
            String body = readStream(conn.getInputStream());
            return body != null && body.contains("\"ok\":true");
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) {}
            }
        }
    }

    private static void emitProgress(Context app) {
        Intent i = new Intent(ACTION_SYNC_PROGRESS);
        i.setPackage(app.getPackageName());
        app.sendBroadcast(i);
    }

    public static void pairWithCode(final Context context, final String rawCode, final PairCallback cb) {
        final Context app = context.getApplicationContext();
        final String code = rawCode == null ? "" : rawCode.replaceAll("\\D+", "");
        if (code.length() != 6) {
            if (cb != null) cb.onError("Please enter the 6-digit code shown in the phone app.");
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    TripStore store = TripStore.get(app);
                    String baseUrl = store.getSyncServerUrl();
                    JSONObject req = new JSONObject();
                    req.put("code", code);
                    req.put("deviceName", buildDeviceName());

                    HttpResponse resp = postJson(baseUrl + "/api/pair/exchange", req.toString(), null);
                    JSONObject body = safeJson(resp.body);
                    if (resp.code != 200) {
                        final String err = body != null ? body.optString("error", "Pairing failed (" + resp.code + ")")
                                : "Pairing failed (" + resp.code + ")";
                        postError(cb, err);
                        return;
                    }
                    String deviceId = body.optString("deviceId", "");
                    String deviceToken = body.optString("deviceToken", "");
                    final String accountLabel = body.optString("accountLabel", "Google Account");
                    if (deviceId.isEmpty() || deviceToken.isEmpty()) {
                        postError(cb, "Invalid response from DriveLite Cloud Hub.");
                        return;
                    }
                    store.setCloudPairing(deviceId, deviceToken, accountLabel);
                    emitProgress(app);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onSuccess(accountLabel);
                        }
                    });
                    // Immediately kick off first sync if there are waiting trips
                    syncTrips(app, true, null);
                } catch (Exception e) {
                    postError(cb, "Could not reach DriveLite Cloud Hub. Check Wi-Fi and try again.");
                }
            }
        }).start();
    }

    public static void syncTrips(final Context context, final boolean manual, final SyncCallback cb) {
        syncTripsInternal(context.getApplicationContext(), manual, manual, cb);
    }

    private static void syncTripsInternal(final Context app, final boolean manual, final boolean bypassThrottle, final SyncCallback cb) {
        final TripStore store = TripStore.get(app);

        if (!store.isCloudPaired()) {
            if (manual && cb != null) {
                cb.onResult(0, "Stereo not paired yet. Enter a 6-digit code from DriveLite Mobile.");
            }
            return;
        }
        if (!manual && !isWifiConnected(app)) {
            return;
        }
        if (!manual && !hasValidatedWifiInternet(app) && Build.VERSION.SDK_INT >= 29) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!manual && !bypassThrottle && (now - store.getLastSyncMs()) < AUTO_SYNC_THROTTLE_MS) {
            return;
        }
        if (!syncInFlight.compareAndSet(false, true)) {
            if (manual && cb != null) {
                cb.onResult(0, "Sync already in progress (" + progressPercent + "%)...");
            }
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                int successCount = 0;
                try {
                    if (!manual) {
                        lastProbeAttemptMs = System.currentTimeMillis();
                        // Verify real internet reachability BEFORE starting sync — silently skip dashcam Wi-Fi
                        if (!probeInternetReachable(store.getSyncServerUrl())) {
                            return;
                        }
                    }

                    List<TripStore.TripRecord> unsynced = store.getUnsyncedTrips(30);
                    if (unsynced.isEmpty()) {
                        // Still sync odometer reading / pull updates from phone app
                        JSONObject odoReq = new JSONObject();
                        odoReq.put("trips", new JSONArray());
                        JSONObject odoObj = buildOdometerPayload(store);
                        if (odoObj != null) {
                            odoReq.put("odometer", odoObj);
                        }
                        HttpResponse odoResp = postJson(
                                store.getSyncServerUrl() + "/api/trips/sync",
                                odoReq.toString(),
                                store.getSyncDeviceToken()
                        );
                        JSONObject odoBody = safeJson(odoResp.body);
                        if (odoResp.code == 401) {
                            store.clearCloudPairing();
                            isSyncing = false;
                            statusText = "Stereo unlinked from phone app";
                            emitProgress(app);
                            postSyncResult(cb, 0, "Stereo was unlinked from your phone app.");
                            return;
                        }
                        if (odoResp.code == 200 && odoBody != null) {
                            applyReturnedOdometer(store, odoBody);
                        }
                        store.setLastSyncMs(System.currentTimeMillis());
                        isSyncing = false;
                        currentTripId = "";
                        currentTripTitle = "";
                        syncedInRun = 0;
                        totalInRun = 0;
                        progressPercent = 100;
                        if (manual) {
                            statusText = "All trips & odometer synced · 100%";
                            lastCompletedBannerMs = System.currentTimeMillis();
                            emitProgress(app);
                        }
                        postSyncResult(cb, 0, "All trips & odometer are up to date!");
                        return;
                    }

                    int total = unsynced.size();
                    isSyncing = true;
                    totalInRun = total;
                    syncedInRun = 0;
                    progressPercent = 0;

                    for (int idx = 0; idx < total; idx++) {
                        TripStore.TripRecord r = unsynced.get(idx);
                        String tripLabel = r.title + " (" + TripStore.formatDistance(r.meters, store.isUseMph())
                                + (store.isUseMph() ? " mi" : " km") + ")";
                        currentTripId = r.tripId;
                        currentTripTitle = tripLabel;
                        progressPercent = Math.round((idx * 100f) / total);
                        statusText = "Syncing " + tripLabel + " · " + (idx + 1) + "/" + total + " · " + progressPercent + "%";
                        emitProgress(app);

                        JSONArray arr = new JSONArray();
                        JSONObject o = new JSONObject();
                        o.put("tripId", r.tripId);
                        o.put("tripNumber", r.number);
                        o.put("date", r.date);
                        o.put("title", r.title);
                        o.put("meters", r.meters);
                        o.put("startMs", r.startMs);
                        o.put("endMs", r.endMs);
                        o.put("avgKmh", TripStore.computeAvgKmh(r.meters, r.startMs, r.endMs));
                        o.put("maxKmh", r.maxKmh);
                        o.put("startLat", r.startLat);
                        o.put("startLon", r.startLon);
                        o.put("endLat", r.endLat);
                        o.put("endLon", r.endLon);
                        o.put("startName", r.startName != null ? r.startName : "");
                        o.put("endName", r.endName != null ? r.endName : "");
                        o.put("routeJson", r.routeJson != null ? r.routeJson : "[]");
                        arr.put(o);

                        JSONObject req = new JSONObject();
                        req.put("trips", arr);
                        if (idx == total - 1) {
                            JSONObject odoObj = buildOdometerPayload(store);
                            if (odoObj != null) {
                                req.put("odometer", odoObj);
                            }
                        }

                        HttpResponse resp = postJson(
                                store.getSyncServerUrl() + "/api/trips/sync",
                                req.toString(),
                                store.getSyncDeviceToken()
                        );
                        JSONObject body = safeJson(resp.body);

                        if (resp.code == 401) {
                            store.clearCloudPairing();
                            isSyncing = false;
                            currentTripId = "";
                            currentTripTitle = "";
                            statusText = "Stereo unlinked from phone app";
                            emitProgress(app);
                            postSyncResult(cb, successCount, "Stereo was unlinked from your phone app.");
                            return;
                        }
                        if (resp.code != 200 || body == null) {
                            String err = body != null ? body.optString("error", "Sync error " + resp.code)
                                    : "Sync error " + resp.code;
                            isSyncing = false;
                            currentTripId = "";
                            currentTripTitle = "";
                            statusText = "Paused · " + progressPercent + "% done";
                            emitProgress(app);
                            postSyncResult(cb, successCount, err);
                            return;
                        }

                        JSONArray acksJson = body.optJSONArray("synced");
                        List<SyncAck> acks = new ArrayList<>();
                        if (acksJson != null) {
                            for (int i = 0; i < acksJson.length(); i++) {
                                JSONObject a = acksJson.optJSONObject(i);
                                if (a != null && !a.optString("tripId", "").isEmpty()) {
                                    acks.add(new SyncAck(
                                            a.optString("tripId"),
                                            a.optString("startName", ""),
                                            a.optString("endName", ""),
                                            a.optString("title", "")
                                    ));
                                }
                            }
                        }

                        if (!acks.isEmpty()) {
                            store.markTripsSynced(acks);
                            successCount += acks.size();
                        }
                        applyReturnedOdometer(store, body);
                        syncedInRun = idx + 1;
                        progressPercent = Math.round((syncedInRun * 100f) / total);
                        statusText = (syncedInRun < total)
                                ? "Synced " + tripLabel + " · " + progressPercent + "%"
                                : "Synced " + successCount + "/" + total + " trip(s) · 100%";
                        emitProgress(app);
                    }

                    store.setLastSyncMs(System.currentTimeMillis());
                    isSyncing = false;
                    currentTripId = "";
                    currentTripTitle = "";
                    progressPercent = 100;
                    statusText = "All " + successCount + " trip(s) synced · 100%";
                    lastCompletedBannerMs = System.currentTimeMillis();
                    emitProgress(app);
                    postSyncResult(cb, successCount, "Synced " + successCount + " trip(s) to DriveLite Mobile!");
                } catch (Exception e) {
                    isSyncing = false;
                    currentTripId = "";
                    currentTripTitle = "";
                    statusText = "Offline · trips saved locally";
                    emitProgress(app);
                    if (manual) {
                        postSyncResult(cb, successCount, "No internet connection. Trips stay saved locally.");
                    }
                } finally {
                    syncInFlight.set(false);
                }
            }
        }).start();
    }

    public static void pushOdometerNow(final Context context, final SyncCallback cb) {
        final Context app = context.getApplicationContext();
        final TripStore store = TripStore.get(app);
        if (!store.isCloudPaired()) {
            if (cb != null) cb.onResult(0, "Saved locally. Syncs when paired & on Wi-Fi.");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject req = new JSONObject();
                    req.put("baseKm", store.getOdometerBaseKm());
                    req.put("setAtMs", store.getOdometerSetAtMs());
                    HttpResponse resp = postJson(
                            store.getSyncServerUrl() + "/api/odometer/set",
                            req.toString(),
                            store.getSyncDeviceToken()
                    );
                    JSONObject body = safeJson(resp.body);
                    if (resp.code == 200 && body != null) {
                        applyReturnedOdometer(store, body);
                        emitProgress(app);
                        postSyncResult(cb, 1, "Odometer synced to DriveLite Mobile!");
                    } else {
                        postSyncResult(cb, 0, "Saved locally — will sync on Wi-Fi.");
                    }
                } catch (Exception e) {
                    postSyncResult(cb, 0, "Saved locally — will sync on Wi-Fi.");
                }
            }
        }).start();
    }

    private static JSONObject buildOdometerPayload(TripStore store) {
        if (!store.hasOdometerBase()) return null;
        try {
            JSONObject o = new JSONObject();
            o.put("baseKm", store.getOdometerBaseKm());
            o.put("setAtMs", store.getOdometerSetAtMs());
            o.put("currentKm", store.getCurrentOdometerKm());
            o.put("updatedAtMs", System.currentTimeMillis());
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    private static void applyReturnedOdometer(TripStore store, JSONObject body) {
        if (body == null) return;
        JSONObject odo = body.optJSONObject("odometer");
        if (odo == null) return;
        double baseKm = odo.optDouble("baseKm", -1.0);
        long setAtMs = odo.optLong("setAtMs", 0L);
        double currentKm = odo.optDouble("currentKm", baseKm);
        if (baseKm >= 0.0 && setAtMs > 0L) {
            store.applyServerOdometer(baseKm, setAtMs, currentKm);
        }
        store.clearOdometerDirty();
    }

    private static String buildDeviceName() {
        String brand = Build.BRAND != null ? Build.BRAND.trim() : "";
        String model = Build.MODEL != null ? Build.MODEL.trim() : "Car Stereo";
        if (brand.isEmpty() || model.toLowerCase().startsWith(brand.toLowerCase())) {
            return model;
        }
        return Character.toUpperCase(brand.charAt(0)) + brand.substring(1) + " " + model;
    }

    private static void postError(final PairCallback cb, final String msg) {
        if (cb == null) return;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(msg);
            }
        });
    }

    private static void postSyncResult(final SyncCallback cb, final int count, final String msg) {
        if (cb == null) return;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(count, msg);
            }
        });
    }

    private static JSONObject safeJson(String s) {
        try {
            return s != null && !s.isEmpty() ? new JSONObject(s) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static final class HttpResponse {
        final int code;
        final String body;
        HttpResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private static HttpResponse postJson(String urlStr, String jsonBody, String bearerToken) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            if (bearerToken != null && !bearerToken.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
            }
            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(is);
            return new HttpResponse(code, body);
        } finally {
            conn.disconnect();
        }
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[2048];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { is.close(); } catch (Exception ignored) {}
        }
    }
}
