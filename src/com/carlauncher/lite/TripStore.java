package com.carlauncher.lite;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight offline storage for daily and per-trip GPS odometers,
 * tile app bindings, and steering wheel control (SWC) key mappings.
 */
public final class TripStore {
    private static final String PREF_NAME = "drivelite_store";

    private static final String KEY_DATE = "date";
    private static final String KEY_TODAY_METERS = "today_meters";
    private static final String KEY_TRIP_METERS = "trip_meters";
    private static final String KEY_TRIP_NUMBER = "trip_number";
    private static final String KEY_TRIP_START_MS = "trip_start_ms";
    private static final String KEY_TRIP_MAX_KMH = "trip_max_kmh";
    private static final String KEY_TODAY_MAX_KMH = "today_max_kmh";
    private static final String KEY_LAST_MOVE_MS = "last_move_ms";
    private static final String KEY_COMPLETED_TRIPS = "completed_trips";

    private static final String KEY_USE_MPH = "use_mph";
    private static final String KEY_AUTO_TRIP_MIN = "auto_trip_min";
    private static final String KEY_TILE_PREFIX = "tile_pkg_";
    private static final String KEY_SWC_KEY_PREFIX = "swc_key_";
    private static final String KEY_SWC_SCAN_PREFIX = "swc_scan_";

    private static final String KEY_BIXY_ENABLED = "bixy_enabled";
    private static final String KEY_BIXY_GREETING_ENABLED = "bixy_greeting_enabled";
    private static final String KEY_BIXY_VOICE_REPLIES = "bixy_voice_replies";
    private static final String KEY_BIXY_LAST_GREETING_MS = "bixy_last_greeting_ms";
    private static final String KEY_BIXY_MIC_ASKED = "bixy_mic_asked";
    private static final String KEY_HIDE_STATUS_BAR = "hide_status_bar";
    private static final String KEY_TAP_TO_WAKE = "tap_to_wake_enabled";
    private static final String KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms";
    private static final String KEY_SKIPPED_UPDATE_VER = "skipped_update_version";

    public static final double KM_TO_MILES = 0.621371;
    public static final double METERS_PER_KM = 1000.0;

    public static final class TripRecord {
        public final int number;
        public final double meters;
        public final long startMs;
        public final long endMs;
        public final float maxKmh;

        public TripRecord(int number, double meters, long startMs, long endMs, float maxKmh) {
            this.number = number;
            this.meters = meters;
            this.startMs = startMs;
            this.endMs = endMs;
            this.maxKmh = maxKmh;
        }
    }

    public static final class Snapshot {
        public String date;
        public double todayMeters;
        public double tripMeters;
        public int tripNumber;
        public long tripStartMs;
        public float tripMaxKmh;
        public float todayMaxKmh;
        public long lastMoveMs;
        public List<TripRecord> completedTrips;
    }

    private final SharedPreferences prefs;
    private static TripStore instance;

    public static synchronized TripStore get(Context context) {
        if (instance == null) {
            instance = new TripStore(context.getApplicationContext());
        }
        return instance;
    }

