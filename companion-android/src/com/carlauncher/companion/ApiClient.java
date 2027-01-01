package com.carlauncher.companion;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class ApiClient {
    public static final String BASE_URL = "https://drivelite-hub-811671792267.asia-southeast1.run.app";
    public static final String MOBILE_AUTH_URL = BASE_URL + "/mobile-auth";

    private static final Handler main = new Handler(Looper.getMainLooper());

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(int code, String message);
    }

    private ApiClient() {}

    public static void exchangeAuthCode(final Context ctx, final String rawCode, final Callback<JSONObject> cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject body = new JSONObject();
                    body.put("code", rawCode.replaceAll("\\D+", ""));
                    body.put("deviceName", deviceLabel());
                    Resp r = request("POST", BASE_URL + "/api/mobile/exchange", body.toString(), null);
                    JSONObject j = safeJson(r.body);
                    if (r.code == 200 && j != null && !j.optString("token", "").isEmpty()) {
                        MobileStore.get(ctx).saveSession(
                                j.optString("token"),
                                j.optString("displayName", "DriveLite Driver"),
                                j.optString("email", "")
                        );
                        ok(cb, j);
                    } else {
                        err(cb, r.code, j != null ? j.optString("error", "Sign-in failed") : "Sign-in failed");
                    }
                } catch (Exception e) {
                    err(cb, 0, "Could not connect to DriveLite Cloud. Check internet.");
                }
            }
        }).start();
    }

    public static void fetchDashboard(final Context ctx, final Callback<Models.Dashboard> cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String tok = MobileStore.get(ctx).getToken();
                    Resp r = request("GET", BASE_URL + "/api/mobile/dashboard", null, tok);
                    JSONObject j = safeJson(r.body);
                    if (r.code == 200 && j != null) {
                        MobileStore.get(ctx).saveDashboardJson(j.toString());
                        ok(cb, Models.Dashboard.fromJson(j));
                    } else {
                        err(cb, r.code, j != null ? j.optString("error", "Failed to load trips") : "Failed to load trips");
                    }
                } catch (Exception e) {
                    err(cb, 0, "Offline — showing cached trips");
                }
            }
        }).start();
    }

    public static void createPairCode(final Context ctx, final Callback<JSONObject> cb) {
        postAuthed(ctx, "/api/mobile/pair/create", new JSONObject(), cb);
    }

    public static void setOdometer(final Context ctx, final double baseKm, final Callback<JSONObject> cb) {
        JSONObject b = new JSONObject();
        try {
            b.put("baseKm", baseKm);
        } catch (Exception ignored) {}
        postAuthed(ctx, "/api/mobile/odometer", b, cb);
    }

    public static void revokeDevice(final Context ctx, final String deviceId, final Callback<JSONObject> cb) {
        JSONObject b = new JSONObject();
        try { b.put("deviceId", deviceId); } catch (Exception ignored) {}
        postAuthed(ctx, "/api/mobile/devices/revoke", b, cb);
    }

    public static void renameTrip(final Context ctx, final String tripId, final String title, final Callback<JSONObject> cb) {
        JSONObject b = new JSONObject();
        try { b.put("tripId", tripId); b.put("title", title); } catch (Exception ignored) {}
        postAuthed(ctx, "/api/mobile/trips/rename", b, cb);
    }

    public static void deleteTrip(final Context ctx, final String tripId, final String pin, final Callback<JSONObject> cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String tok = MobileStore.get(ctx).getToken();
                    String encPin = java.net.URLEncoder.encode(pin != null ? pin : "", "UTF-8");
                    Resp r = request("DELETE", BASE_URL + "/api/mobile/trips/" + tripId + "?pin=" + encPin, null, tok);
                    JSONObject j = safeJson(r.body);
                    if (r.code == 200) ok(cb, j != null ? j : new JSONObject());
                    else err(cb, r.code, j != null ? j.optString("error", "Delete failed") : "Delete failed");
                } catch (Exception e) {
                    err(cb, 0, "No internet connection.");
                }
            }
        }).start();
    }

    public static void savePlace(final Context ctx, final String label, final String address,
                                 final double lat, final double lon, final String tripId, final String which,
                                 final Callback<JSONObject> cb) {
        JSONObject b = new JSONObject();
        try {
            b.put("label", label);
            b.put("address", address);
            b.put("lat", lat);
            b.put("lon", lon);
            b.put("tripId", tripId);
            b.put("which", which);
        } catch (Exception ignored) {}
        postAuthed(ctx, "/api/mobile/places", b, cb);
    }

    public static void deletePlace(final Context ctx, final String placeId, final Callback<JSONObject> cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String tok = MobileStore.get(ctx).getToken();
                    Resp r = request("DELETE", BASE_URL + "/api/mobile/places/" + placeId, null, tok);
                    JSONObject j = safeJson(r.body);
                    if (r.code == 200) ok(cb, j != null ? j : new JSONObject());
                    else err(cb, r.code, j != null ? j.optString("error", "Remove failed") : "Remove failed");
                } catch (Exception e) {
                    err(cb, 0, "No internet connection.");
                }
            }
        }).start();
    }

    public static void logout(final Context ctx) {
        final String tok = MobileStore.get(ctx).getToken();
        MobileStore.get(ctx).clearSession();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!tok.isEmpty()) request("POST", BASE_URL + "/api/mobile/logout", "{}", tok);
                } catch (Exception ignored) {}
            }
        }).start();
    }

    private static void postAuthed(final Context ctx, final String path, final JSONObject body, final Callback<JSONObject> cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String tok = MobileStore.get(ctx).getToken();
                    Resp r = request("POST", BASE_URL + path, body.toString(), tok);
                    JSONObject j = safeJson(r.body);
                    if (r.code == 200) ok(cb, j != null ? j : new JSONObject());
                    else err(cb, r.code, j != null ? j.optString("error", "Request failed") : "Request failed");
                } catch (Exception e) {
                    err(cb, 0, "No internet connection.");
                }
            }
        }).start();
    }

    private static String deviceLabel() {
        String m = Build.MODEL != null ? Build.MODEL.trim() : "Android Phone";
        return m.length() > 60 ? m.substring(0, 60) : m;
    }

    private static <T> void ok(final Callback<T> cb, final T val) {
        if (cb == null) return;
        main.post(new Runnable() { @Override public void run() { cb.onSuccess(val); } });
    }

    private static <T> void err(final Callback<T> cb, final int code, final String msg) {
        if (cb == null) return;
        main.post(new Runnable() { @Override public void run() { cb.onError(code, msg); } });
    }

    private static JSONObject safeJson(String s) {
        try { return s != null && !s.isEmpty() ? new JSONObject(s) : null; }
        catch (Exception e) { return null; }
    }

    private static final class Resp {
        final int code;
        final String body;
        Resp(int code, String body) { this.code = code; this.body = body; }
    }

    private static Resp request(String method, String urlStr, String jsonBody, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(20_000);
            conn.setRequestProperty("Accept", "application/json");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = "";
            if (is != null) {
                try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[2048];
                    int n;
                    while ((n = is.read(buf)) != -1) out.write(buf, 0, n);
                    body = new String(out.toByteArray(), StandardCharsets.UTF_8);
                } finally {
                    try { is.close(); } catch (Exception ignored) {}
                }
            }
            return new Resp(code, body);
        } finally {
            conn.disconnect();
        }
    }
}
