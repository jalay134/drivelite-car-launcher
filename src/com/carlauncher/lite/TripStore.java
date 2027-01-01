package com.carlauncher.lite;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Lightweight offline storage for daily/per-trip GPS odometers, sampled route
 * breadcrumbs, cached start/end street names, tile bindings, SWC mappings,
 * and optional DriveLite Cloud Hub sync pairing.
 */
public final class TripStore {
    private static final String PREF_NAME = "drivelite_store";

    private static final String KEY_DATE = "date";
    private static final String KEY_TODAY_METERS = "today_meters";
    private static final String KEY_TRIP_ID = "trip_id";
    private static final String KEY_TRIP_METERS = "trip_meters";
    private static final String KEY_TRIP_NUMBER = "trip_number";
    private static final String KEY_TRIP_START_MS = "trip_start_ms";
    private static final String KEY_TRIP_MAX_KMH = "trip_max_kmh";
    private static final String KEY_TODAY_MAX_KMH = "today_max_kmh";
    private static final String KEY_LAST_MOVE_MS = "last_move_ms";
    private static final String KEY_TRIP_START_LAT = "trip_start_lat";
    private static final String KEY_TRIP_START_LON = "trip_start_lon";
    private static final String KEY_TRIP_END_LAT = "trip_end_lat";
    private static final String KEY_TRIP_END_LON = "trip_end_lon";
    private static final String KEY_TRIP_ROUTE_JSON = "trip_route_json";
    private static final String KEY_LAST_ROUTE_LAT = "last_route_lat";
    private static final String KEY_LAST_ROUTE_LON = "last_route_lon";
    private static final String KEY_LAST_ROUTE_MS = "last_route_ms";
    private static final String KEY_COMPLETED_TRIPS = "completed_trips";
    private static final String KEY_TRIP_HISTORY = "trip_history";

    private static final String KEY_USE_MPH = "use_mph";
    private static final String KEY_AUTO_TRIP_MIN = "auto_trip_min";
    private static final String KEY_TILE_PREFIX = "tile_pkg_";
    private static final String KEY_SWC_KEY_PREFIX = "swc_key_";
    private static final String KEY_SWC_SCAN_PREFIX = "swc_scan_";

    private static final String KEY_HIDE_STATUS_BAR = "hide_status_bar";
    private static final String KEY_TAP_TO_WAKE = "tap_to_wake_enabled";
    private static final String KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms";
    private static final String KEY_SKIPPED_UPDATE_VER = "skipped_update_version";

    private static final String KEY_SYNC_SERVER_URL = "sync_server_url";
    private static final String KEY_SYNC_DEVICE_ID = "sync_device_id";
    private static final String KEY_SYNC_DEVICE_TOKEN = "sync_device_token";
    private static final String KEY_SYNC_ACCOUNT_LABEL = "sync_account_label";
    private static final String KEY_SYNC_LAST_MS = "sync_last_ms";

    private static final String KEY_ODO_BASE_KM = "odo_base_km";
    private static final String KEY_ODO_SET_AT_MS = "odo_set_at_ms";
    private static final String KEY_ODO_METERS_SINCE_SET = "odo_meters_since_set";
    private static final String KEY_ODO_DIRTY = "odo_dirty";

    public static final double KM_TO_MILES = 0.621371;
    public static final double METERS_PER_KM = 1000.0;
    private static final int MAX_HISTORY_TRIPS = 60;
    private static final int MAX_ROUTE_POINTS = 160;
    private static final float MIN_ROUTE_STEP_METERS = 30f;
    private static final long MIN_ROUTE_STEP_MS = 10_000L;

    public static final class TripRecord {
        public final String tripId;
        public final String date;
        public final String title;
        public final int number;
        public final double meters;
        public final long startMs;
        public final long endMs;
        public final float maxKmh;
        public final double startLat;
        public final double startLon;
        public final double endLat;
        public final double endLon;
        public final String startName;
        public final String endName;
        public final String routeJson;
        public final boolean synced;

        public TripRecord(int number, double meters, long startMs, long endMs, float maxKmh) {
            this(newTripId(startMs, number), todayDateString(), defaultTripTitle(startMs),
                    number, meters, startMs, endMs, maxKmh, 0.0, 0.0, 0.0, 0.0, "", "", "[]", false);
        }

