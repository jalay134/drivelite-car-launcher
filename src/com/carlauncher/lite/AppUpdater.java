package com.carlauncher.lite;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Lightweight Wi-Fi-only GitHub Release update checker & downloader for DriveLite.
 * Repo: jalay134/drivelite-car-launcher
 *
 * - Strictly checks over Wi-Fi only (never interferes with offline driving).
 * - Fetches /releases/latest JSON, compares semantic versions, extracts release changelog.
 * - Prefers an attached *.apk release asset; falls back cleanly to raw/<tag>/dist/DriveLite.apk.
 * - Verifies ZIP/APK magic bytes before launching Android's package installer via ApkFileProvider.
 */
public final class AppUpdater {
    public static final String REPO = "jalay134/drivelite-car-launcher";
    private static final String LATEST_RELEASE_API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String RAW_APK_TAG_TEMPLATE = "https://github.com/" + REPO + "/raw/%s/dist/DriveLite.apk";
    private static final String RAW_APK_MAIN = "https://github.com/" + REPO + "/raw/main/dist/DriveLite.apk";

    public static final long AUTO_CHECK_INTERVAL_MS = 30 * 60_000L; // 30 minutes

    public static final class UpdateInfo {
        public final String currentVersion;
        public final String latestTag;
        public final String latestVersion;
        public final String title;
        public final String changelog;
        public final String apkUrl;
        public final String fallbackApkUrl;
        public final String releasePageUrl;

        public UpdateInfo(String currentVersion, String latestTag, String latestVersion,
                          String title, String changelog, String apkUrl, String fallbackApkUrl,
                          String releasePageUrl) {
            this.currentVersion = currentVersion;
            this.latestTag = latestTag;
            this.latestVersion = latestVersion;
            this.title = title;
            this.changelog = changelog;
            this.apkUrl = apkUrl;
            this.fallbackApkUrl = fallbackApkUrl;
            this.releasePageUrl = releasePageUrl;
        }
    }

    public interface CheckCallback {
        void onUpdateAvailable(UpdateInfo info);
        void onUpToDate(String currentVersion);
        void onError(String message);
    }

    public interface DownloadCallback {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onComplete(File apkFile);
        void onError(String message);
    }

    public static final class CancelToken {
        public volatile boolean cancelled = false;
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean checkInFlight = false;

    private AppUpdater() {}