    private TripStore(Context context) {
        this.prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static String todayDateString() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public synchronized Snapshot getSnapshot() {
        ensureCurrentDate();
        Snapshot s = new Snapshot();
        s.date = prefs.getString(KEY_DATE, todayDateString());
        s.todayMeters = Double.longBitsToDouble(prefs.getLong(KEY_TODAY_METERS, 0L));
        s.tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
        s.tripNumber = prefs.getInt(KEY_TRIP_NUMBER, 1);
        s.tripStartMs = prefs.getLong(KEY_TRIP_START_MS, System.currentTimeMillis());
        s.tripMaxKmh = prefs.getFloat(KEY_TRIP_MAX_KMH, 0f);
        s.todayMaxKmh = prefs.getFloat(KEY_TODAY_MAX_KMH, 0f);
        s.lastMoveMs = prefs.getLong(KEY_LAST_MOVE_MS, 0L);
        s.completedTrips = parseTrips(prefs.getString(KEY_COMPLETED_TRIPS, "[]"));
        return s;
    }

    /**
     * Automatically rolls over daily counters at local midnight.
     * Also checks auto-new-trip idle timeout if configured.
     */
    public synchronized boolean ensureCurrentDate() {
        String today = todayDateString();
        String savedDate = prefs.getString(KEY_DATE, null);
        if (savedDate == null) {
            long now = System.currentTimeMillis();
            prefs.edit()
                    .putString(KEY_DATE, today)
                    .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(0.0))
                    .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                    .putInt(KEY_TRIP_NUMBER, 1)
                    .putLong(KEY_TRIP_START_MS, now)
                    .putFloat(KEY_TRIP_MAX_KMH, 0f)
                    .putFloat(KEY_TODAY_MAX_KMH, 0f)
                    .putLong(KEY_LAST_MOVE_MS, 0L)
                    .putString(KEY_COMPLETED_TRIPS, "[]")
                    .apply();
            return true;
        }
        if (!today.equals(savedDate)) {
            long now = System.currentTimeMillis();
            prefs.edit()
                    .putString(KEY_DATE, today)
                    .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(0.0))
                    .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                    .putInt(KEY_TRIP_NUMBER, 1)
                    .putLong(KEY_TRIP_START_MS, now)
                    .putFloat(KEY_TRIP_MAX_KMH, 0f)
                    .putFloat(KEY_TODAY_MAX_KMH, 0f)
                    .putLong(KEY_LAST_MOVE_MS, 0L)
                    .putString(KEY_COMPLETED_TRIPS, "[]")
                    .apply();
            return true;
        }
        return false;
    }

    /**
     * If the car has been stationary/off longer than the configured auto-trip idle timeout,
     * archives the previous trip and starts a fresh trip while keeping Today's total intact.
     */
    public synchronized boolean checkAutoNewTrip(long nowMs) {
        ensureCurrentDate();
        int timeoutMin = getAutoTripMinutes();
        if (timeoutMin <= 0) {
            return false;
        }
        long lastMove = prefs.getLong(KEY_LAST_MOVE_MS, 0L);
        double tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
        if (lastMove > 0L && tripMeters >= 50.0) {
            long idleMs = nowMs - lastMove;
            if (idleMs >= timeoutMin * 60_000L) {
                startNewTrip(nowMs, lastMove);
                return true;
            }
        }
        return false;
    }

    public synchronized void addDistance(double deltaMeters, float speedKmh, long timestampMs) {
        ensureCurrentDate();
        double todayMeters = Double.longBitsToDouble(prefs.getLong(KEY_TODAY_METERS, 0L));
        double tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
        float tripMax = prefs.getFloat(KEY_TRIP_MAX_KMH, 0f);
        float todayMax = prefs.getFloat(KEY_TODAY_MAX_KMH, 0f);
        long tripStart = prefs.getLong(KEY_TRIP_START_MS, 0L);

        if (tripMeters == 0.0 && tripStart == 0L) {
            tripStart = timestampMs;
        }
        // Reset start time when the first real movement happens on an empty trip
        if (tripMeters < 5.0 && deltaMeters > 0.0) {
            tripStart = timestampMs;
        }

        todayMeters += deltaMeters;
        tripMeters += deltaMeters;
        if (speedKmh > tripMax) tripMax = speedKmh;
        if (speedKmh > todayMax) todayMax = speedKmh;

        prefs.edit()
                .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(todayMeters))
                .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(tripMeters))
                .putLong(KEY_TRIP_START_MS, tripStart)
                .putFloat(KEY_TRIP_MAX_KMH, tripMax)
                .putFloat(KEY_TODAY_MAX_KMH, todayMax)
                .putLong(KEY_LAST_MOVE_MS, timestampMs)
                .apply();
    }

    public synchronized void startNewTrip() {
        long now = System.currentTimeMillis();
        startNewTrip(now, now);
    }

    private void startNewTrip(long newStartMs, long previousEndMs) {
        ensureCurrentDate();
        double tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
        int tripNumber = prefs.getInt(KEY_TRIP_NUMBER, 1);
        long tripStart = prefs.getLong(KEY_TRIP_START_MS, previousEndMs);
        float tripMax = prefs.getFloat(KEY_TRIP_MAX_KMH, 0f);

        String tripsRaw = prefs.getString(KEY_COMPLETED_TRIPS, "[]");
        if (tripMeters >= 10.0) {
            try {
                JSONArray arr = new JSONArray(tripsRaw);
                JSONObject obj = new JSONObject();
                obj.put("num", tripNumber);
                obj.put("meters", tripMeters);
                obj.put("startMs", tripStart);
                obj.put("endMs", Math.max(tripStart, previousEndMs));
                obj.put("maxKmh", tripMax);
                arr.put(obj);
                tripsRaw = arr.toString();
                tripNumber += 1;
            } catch (JSONException ignored) {
            }
        }

        prefs.edit()
                .putString(KEY_COMPLETED_TRIPS, tripsRaw)
                .putInt(KEY_TRIP_NUMBER, tripNumber)
                .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                .putLong(KEY_TRIP_START_MS, newStartMs)
                .putFloat(KEY_TRIP_MAX_KMH, 0f)
                .putLong(KEY_LAST_MOVE_MS, 0L)
                .apply();
    }

    public synchronized void resetDay() {
        long now = System.currentTimeMillis();
        prefs.edit()
                .putString(KEY_DATE, todayDateString())
                .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(0.0))
                .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                .putInt(KEY_TRIP_NUMBER, 1)
                .putLong(KEY_TRIP_START_MS, now)
                .putFloat(KEY_TRIP_MAX_KMH, 0f)
                .putFloat(KEY_TODAY_MAX_KMH, 0f)
                .putLong(KEY_LAST_MOVE_MS, 0L)
                .putString(KEY_COMPLETED_TRIPS, "[]")
                .apply();
    }

    private List<TripRecord> parseTrips(String json) {
        List<TripRecord> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new TripRecord(
                        o.optInt("num", i + 1),
                        o.optDouble("meters", 0.0),
                        o.optLong("startMs", 0L),
                        o.optLong("endMs", 0L),
                        (float) o.optDouble("maxKmh", 0.0)
                ));
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public boolean isUseMph() {
        return prefs.getBoolean(KEY_USE_MPH, false);
    }

    public void setUseMph(boolean mph) {
        prefs.edit().putBoolean(KEY_USE_MPH, mph).apply();
    }

    public int getAutoTripMinutes() {
        return prefs.getInt(KEY_AUTO_TRIP_MIN, 20);
    }

    public void setAutoTripMinutes(int minutes) {
        prefs.edit().putInt(KEY_AUTO_TRIP_MIN, minutes).apply();
    }

    public String getTilePackage(String tileId) {
        return prefs.getString(KEY_TILE_PREFIX + tileId, null);
    }

    public void setTilePackage(String tileId, String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            prefs.edit().remove(KEY_TILE_PREFIX + tileId).apply();
        } else {
            prefs.edit().putString(KEY_TILE_PREFIX + tileId, packageName).apply();
        }
    }

    public String getSwcActionByKeyCode(int keyCode) {
        if (keyCode <= 0) return null;
        return prefs.getString(KEY_SWC_KEY_PREFIX + keyCode, null);
    }

    public void setSwcActionByKeyCode(int keyCode, String action) {
        if (action == null || action.isEmpty()) {
            prefs.edit().remove(KEY_SWC_KEY_PREFIX + keyCode).apply();
        } else {
            prefs.edit().putString(KEY_SWC_KEY_PREFIX + keyCode, action).apply();
        }
    }

    public String getSwcActionByScanCode(int scanCode) {
        if (scanCode <= 0) return null;
        return prefs.getString(KEY_SWC_SCAN_PREFIX + scanCode, null);
    }

    public void setSwcActionByScanCode(int scanCode, String action) {
        if (action == null || action.isEmpty()) {
            prefs.edit().remove(KEY_SWC_SCAN_PREFIX + scanCode).apply();
        } else {
            prefs.edit().putString(KEY_SWC_SCAN_PREFIX + scanCode, action).apply();
        }
    }

    public void clearAllSwcMappings() {
        SharedPreferences.Editor ed = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(KEY_SWC_KEY_PREFIX) || key.startsWith(KEY_SWC_SCAN_PREFIX)) {
                ed.remove(key);
            }
        }
        ed.apply();
    }

    public int countSwcMappings() {
        int count = 0;
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(KEY_SWC_KEY_PREFIX) || key.startsWith(KEY_SWC_SCAN_PREFIX)) {
                count++;
            }
        }
        return count;
    }

    public boolean isBixyEnabled() {
        return prefs.getBoolean(KEY_BIXY_ENABLED, true);
    }

    public void setBixyEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_BIXY_ENABLED, enabled).apply();
    }

    public boolean isBixyGreetingEnabled() {
        return prefs.getBoolean(KEY_BIXY_GREETING_ENABLED, true);
    }

    public void setBixyGreetingEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_BIXY_GREETING_ENABLED, enabled).apply();
    }

    public boolean isBixyVoiceRepliesEnabled() {
        return prefs.getBoolean(KEY_BIXY_VOICE_REPLIES, true);
    }

    public void setBixyVoiceRepliesEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_BIXY_VOICE_REPLIES, enabled).apply();
    }

    public long getBixyLastGreetingMs() {
        return prefs.getLong(KEY_BIXY_LAST_GREETING_MS, 0L);
    }

    public void setBixyLastGreetingMs(long ms) {
        prefs.edit().putLong(KEY_BIXY_LAST_GREETING_MS, ms).apply();
    }

    public boolean wasBixyMicAsked() {
        return prefs.getBoolean(KEY_BIXY_MIC_ASKED, false);
    }

    public void setBixyMicAsked(boolean asked) {
        prefs.edit().putBoolean(KEY_BIXY_MIC_ASKED, asked).apply();
    }

    public boolean isHideStatusBar() {
        return prefs.getBoolean(KEY_HIDE_STATUS_BAR, false);
    }

    public void setHideStatusBar(boolean hide) {
        prefs.edit().putBoolean(KEY_HIDE_STATUS_BAR, hide).apply();
    }

    public boolean isTapToWakeEnabled() {
        return prefs.getBoolean(KEY_TAP_TO_WAKE, true);
    }

    public void setTapToWakeEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_TAP_TO_WAKE, enabled).apply();
    }

    public long getLastUpdateCheckMs() {
        return prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L);
    }

    public void setLastUpdateCheckMs(long ms) {
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, ms).apply();
    }

    public String getSkippedUpdateVersion() {
        return prefs.getString(KEY_SKIPPED_UPDATE_VER, "");
    }

    public void setSkippedUpdateVersion(String ver) {
        prefs.edit().putString(KEY_SKIPPED_UPDATE_VER, ver != null ? ver : "").apply();
    }

    public static String formatDistance(double meters, boolean mph) {
        double km = meters / METERS_PER_KM;
        double val = mph ? (km * KM_TO_MILES) : km;
        return String.format(Locale.US, "%.1f", val);
    }

    public static int formatSpeed(float speedKmh, boolean mph) {
        float val = mph ? (float) (speedKmh * KM_TO_MILES) : speedKmh;
        if (val < 1.5f) return 0;
        return Math.round(val);
    }

    public static float computeAvgKmh(double meters, long startMs, long endMs) {
        if (meters < 20.0 || startMs <= 0L || endMs <= startMs) return 0f;
        long elapsedMs = endMs - startMs;
        if (elapsedMs < 10_000L) return 0f;
        double hours = elapsedMs / 3_600_000.0;
        double avg = (meters / METERS_PER_KM) / hours;
        if (Double.isNaN(avg) || Double.isInfinite(avg) || avg < 0.0 || avg > 260.0) {
            return 0f;
        }
        return (float) avg;
    }
}
