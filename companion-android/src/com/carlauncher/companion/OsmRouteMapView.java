package com.carlauncher.companion;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * True 100% NATIVE interactive OpenStreetMap Canvas map view (zero WebView!).
 * Supports smooth pan/drag, pinch-to-zoom, double-tap zoom, disk + LRU tile caching,
 * dark-mode Material 3 tile tinting, glowing indigo route polyline, and green/red pins.
 */
public class OsmRouteMapView extends View {
    private static final int TILE_SIZE = 256;
    private static final int MIN_ZOOM = 3;
    private static final int MAX_ZOOM = 18;

    private final List<double[]> route = new ArrayList<>();
    private final LruCache<String, Bitmap> memCache = new LruCache<String, Bitmap>(48);
    private final Set<String> inFlight = new HashSet<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final File cacheDir;

    private double centerLat = 23.0225;
    private double centerLon = 72.5714;
    private int zoom = 13;
    private boolean autoFitDone = false;

    private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startPin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endPin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint attrPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;
    private float accumScale = 1f;

    public OsmRouteMapView(Context ctx) {
        super(ctx);
        cacheDir = new File(ctx.getCacheDir(), "osm_tiles");
        if (!cacheDir.exists()) cacheDir.mkdirs();

        // Sleek dark-mode matrix for OSM tiles so they match Material 3 Obsidian UI
        ColorMatrix invert = new ColorMatrix(new float[]{
                -0.88f, 0, 0, 0, 232,
                0, -0.88f, 0, 0, 236,
                0, 0, -0.80f, 0, 248,
                0, 0, 0, 1f, 0
        });
        tilePaint.setColorFilter(new ColorMatrixColorFilter(invert));

        float d = ctx.getResources().getDisplayMetrics().density;
        gridPaint.setColor(0x1894A3B8);
        gridPaint.setStrokeWidth(Math.max(1f, d * 0.8f));

        glowPaint.setColor(0x556366F1);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(d * 10f);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);

        linePaint.setColor(0xFF818CF8);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(d * 4.5f);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        startPin.setColor(0xFF22C55E);
        endPin.setColor(0xFFEF4444);
        pinRing.setColor(Color.WHITE);
        pinRing.setStyle(Paint.Style.STROKE);
        pinRing.setStrokeWidth(d * 3f);

        attrPaint.setColor(0xAACBD5E1);
        attrPaint.setTextSize(d * 9.5f);
        attrPaint.setTextAlign(Paint.Align.RIGHT);

        scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                accumScale *= d.getScaleFactor();
                if (accumScale > 1.38f && zoom < MAX_ZOOM) {
                    zoom++;
                    accumScale = 1f;
                    invalidate();
                } else if (accumScale < 0.72f && zoom > MIN_ZOOM) {
                    zoom--;
                    accumScale = 1f;
                    invalidate();
                }
                return true;
            }
        });

        gestureDetector = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                double worldSize = TILE_SIZE * Math.pow(2.0, zoom);
                double cx = lonToWorldX(centerLon, worldSize) + dx;
                double cy = latToWorldY(centerLat, worldSize) + dy;
                centerLon = clamp(worldXToLon(cx, worldSize), -180.0, 180.0);
                centerLat = clamp(worldYToLat(cy, worldSize), -85.0, 85.0);
                invalidate();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (zoom < MAX_ZOOM) {
                    zoom++;
                    invalidate();
                }
                return true;
            }
        });
    }

    public void setTrip(Models.Trip t) {
        route.clear();
        if (t != null) {
            try {
                JSONArray arr = new JSONArray(t.routeJson != null ? t.routeJson : "[]");
                for (int i = 0; i < arr.length(); i++) {
                    JSONArray p = arr.optJSONArray(i);
                    if (p != null && p.length() >= 2) {
                        double lat = p.optDouble(0, 0), lon = p.optDouble(1, 0);
                        if (valid(lat, lon)) route.add(new double[]{lat, lon});
                    }
                }
            } catch (Exception ignored) {}
            if (route.isEmpty() && valid(t.startLat, t.startLon)) {
                route.add(new double[]{t.startLat, t.startLon});
            }
            if (valid(t.endLat, t.endLon)) {
                if (route.isEmpty() || Math.hypot(route.get(route.size() - 1)[0] - t.endLat,
                        route.get(route.size() - 1)[1] - t.endLon) > 0.00005) {
                    route.add(new double[]{t.endLat, t.endLon});
                }
            }
        }
        autoFitDone = false;
        if (getWidth() > 0 && getHeight() > 0) fitRoute();
        invalidate();
    }

    public void recenter() {
        fitRoute();
        invalidate();
    }

    private void fitRoute() {
        if (route.isEmpty() || getWidth() <= 0 || getHeight() <= 0) return;
        double minLat = route.get(0)[0], maxLat = minLat, minLon = route.get(0)[1], maxLon = minLon;
        for (double[] p : route) {
            if (p[0] < minLat) minLat = p[0];
            if (p[0] > maxLat) maxLat = p[0];
            if (p[1] < minLon) minLon = p[1];
            if (p[1] > maxLon) maxLon = p[1];
        }
        centerLat = (minLat + maxLat) * 0.5;
        centerLon = (minLon + maxLon) * 0.5;

        if (route.size() == 1 || (Math.abs(maxLat - minLat) < 0.0005 && Math.abs(maxLon - minLon) < 0.0005)) {
            zoom = 15;
        } else {
            int padW = Math.max(80, getWidth() - M3.dp(getContext(), 96));
            int padH = Math.max(80, getHeight() - M3.dp(getContext(), 110));
            for (int z = 17; z >= MIN_ZOOM; z--) {
                double ws = TILE_SIZE * Math.pow(2.0, z);
                double dx = Math.abs(lonToWorldX(maxLon, ws) - lonToWorldX(minLon, ws));
                double dy = Math.abs(latToWorldY(minLat, ws) - latToWorldY(maxLat, ws));
                if (dx <= padW && dy <= padH) {
                    zoom = z;
                    break;
                }
            }
        }
        autoFitDone = true;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (!autoFitDone && w > 0 && h > 0) fitRoute();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        boolean s = scaleDetector.onTouchEvent(event);
        boolean g = gestureDetector.onTouchEvent(event);
        return s || g || super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xFF0E1626);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        double worldSize = TILE_SIZE * Math.pow(2.0, zoom);
        double centerX = lonToWorldX(centerLon, worldSize);
        double centerY = latToWorldY(centerLat, worldSize);
        int maxTile = 1 << zoom;

        int leftTile = (int) Math.floor((centerX - w / 2.0) / TILE_SIZE);
        int rightTile = (int) Math.floor((centerX + w / 2.0) / TILE_SIZE);
        int topTile = (int) Math.floor((centerY - h / 2.0) / TILE_SIZE);
        int bottomTile = (int) Math.floor((centerY + h / 2.0) / TILE_SIZE);

        for (int tx = leftTile; tx <= rightTile; tx++) {
            for (int ty = topTile; ty <= bottomTile; ty++) {
                if (ty < 0 || ty >= maxTile) continue;
                int wrapX = ((tx % maxTile) + maxTile) % maxTile;
                float drawX = (float) (tx * TILE_SIZE - centerX + w / 2.0);
                float drawY = (float) (ty * TILE_SIZE - centerY + h / 2.0);
                Bitmap bmp = getOrFetchTile(zoom, wrapX, ty);
                if (bmp != null) {
                    canvas.drawBitmap(bmp, drawX, drawY, tilePaint);
                } else {
                    canvas.drawLine(drawX, drawY, drawX + TILE_SIZE, drawY, gridPaint);
                    canvas.drawLine(drawX, drawY, drawX, drawY + TILE_SIZE, gridPaint);
                }
            }
        }

        // Draw route polyline and start/end pins
        if (!route.isEmpty()) {
            float d = getResources().getDisplayMetrics().density;
            float r = d * 7.5f;
            if (route.size() == 1) {
                float sx = (float) (lonToWorldX(route.get(0)[1], worldSize) - centerX + w / 2.0);
                float sy = (float) (latToWorldY(route.get(0)[0], worldSize) - centerY + h / 2.0);
                canvas.drawCircle(sx, sy, r, startPin);
                canvas.drawCircle(sx, sy, r, pinRing);
            } else {
                path.reset();
                float sx = 0, sy = 0, ex = 0, ey = 0;
                for (int i = 0; i < route.size(); i++) {
                    float px = (float) (lonToWorldX(route.get(i)[1], worldSize) - centerX + w / 2.0);
                    float py = (float) (latToWorldY(route.get(i)[0], worldSize) - centerY + h / 2.0);
                    if (i == 0) { path.moveTo(px, py); sx = px; sy = py; }
                    else { path.lineTo(px, py); ex = px; ey = py; }
                }
                canvas.drawPath(path, glowPaint);
                canvas.drawPath(path, linePaint);
                canvas.drawCircle(sx, sy, r, startPin);
                canvas.drawCircle(sx, sy, r, pinRing);
                canvas.drawCircle(ex, ey, r, endPin);
                canvas.drawCircle(ex, ey, r, pinRing);
            }
        }

        canvas.drawText("© OpenStreetMap", w - M3.dp(getContext(), 10), h - M3.dp(getContext(), 34), attrPaint);
    }

    private Bitmap getOrFetchTile(final int z, final int x, final int y) {
        final String key = z + "/" + x + "/" + y;
        Bitmap cached = memCache.get(key);
        if (cached != null) return cached;

        synchronized (inFlight) {
            if (inFlight.contains(key)) return null;
            inFlight.add(key);
        }

        executor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bmp = null;
                File disk = new File(cacheDir, z + "_" + x + "_" + y + ".png");
                try {
                    if (disk.exists() && disk.length() > 100) {
                        bmp = BitmapFactory.decodeFile(disk.getAbsolutePath());
                    }
                    if (bmp == null) {
                        String url = "https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png";
                        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                        conn.setConnectTimeout(6000);
                        conn.setReadTimeout(8000);
                        conn.setRequestProperty("User-Agent", "DriveLiteMobile/2.0 (https://github.com/jalay134/drivelite-car-launcher)");
                        if (conn.getResponseCode() == 200) {
                            try (InputStream is = conn.getInputStream();
                                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                                byte[] buf = new byte[4096];
                                int n;
                                while ((n = is.read(buf)) != -1) out.write(buf, 0, n);
                                byte[] data = out.toByteArray();
                                bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                                if (bmp != null) {
                                    try (FileOutputStream fos = new FileOutputStream(disk)) {
                                        fos.write(data);
                                    } catch (Exception ignored) {}
                                }
                            }
                        }
                        conn.disconnect();
                    }
                } catch (Exception ignored) {
                } finally {
                    synchronized (inFlight) { inFlight.remove(key); }
                }
                if (bmp != null) {
                    memCache.put(key, bmp);
                    main.post(new Runnable() {
                        @Override
                        public void run() { invalidate(); }
                    });
                }
            }
        });
        return null;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        executor.shutdownNow();
    }

    private static boolean valid(double lat, double lon) {
        return Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0
                && (Math.abs(lat) > 0.0001 || Math.abs(lon) > 0.0001);
    }

    private static double lonToWorldX(double lon, double worldSize) {
        return (lon + 180.0) / 360.0 * worldSize;
    }

    private static double latToWorldY(double lat, double worldSize) {
        double rad = Math.toRadians(clamp(lat, -85.0511, 85.0511));
        return (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI) * 0.5 * worldSize;
    }

    private static double worldXToLon(double x, double worldSize) {
        return x / worldSize * 360.0 - 180.0;
    }

    private static double worldYToLat(double y, double worldSize) {
        double n = Math.PI - 2.0 * Math.PI * y / worldSize;
        return Math.toDegrees(Math.atan(0.5 * (Math.exp(n) - Math.exp(-n))));
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
