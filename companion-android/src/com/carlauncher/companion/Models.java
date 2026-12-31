package com.carlauncher.companion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Models {
    public static final class Trip {
        public String tripId;
        public String title;
        public String date;
        public int tripNumber;
        public double meters;
        public long startMs;
        public long endMs;
        public double avgKmh;
        public double maxKmh;
        public double startLat;
        public double startLon;
        public double endLat;
        public double endLon;
        public String startName;
        public String endName;
        public String routeJson;
        public String deviceName;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("tripId", tripId);
                o.put("title", title);
                o.put("date", date);
                o.put("tripNumber", tripNumber);
                o.put("meters", meters);
                o.put("startMs", startMs);
                o.put("endMs", endMs);
                o.put("avgKmh", avgKmh);
                o.put("maxKmh", maxKmh);
                o.put("startLat", startLat);
                o.put("startLon", startLon);
                o.put("endLat", endLat);
                o.put("endLon", endLon);
                o.put("startName", startName);
                o.put("endName", endName);
                o.put("routeJson", routeJson);
                o.put("deviceName", deviceName);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static Trip fromJson(JSONObject o) {
            Trip t = new Trip();
            t.tripId = o.optString("tripId", "");
            t.title = o.optString("title", "Drive");
            t.date = o.optString("date", "");
            t.tripNumber = o.optInt("tripNumber", 1);
            t.meters = o.optDouble("meters", 0.0);
            t.startMs = o.optLong("startMs", 0L);
            t.endMs = o.optLong("endMs", t.startMs);
            t.avgKmh = o.optDouble("avgKmh", 0.0);
            t.maxKmh = o.optDouble("maxKmh", 0.0);
            t.startLat = o.optDouble("startLat", 0.0);
            t.startLon = o.optDouble("startLon", 0.0);
            t.endLat = o.optDouble("endLat", 0.0);
            t.endLon = o.optDouble("endLon", 0.0);
            t.startName = o.optString("startName", "");
            t.endName = o.optString("endName", "");
            t.routeJson = o.optString("routeJson", "[]");
            t.deviceName = o.optString("deviceName", "Car Stereo");
            return t;
        }

        public String formattedKm() {
            return String.format(Locale.US, "%.1f", meters / 1000.0);
        }

        public String displayStart() {
            if (startName != null && !startName.isEmpty()) return startName;
            if (Math.abs(startLat) > 0.0001 || Math.abs(startLon) > 0.0001) {
                return String.format(Locale.US, "%.4f, %.4f", startLat, startLon);
            }
            return "Unknown start";
        }

        public String displayEnd() {
            if (endName != null && !endName.isEmpty()) return endName;
            if (Math.abs(endLat) > 0.0001 || Math.abs(endLon) > 0.0001) {
                return String.format(Locale.US, "%.4f, %.4f", endLat, endLon);
            }
            return "Unknown destination";
        }

        public String formattedDuration() {
            long mins = Math.max(0L, (endMs - startMs) / 60_000L);
            if (mins < 60) return mins + " min";
            long h = mins / 60;
            long m = mins % 60;
            return m > 0 ? h + "h " + m + "m" : h + "h";
        }
    }

    public static final class StereoDevice {
        public String deviceId;
        public String deviceName;
        public long lastSyncMs;

        public static StereoDevice fromJson(JSONObject o) {
            StereoDevice d = new StereoDevice();
            d.deviceId = o.optString("deviceId", "");
            d.deviceName = o.optString("deviceName", "Car Stereo");
            d.lastSyncMs = o.optLong("lastSyncMs", 0L);
            return d;
        }
    }

    public static final class SavedPlace {
        public String placeId;
        public String label;
        public String address;
        public double lat;
        public double lon;

        public static SavedPlace fromJson(JSONObject o) {
            SavedPlace p = new SavedPlace();
            p.placeId = o.optString("placeId", "");
            p.label = o.optString("label", "");
            p.address = o.optString("address", "");
            p.lat = o.optDouble("lat", 0.0);
            p.lon = o.optDouble("lon", 0.0);
            return p;
        }
    }

    public static final class Dashboard {
        public String displayName = "DriveLite Driver";
        public String email = "";
        public List<Trip> trips = new ArrayList<>();
        public List<StereoDevice> devices = new ArrayList<>();
        public List<SavedPlace> places = new ArrayList<>();
        public long serverTimeMs = 0L;

        public static Dashboard fromJson(JSONObject o) {
            Dashboard d = new Dashboard();
            JSONObject prof = o.optJSONObject("profile");
            if (prof != null) {
                d.displayName = prof.optString("displayName", "DriveLite Driver");
                d.email = prof.optString("email", "");
            }
            JSONArray tripsArr = o.optJSONArray("trips");
            if (tripsArr != null) {
                for (int i = 0; i < tripsArr.length(); i++) {
                    JSONObject item = tripsArr.optJSONObject(i);
                    if (item != null) d.trips.add(Trip.fromJson(item));
                }
            }
            JSONArray devArr = o.optJSONArray("devices");
            if (devArr != null) {
                for (int i = 0; i < devArr.length(); i++) {
                    JSONObject item = devArr.optJSONObject(i);
                    if (item != null) d.devices.add(StereoDevice.fromJson(item));
                }
            }
            JSONArray plArr = o.optJSONArray("places");
            if (plArr != null) {
                for (int i = 0; i < plArr.length(); i++) {
                    JSONObject item = plArr.optJSONObject(i);
                    if (item != null) d.places.add(SavedPlace.fromJson(item));
                }
            }
            d.serverTimeMs = o.optLong("serverTimeMs", System.currentTimeMillis());
            return d;
        }
    }
}