    public static boolean isWifiConnected(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                Network active = cm.getActiveNetwork();
                if (active == null) return false;
                NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                return caps != null
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
            } else {
                @SuppressWarnings("deprecation")
                NetworkInfo ni = cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
                return ni != null && ni.isConnected();
            }
        } catch (Exception e) {
            return false;
        }
    }

    public static String getCurrentVersion(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (pi != null && pi.versionName != null) {
                return pi.versionName;
            }
        } catch (Exception ignored) {
        }
        return "0.0.0";
    }

    /**
     * Checks GitHub for a newer release when Wi-Fi is connected.
     * If manual is false, respects 30-min throttle and skipped version tag.
     */
    public static void checkForUpdate(final Context context, final boolean manual, final CheckCallback cb) {
        final Context appCtx = context.getApplicationContext();
        if (!isWifiConnected(appCtx)) {
            if (manual && cb != null) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onError("Connect the stereo to Wi-Fi to check for updates.");
                    }
                });
            }
            return;
        }

        final TripStore store = TripStore.get(appCtx);
        long now = System.currentTimeMillis();
        if (!manual && (now - store.getLastUpdateCheckMs()) < AUTO_CHECK_INTERVAL_MS) {
            return;
        }
        if (checkInFlight) return;
        checkInFlight = true;

        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(LATEST_RELEASE_API);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(8_000);
                    conn.setReadTimeout(8_000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "DriveLite-CarLauncher");

                    int code = conn.getResponseCode();
                    if (code != 200) {
                        throw new Exception("GitHub returned HTTP " + code);
                    }

                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                    br.close();

                    store.setLastUpdateCheckMs(System.currentTimeMillis());

                    JSONObject json = new JSONObject(sb.toString());
                    String tag = json.optString("tag_name", "").trim();
                    String latestVer = stripVersionPrefix(tag);
                    String currentVer = getCurrentVersion(appCtx);
                    String title = json.optString("name", "DriveLite " + tag).trim();
                    String rawBody = json.optString("body", "Bug fixes and improvements.").trim();
                    String releaseUrl = json.optString("html_url", "https://github.com/" + REPO + "/releases/latest");

                    // Prefer release asset APK if present; fallback to raw/<tag>/dist/DriveLite.apk
                    String apkUrl = null;
                    JSONArray assets = json.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.optJSONObject(i);
                            if (a == null) continue;
                            String name = a.optString("name", "").toLowerCase();
                            if (name.endsWith(".apk")) {
                                apkUrl = a.optString("browser_download_url", null);
                                if (apkUrl != null && !apkUrl.isEmpty()) break;
                            }
                        }
                    }
                    String tagRawUrl = String.format(RAW_APK_TAG_TEMPLATE, tag);
                    if (apkUrl == null || apkUrl.isEmpty()) {
                        apkUrl = tagRawUrl;
                    }

                    if (!latestVer.isEmpty() && compareVersions(latestVer, currentVer) > 0) {
                        if (!manual && tag.equals(store.getSkippedUpdateVersion())) {
                            return;
                        }
                        final UpdateInfo info = new UpdateInfo(
                                currentVer,
                                tag,
                                latestVer,
                                title,
                                formatChangelog(rawBody),
                                apkUrl,
                                RAW_APK_MAIN,
                                releaseUrl
                        );
                        if (cb != null) {
                            MAIN.post(new Runnable() {
                                @Override
                                public void run() {
                                    cb.onUpdateAvailable(info);
                                }
                            });
                        }
                    } else if (cb != null) {
                        final String cur = currentVer;
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                cb.onUpToDate(cur);
                            }
                        });
                    }
                } catch (final Exception e) {
                    if (manual && cb != null) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                cb.onError("Update check failed: " + e.getMessage());
                            }
                        });
                    }
                } finally {
                    checkInFlight = false;
                    if (conn != null) conn.disconnect();
                }
            }
        }).start();
    }

    public static void downloadApk(final Context context, final UpdateInfo info,
                                   final CancelToken token, final DownloadCallback cb) {
        final Context appCtx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File out = ApkFileProvider.getUpdateFile(appCtx);
                    if (out.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                    }
                    boolean ok = tryDownload(info.apkUrl, out, token, cb);
                    if (!ok && !token.cancelled && info.fallbackApkUrl != null
                            && !info.fallbackApkUrl.equals(info.apkUrl)) {
                        ok = tryDownload(info.fallbackApkUrl, out, token, cb);
                    }
                    if (token.cancelled) {
                        if (out.exists()) //noinspection ResultOfMethodCallIgnored
                            out.delete();
                        return;
                    }
                    if (!ok || !isValidApk(out)) {
                        if (out.exists()) //noinspection ResultOfMethodCallIgnored
                            out.delete();
                        throw new Exception("Downloaded file is invalid or incomplete.");
                    }
                    final File doneFile = out;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onComplete(doneFile);
                        }
                    });
                } catch (final Exception e) {
                    if (!token.cancelled) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                cb.onError(e.getMessage() != null ? e.getMessage() : "Download failed.");
                            }
                        });
                    }
                }
            }
        }).start();
    }

    private static boolean tryDownload(String urlStr, File outFile, CancelToken token, final DownloadCallback cb) {
        HttpURLConnection conn = null;
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            String currentUrl = urlStr;
            int redirects = 0;
            while (redirects < 6) {
                URL url = new URL(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(20_000);
                conn.setRequestProperty("User-Agent", "DriveLite-CarLauncher");
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_PERM
                        || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.isEmpty()) return false;
                    currentUrl = loc;
                    redirects++;
                    continue;
                }
                if (code != 200) {
                    return false;
                }
                break;
            }
            if (conn == null) return false;

            final long total = conn.getContentLength();
            in = conn.getInputStream();
            fos = new FileOutputStream(outFile);

            byte[] buf = new byte[8192];
            long downloaded = 0L;
            long lastNotify = 0L;
            int n;
            while ((n = in.read(buf)) != -1) {
                if (token.cancelled) return false;
                fos.write(buf, 0, n);
                downloaded += n;
                long now = System.currentTimeMillis();
                if (now - lastNotify >= 100L || (total > 0 && downloaded >= total)) {
                    lastNotify = now;
                    final long dl = downloaded;
                    final int pct = total > 0 ? (int) Math.min(100, (dl * 100L) / total) : -1;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onProgress(pct, dl, total);
                        }
                    });
                }
            }
            fos.flush();
            return downloaded > 20_000L;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (fos != null) fos.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean isValidApk(File file) {
        if (!file.exists() || file.length() < 20_000L) return false;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            byte[] header = new byte[2];
            int n = fis.read(header);
            // Every APK is a ZIP archive starting with 'P', 'K'
            return n == 2 && header[0] == 'P' && header[1] == 'K';
        } catch (Exception e) {
            return false;
        } finally {
            try { if (fis != null) fis.close(); } catch (Exception ignored) {}
        }
    }

    public static boolean canInstallPackages(Context context) {
        if (Build.VERSION.SDK_INT < 26) return true;
        return context.getPackageManager().canRequestPackageInstalls();
    }

    public static void openInstallPermissionSettings(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                i.setData(Uri.parse("package:" + context.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean launchInstaller(Context context) {
        try {
            Uri uri = ApkFileProvider.getUpdateUri();
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String stripVersionPrefix(String v) {
        if (v == null) return "";
        v = v.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        int dash = v.indexOf('-');
        if (dash > 0) v = v.substring(0, dash);
        return v.trim();
    }

    public static int compareVersions(String a, String b) {
        String[] pa = stripVersionPrefix(a).split("\\.");
        String[] pb = stripVersionPrefix(b).split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int na = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int nb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (na != nb) return na > nb ? 1 : -1;
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String formatChangelog(String md) {
        if (md == null || md.trim().isEmpty()) return "Bug fixes and improvements.";
        // Clean basic markdown so it reads neatly in a dark AlertDialog
        String[] lines = md.split("\\r?\\n");
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            String t = line.trim();
            // Skip duplicate markdown download section links if present
            if (t.toLowerCase().startsWith("### direct downloads")
                    || t.toLowerCase().startsWith("### downloads")) {
                break;
            }
            t = t.replaceAll("^#{1,4}\\s*", "");
            t = t.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
            t = t.replace("`", "");
            if (t.startsWith("- ")) t = "• " + t.substring(2);
            out.append(t).append("\n");
        }
        String res = out.toString().trim();
        return res.isEmpty() ? "Bug fixes and improvements." : res;
    }
}