        public TripRecord(String tripId, String date, String title, int number, double meters,
                          long startMs, long endMs, float maxKmh,
                          double startLat, double startLon, double endLat, double endLon,
                          String startName, String endName, String routeJson, boolean synced) {
            this.tripId = tripId;
            this.date = date;
            this.title = title;
            this.number = number;
            this.meters = meters;
            this.startMs = startMs;
            this.endMs = endMs;
            this.maxKmh = maxKmh;
            this.startLat = startLat;
            this.startLon = startLon;
            this.endLat = endLat;
            this.endLon = endLon;
            this.startName = startName != null ? startName : "";
            this.endName = endName != null ? endName : "";
            this.routeJson = routeJson != null ? routeJson : "[]";
            this.synced = synced;
        }
    }

    public static final class Snapshot {
        public String date;
        public String tripId;
        public double todayMeters;
        public double tripMeters;
        public int tripNumber;
        public long tripStartMs;
        public float tripMaxKmh;
        public float todayMaxKmh;
        public long lastMoveMs;
        public double tripStartLat;
        public double tripStartLon;
        public double tripEndLat;
        public double tripEndLon;
        public String tripRouteJson;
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

    public static String defaultTripTitle(long startMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(startMs > 0L ? startMs : System.currentTimeMillis());
        int h = cal.get(Calendar.HOUR_OF_DAY);
        if (h >= 5 && h < 12) return "Morning Drive";
        if (h >= 12 && h < 17) return "Afternoon Drive";
        if (h >= 17 && h < 21) return "Evening Drive";
        return "Night Drive";
    }

    private static String newTripId(long startMs, int num) {
        String shortUuid = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        return "t_" + (startMs / 1000L) + "_" + num + "_" + shortUuid;
    }

