package com.carlauncher.companion;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

public final class MobileStore {
    private static final String PREF = "drivelite_mobile_store";
    private static final String KEY_TOKEN = "session_token";
    private static final String KEY_NAME = "display_name";
    private static final String KEY_EMAIL = "email";
    private static final String KEY_CACHED_DASH = "cached_dashboard_json";
    private static final String KEY_LAST_REFRESH = "last_refresh_ms";

    private static MobileStore instance;
    private final SharedPreferences prefs;

    public static synchronized MobileStore get(Context context) {
        if (instance == null) {
            instance = new MobileStore(context.getApplicationContext());
        }
        return instance;
    }

    private MobileStore(Context context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public boolean isSignedIn() {
        String t = prefs.getString(KEY_TOKEN, "");
        return t != null && !t.isEmpty();
    }

    public String getToken() {
        return prefs.getString(KEY_TOKEN, "");
    }

    public String getDisplayName() {
        return prefs.getString(KEY_NAME, "DriveLite Driver");
    }

    public String getEmail() {
        return prefs.getString(KEY_EMAIL, "");
    }

    public void saveSession(String token, String name, String email) {
        prefs.edit()
                .putString(KEY_TOKEN, token)
                .putString(KEY_NAME, name != null && !name.isEmpty() ? name : "DriveLite Driver")
                .putString(KEY_EMAIL, email != null ? email : "")
                .apply();
    }

    public void clearSession() {
        prefs.edit()
                .remove(KEY_TOKEN)
                .remove(KEY_NAME)
                .remove(KEY_EMAIL)
                .remove(KEY_CACHED_DASH)
                .remove(KEY_LAST_REFRESH)
                .apply();
    }

    public void saveDashboardJson(String json) {
        prefs.edit()
                .putString(KEY_CACHED_DASH, json)
                .putLong(KEY_LAST_REFRESH, System.currentTimeMillis())
                .apply();
    }

    public Models.Dashboard loadCachedDashboard() {
        String raw = prefs.getString(KEY_CACHED_DASH, null);
        if (raw == null || raw.isEmpty()) return null;
        try {
            return Models.Dashboard.fromJson(new JSONObject(raw));
        } catch (Exception e) {
            return null;
        }
    }

    public long getLastRefreshMs() {
        return prefs.getLong(KEY_LAST_REFRESH, 0L);
    }
}