    public synchronized Snapshot getSnapshot() {
        ensureCurrentDate();
        Snapshot s = new Snapshot();
        s.date = prefs.getString(KEY_DATE, todayDateString());
        s.tripId = prefs.getString(KEY_TRIP_ID, newTripId(System.currentTimeMillis(), 1));
        s.todayMeters = Double.longBitsToDouble(prefs.getLong(KEY_TODAY_METERS, 0L));
        s.tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
        s.tripNumber = prefs.getInt(KEY_TRIP_NUMBER, 1);
        s.tripStartMs = prefs.getLong(KEY_TRIP_START_MS, System.currentTimeMillis());
        s.tripMaxKmh = prefs.getFloat(KEY_TRIP_MAX_KMH, 0f);
        s.todayMaxKmh = prefs.getFloat(KEY_TODAY_MAX_KMH, 0f);
        s.lastMoveMs = prefs.getLong(KEY_LAST_MOVE_MS, 0L);
        s.tripStartLat = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_START_LAT, 0L));
        s.tripStartLon = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_START_LON, 0L));
        s.tripEndLat = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_END_LAT, 0L));
        s.tripEndLon = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_END_LON, 0L));
        s.tripRouteJson = prefs.getString(KEY_TRIP_ROUTE_JSON, "[]");
        s.completedTrips = parseTrips(prefs.getString(KEY_COMPLETED_TRIPS, "[]"));
        return s;
    }

    public synchronized TripRecord getActiveTripRecord() {
        Snapshot s = getSnapshot();
        long endMs = s.lastMoveMs > 0L ? s.lastMoveMs : System.currentTimeMillis();
        return new TripRecord(
                s.tripId,
                s.date,
                defaultTripTitle(s.tripStartMs),
                s.tripNumber,
                s.tripMeters,
                s.tripStartMs,
                Math.max(s.tripStartMs, endMs),
                s.tripMaxKmh,
                s.tripStartLat,
                s.tripStartLon,
                s.tripEndLat,
                s.tripEndLon,
                "",
                "",
                s.tripRouteJson,
                false
        );
    }

    /**
     * Rolls over daily counters at local midnight while preserving any completed
     * trips inside KEY_TRIP_HISTORY so unsynced trips are never lost overnight!
     */
    public synchronized boolean ensureCurrentDate() {
        String today = todayDateString();
        String savedDate = prefs.getString(KEY_DATE, null);
        if (savedDate == null) {
            long now = System.currentTimeMillis();
            prefs.edit()
                    .putString(KEY_DATE, today)
                    .putString(KEY_TRIP_ID, newTripId(now, 1))
                    .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(0.0))
                    .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                    .putInt(KEY_TRIP_NUMBER, 1)
                    .putLong(KEY_TRIP_START_MS, now)
                    .putFloat(KEY_TRIP_MAX_KMH, 0f)
                    .putFloat(KEY_TODAY_MAX_KMH, 0f)
                    .putLong(KEY_LAST_MOVE_MS, 0L)
                    .putLong(KEY_TRIP_START_LAT, 0L)
                    .putLong(KEY_TRIP_START_LON, 0L)
                    .putLong(KEY_TRIP_END_LAT, 0L)
                    .putLong(KEY_TRIP_END_LON, 0L)
                    .putString(KEY_TRIP_ROUTE_JSON, "[]")
                    .putLong(KEY_LAST_ROUTE_LAT, 0L)
                    .putLong(KEY_LAST_ROUTE_LON, 0L)
                    .putLong(KEY_LAST_ROUTE_MS, 0L)
                    .putString(KEY_COMPLETED_TRIPS, "[]")
                    .apply();
            return true;
        }
        if (!today.equals(savedDate)) {
            // Archive yesterday's active trip into history before rolling over
            double activeMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
            long lastMove = prefs.getLong(KEY_LAST_MOVE_MS, 0L);
            if (activeMeters >= 10.0) {
                archiveActiveTrip(savedDate, lastMove > 0L ? lastMove : System.currentTimeMillis());
            }
            long now = System.currentTimeMillis();
            prefs.edit()
                    .putString(KEY_DATE, today)
                    .putString(KEY_TRIP_ID, newTripId(now, 1))
                    .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(0.0))
                    .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                    .putInt(KEY_TRIP_NUMBER, 1)
                    .putLong(KEY_TRIP_START_MS, now)
                    .putFloat(KEY_TRIP_MAX_KMH, 0f)
                    .putFloat(KEY_TODAY_MAX_KMH, 0f)
                    .putLong(KEY_LAST_MOVE_MS, 0L)
                    .putLong(KEY_TRIP_START_LAT, 0L)
                    .putLong(KEY_TRIP_START_LON, 0L)
                    .putLong(KEY_TRIP_END_LAT, 0L)
                    .putLong(KEY_TRIP_END_LON, 0L)
                    .putString(KEY_TRIP_ROUTE_JSON, "[]")
                    .putLong(KEY_LAST_ROUTE_LAT, 0L)
                    .putLong(KEY_LAST_ROUTE_LON, 0L)
                    .putLong(KEY_LAST_ROUTE_MS, 0L)
                    .putString(KEY_COMPLETED_TRIPS, "[]")
                    .apply();
            return true;
        }
        return false;
    }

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
        addDistance(deltaMeters, speedKmh, timestampMs, 0.0, 0.0);
    }

    public synchronized void addDistance(double deltaMeters, float speedKmh, long timestampMs, double lat, double lon) {
        ensureCurrentDate();
        double todayMeters = Double.longBitsToDouble(prefs.getLong(KEY_TODAY_METERS, 0L));
        double tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
        float tripMax = prefs.getFloat(KEY_TRIP_MAX_KMH, 0f);
        float todayMax = prefs.getFloat(KEY_TODAY_MAX_KMH, 0f);
        long tripStart = prefs.getLong(KEY_TRIP_START_MS, 0L);

        double startLat = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_START_LAT, 0L));
        double startLon = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_START_LON, 0L));
        double endLat = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_END_LAT, 0L));
        double endLon = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_END_LON, 0L));
        String routeJson = prefs.getString(KEY_TRIP_ROUTE_JSON, "[]");
        double lastRLat = Double.longBitsToDouble(prefs.getLong(KEY_LAST_ROUTE_LAT, 0L));
        double lastRLon = Double.longBitsToDouble(prefs.getLong(KEY_LAST_ROUTE_LON, 0L));
        long lastRMs = prefs.getLong(KEY_LAST_ROUTE_MS, 0L);

        if (tripMeters == 0.0 && tripStart == 0L) {
            tripStart = timestampMs;
        }
        if (tripMeters < 5.0 && deltaMeters > 0.0) {
            tripStart = timestampMs;
        }

        boolean validCoord = isValidCoord(lat, lon);
        if (validCoord) {
            if (!isValidCoord(startLat, startLon)) {
                startLat = lat;
                startLon = lon;
            }
            endLat = lat;
            endLon = lon;

            boolean shouldSample = !isValidCoord(lastRLat, lastRLon);
            if (!shouldSample) {
                float[] out = new float[1];
                Location.distanceBetween(lastRLat, lastRLon, lat, lon, out);
                shouldSample = out[0] >= MIN_ROUTE_STEP_METERS || (timestampMs - lastRMs) >= MIN_ROUTE_STEP_MS;
            }
            if (shouldSample) {
                routeJson = appendRoutePoint(routeJson, lat, lon);
                lastRLat = lat;
                lastRLon = lon;
                lastRMs = timestampMs;
            }
        }

        todayMeters += deltaMeters;
        tripMeters += deltaMeters;
        if (speedKmh > tripMax) tripMax = speedKmh;
        if (speedKmh > todayMax) todayMax = speedKmh;

        SharedPreferences.Editor ed = prefs.edit()
                .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(todayMeters))
                .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(tripMeters))
                .putLong(KEY_TRIP_START_MS, tripStart)
                .putFloat(KEY_TRIP_MAX_KMH, tripMax)
                .putFloat(KEY_TODAY_MAX_KMH, todayMax)
                .putLong(KEY_LAST_MOVE_MS, timestampMs)
                .putLong(KEY_TRIP_START_LAT, Double.doubleToRawLongBits(startLat))
                .putLong(KEY_TRIP_START_LON, Double.doubleToRawLongBits(startLon))
                .putLong(KEY_TRIP_END_LAT, Double.doubleToRawLongBits(endLat))
                .putLong(KEY_TRIP_END_LON, Double.doubleToRawLongBits(endLon))
                .putString(KEY_TRIP_ROUTE_JSON, routeJson)
                .putLong(KEY_LAST_ROUTE_LAT, Double.doubleToRawLongBits(lastRLat))
                .putLong(KEY_LAST_ROUTE_LON, Double.doubleToRawLongBits(lastRLon))
                .putLong(KEY_LAST_ROUTE_MS, lastRMs);
        if (deltaMeters > 0.0 && prefs.getLong(KEY_ODO_SET_AT_MS, 0L) > 0L) {
            double odoSince = Double.longBitsToDouble(prefs.getLong(KEY_ODO_METERS_SINCE_SET, 0L));
            ed.putLong(KEY_ODO_METERS_SINCE_SET, Double.doubleToRawLongBits(odoSince + deltaMeters));
            ed.putBoolean(KEY_ODO_DIRTY, true);
        }
        ed.apply();
    }

    private static boolean isValidCoord(double lat, double lon) {
        return Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0
                && (Math.abs(lat) > 0.0001 || Math.abs(lon) > 0.0001);
    }

    private static String appendRoutePoint(String existingJson, double lat, double lon) {
        try {
            JSONArray arr = new JSONArray(existingJson != null ? existingJson : "[]");
            if (arr.length() >= MAX_ROUTE_POINTS) {
                // Downsample every 2nd point to stay compact for long highway trips
                JSONArray compact = new JSONArray();
                for (int i = 0; i < arr.length(); i += 2) {
                    compact.put(arr.get(i));
                }
                arr = compact;
            }
            JSONArray pt = new JSONArray();
            pt.put(Math.round(lat * 100000.0) / 100000.0);
            pt.put(Math.round(lon * 100000.0) / 100000.0);
            arr.put(pt);
            return arr.toString();
        } catch (JSONException e) {
            return "[]";
        }
    }

    public synchronized void startNewTrip() {
        long now = System.currentTimeMillis();
        startNewTrip(now, now);
    }

    private void startNewTrip(long newStartMs, long previousEndMs) {
        ensureCurrentDate();
        String today = prefs.getString(KEY_DATE, todayDateString());
        int tripNumber = prefs.getInt(KEY_TRIP_NUMBER, 1);
        double tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
        if (tripMeters >= 10.0) {
            archiveActiveTrip(today, previousEndMs);
            tripNumber += 1;
        }
        prefs.edit()
                .putString(KEY_TRIP_ID, newTripId(newStartMs, tripNumber))
                .putInt(KEY_TRIP_NUMBER, tripNumber)
                .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                .putLong(KEY_TRIP_START_MS, newStartMs)
                .putFloat(KEY_TRIP_MAX_KMH, 0f)
                .putLong(KEY_LAST_MOVE_MS, 0L)
                .putLong(KEY_TRIP_START_LAT, 0L)
                .putLong(KEY_TRIP_START_LON, 0L)
                .putLong(KEY_TRIP_END_LAT, 0L)
                .putLong(KEY_TRIP_END_LON, 0L)
                .putString(KEY_TRIP_ROUTE_JSON, "[]")
                .putLong(KEY_LAST_ROUTE_LAT, 0L)
                .putLong(KEY_LAST_ROUTE_LON, 0L)
                .putLong(KEY_LAST_ROUTE_MS, 0L)
                .apply();
    }

    private void archiveActiveTrip(String dateStr, long endMsRaw) {
        try {
            int tripNumber = prefs.getInt(KEY_TRIP_NUMBER, 1);
            double tripMeters = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_METERS, 0L));
            long tripStart = prefs.getLong(KEY_TRIP_START_MS, endMsRaw);
            long tripEnd = Math.max(tripStart, endMsRaw);
            float tripMax = prefs.getFloat(KEY_TRIP_MAX_KMH, 0f);
            String tripId = prefs.getString(KEY_TRIP_ID, newTripId(tripStart, tripNumber));
            double sLat = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_START_LAT, 0L));
            double sLon = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_START_LON, 0L));
            double eLat = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_END_LAT, 0L));
            double eLon = Double.longBitsToDouble(prefs.getLong(KEY_TRIP_END_LON, 0L));
            String route = prefs.getString(KEY_TRIP_ROUTE_JSON, "[]");

            JSONObject obj = new JSONObject();
            obj.put("tripId", tripId);
            obj.put("date", dateStr);
            obj.put("title", defaultTripTitle(tripStart));
            obj.put("num", tripNumber);
            obj.put("meters", tripMeters);
            obj.put("startMs", tripStart);
            obj.put("endMs", tripEnd);
            obj.put("maxKmh", tripMax);
            obj.put("startLat", sLat);
            obj.put("startLon", sLon);
            obj.put("endLat", eLat);
            obj.put("endLon", eLon);
            obj.put("startName", "");
            obj.put("endName", "");
            obj.put("routeJson", route);
            obj.put("synced", false);

            JSONArray todayArr = new JSONArray(prefs.getString(KEY_COMPLETED_TRIPS, "[]"));
            todayArr.put(obj);

            JSONArray histArr = new JSONArray(prefs.getString(KEY_TRIP_HISTORY, "[]"));
            histArr.put(obj);
            while (histArr.length() > MAX_HISTORY_TRIPS) {
                JSONArray trimmed = new JSONArray();
                for (int i = 1; i < histArr.length(); i++) {
                    trimmed.put(histArr.get(i));
                }
                histArr = trimmed;
            }

            prefs.edit()
                    .putString(KEY_COMPLETED_TRIPS, todayArr.toString())
                    .putString(KEY_TRIP_HISTORY, histArr.toString())
                    .apply();
        } catch (JSONException ignored) {
        }
    }

    public synchronized void resetDay() {
        long now = System.currentTimeMillis();
        prefs.edit()
                .putString(KEY_DATE, todayDateString())
                .putString(KEY_TRIP_ID, newTripId(now, 1))
                .putLong(KEY_TODAY_METERS, Double.doubleToRawLongBits(0.0))
                .putLong(KEY_TRIP_METERS, Double.doubleToRawLongBits(0.0))
                .putInt(KEY_TRIP_NUMBER, 1)
                .putLong(KEY_TRIP_START_MS, now)
                .putFloat(KEY_TRIP_MAX_KMH, 0f)
                .putFloat(KEY_TODAY_MAX_KMH, 0f)
                .putLong(KEY_LAST_MOVE_MS, 0L)
                .putLong(KEY_TRIP_START_LAT, 0L)
                .putLong(KEY_TRIP_START_LON, 0L)
                .putLong(KEY_TRIP_END_LAT, 0L)
                .putLong(KEY_TRIP_END_LON, 0L)
                .putString(KEY_TRIP_ROUTE_JSON, "[]")
                .putLong(KEY_LAST_ROUTE_LAT, 0L)
                .putLong(KEY_LAST_ROUTE_LON, 0L)
                .putLong(KEY_LAST_ROUTE_MS, 0L)
                .putString(KEY_COMPLETED_TRIPS, "[]")
                .apply();
    }

    public synchronized List<TripRecord> getRecentHistory() {
        return parseTrips(prefs.getString(KEY_TRIP_HISTORY, "[]"));
    }

    public synchronized List<TripRecord> getUnsyncedTrips(int maxCount) {
        List<TripRecord> all = getRecentHistory();
        List<TripRecord> out = new ArrayList<>();
        for (TripRecord r : all) {
            if (!r.synced && r.meters >= 10.0) {
                out.add(r);
                if (out.size() >= maxCount) break;
            }
        }
        return out;
    }

    public synchronized int countUnsyncedTrips() {
        int c = 0;
        for (TripRecord r : getRecentHistory()) {
            if (!r.synced && r.meters >= 10.0) c++;
        }
        return c;
    }

    public synchronized void markTripsSynced(List<CloudSyncManager.SyncAck> acks) {
        if (acks == null || acks.isEmpty()) return;
        updateArrayWithAcks(KEY_TRIP_HISTORY, acks);
        updateArrayWithAcks(KEY_COMPLETED_TRIPS, acks);
    }

    private void updateArrayWithAcks(String key, List<CloudSyncManager.SyncAck> acks) {
        try {
            JSONArray arr = new JSONArray(prefs.getString(key, "[]"));
            boolean changed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String id = o.optString("tripId", "");
                for (CloudSyncManager.SyncAck a : acks) {
                    if (id.equals(a.tripId)) {
                        o.put("synced", true);
                        if (!a.startName.isEmpty()) o.put("startName", a.startName);
                        if (!a.endName.isEmpty()) o.put("endName", a.endName);
                        if (!a.title.isEmpty()) o.put("title", a.title);
                        changed = true;
                        break;
                    }
                }
            }
            if (changed) {
                prefs.edit().putString(key, arr.toString()).apply();
            }
        } catch (JSONException ignored) {
        }
    }

    private List<TripRecord> parseTrips(String json) {
        List<TripRecord> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                long startMs = o.optLong("startMs", 0L);
                int num = o.optInt("num", i + 1);
                String tripId = o.optString("tripId", "");
                if (tripId.isEmpty()) tripId = newTripId(startMs, num);
                list.add(new TripRecord(
                        tripId,
                        o.optString("date", todayDateString()),
                        o.optString("title", defaultTripTitle(startMs)),
                        num,
                        o.optDouble("meters", 0.0),
                        startMs,
                        o.optLong("endMs", startMs),
                        (float) o.optDouble("maxKmh", 0.0),
                        o.optDouble("startLat", 0.0),
                        o.optDouble("startLon", 0.0),
                        o.optDouble("endLat", 0.0),
                        o.optDouble("endLon", 0.0),
                        o.optString("startName", ""),
                        o.optString("endName", ""),
                        o.optString("routeJson", "[]"),
                        o.optBoolean("synced", false)
                ));
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    // --- Cloud Sync Pairing Preferences ---

    public String getSyncServerUrl() {
        return prefs.getString(KEY_SYNC_SERVER_URL, CloudSyncManager.DEFAULT_SERVER_URL);
    }

    public boolean isCloudPaired() {
        String tok = prefs.getString(KEY_SYNC_DEVICE_TOKEN, "");
        return tok != null && !tok.isEmpty();
    }

    public String getSyncDeviceId() {
        return prefs.getString(KEY_SYNC_DEVICE_ID, "");
    }

    public String getSyncDeviceToken() {
        return prefs.getString(KEY_SYNC_DEVICE_TOKEN, "");
    }

    public String getSyncAccountLabel() {
        return prefs.getString(KEY_SYNC_ACCOUNT_LABEL, "");
    }

    public void setCloudPairing(String deviceId, String deviceToken, String accountLabel) {
        prefs.edit()
                .putString(KEY_SYNC_DEVICE_ID, deviceId)
                .putString(KEY_SYNC_DEVICE_TOKEN, deviceToken)
                .putString(KEY_SYNC_ACCOUNT_LABEL, accountLabel)
                .apply();
    }

    public void clearCloudPairing() {
        prefs.edit()
                .remove(KEY_SYNC_DEVICE_ID)
                .remove(KEY_SYNC_DEVICE_TOKEN)
                .remove(KEY_SYNC_ACCOUNT_LABEL)
                .apply();
    }

    public long getLastSyncMs() {
        return prefs.getLong(KEY_SYNC_LAST_MS, 0L);
    }

    public void setLastSyncMs(long ms) {
        prefs.edit().putLong(KEY_SYNC_LAST_MS, ms).apply();
    }

    // --- Car Odometer Reading & Auto-Update ---

    public boolean hasOdometerBase() {
        return prefs.getLong(KEY_ODO_SET_AT_MS, 0L) > 0L;
    }

    public double getOdometerBaseKm() {
        return Double.longBitsToDouble(prefs.getLong(KEY_ODO_BASE_KM, 0L));
    }

    public long getOdometerSetAtMs() {
        return prefs.getLong(KEY_ODO_SET_AT_MS, 0L);
    }

    public double getCurrentOdometerKm() {
        double base = getOdometerBaseKm();
        double extraMeters = Double.longBitsToDouble(prefs.getLong(KEY_ODO_METERS_SINCE_SET, 0L));
        return Math.max(0.0, base + (extraMeters / METERS_PER_KM));
    }

    public void setOdometerReading(double km) {
        double cleanKm = Math.max(0.0, Math.min(9_999_999.0, km));
        long now = System.currentTimeMillis();
        prefs.edit()
                .putLong(KEY_ODO_BASE_KM, Double.doubleToRawLongBits(cleanKm))
                .putLong(KEY_ODO_SET_AT_MS, now)
                .putLong(KEY_ODO_METERS_SINCE_SET, Double.doubleToRawLongBits(0.0))
                .putBoolean(KEY_ODO_DIRTY, true)
                .apply();
    }

    public boolean isOdometerDirty() {
        return prefs.getBoolean(KEY_ODO_DIRTY, false);
    }

    public void clearOdometerDirty() {
        prefs.edit().putBoolean(KEY_ODO_DIRTY, false).apply();
    }

    public synchronized void applyServerOdometer(double baseKm, long setAtMs, double currentKm) {
        if (baseKm < 0.0 || setAtMs <= 0L) return;
        long localSetAt = prefs.getLong(KEY_ODO_SET_AT_MS, 0L);
        if (setAtMs > localSetAt) {
            double extraKm = Math.max(0.0, currentKm - baseKm);
            prefs.edit()
                    .putLong(KEY_ODO_BASE_KM, Double.doubleToRawLongBits(baseKm))
                    .putLong(KEY_ODO_SET_AT_MS, setAtMs)
                    .putLong(KEY_ODO_METERS_SINCE_SET, Double.doubleToRawLongBits(extraKm * METERS_PER_KM))
                    .putBoolean(KEY_ODO_DIRTY, false)
                    .apply();
        } else if (setAtMs == localSetAt) {
            double localCurr = getCurrentOdometerKm();
            if (currentKm > localCurr + 0.05) {
                double extraKm = Math.max(0.0, currentKm - getOdometerBaseKm());
                prefs.edit()
                        .putLong(KEY_ODO_METERS_SINCE_SET, Double.doubleToRawLongBits(extraKm * METERS_PER_KM))
                        .apply();
            }
        }
    }

    public static String formatOdometer6Digits(double km) {
        long whole = Math.max(0L, Math.round(km));
        return String.format(Locale.US, "%06d", whole);
    }

    // SHA-256 hash of user's 6-digit reset/delete PIN
    private static final String ACTION_PIN_SHA256 =
            "f0536fd5fee13cab8a9b06742397d7a11cafcd4a45860ea46bf9a5b7bd2d029e";

    public static boolean verifyActionPin(String input) {
        if (input == null) return false;
        String clean = input.trim();
        if (clean.isEmpty()) return false;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(clean.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return ACTION_PIN_SHA256.equals(hex.toString());
        } catch (Exception e) {
            return false;
        }
    }

    // --- Existing Settings ---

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
