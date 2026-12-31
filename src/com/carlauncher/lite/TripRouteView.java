package com.carlauncher.lite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight 100% offline GPS route renderer.
 * Draws the sampled trip polyline (indigo glow + core), green start pin, and red end pin
 * on a sleek dark card with subtle map-style grid lines — zero map SDK bloat.
 */
public class TripRouteView extends View {
    private final List<double[]> points = new ArrayList<>();
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path routePath = new Path();
    private final RectF cardRect = new RectF();

    public TripRouteView(Context context) {
        super(context);
        float d = context.getResources().getDisplayMetrics().density;

        bgPaint.setColor(0xFF0D1525);
        gridPaint.setColor(0x1894A3B8);
        gridPaint.setStrokeWidth(Math.max(1f, d * 0.8f));

        glowPaint.setColor(0x456366F1);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(d * 9f);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);

        linePaint.setColor(0xFF818CF8);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(d * 3.5f);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        startFill.setColor(0xFF22C55E);
        endFill.setColor(0xFFEF4444);

        ringPaint.setColor(Color.WHITE);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(d * 2.5f);

        textPaint.setColor(0xFF64748B);
        textPaint.setTextSize(d * 12f);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setRouteData(double startLat, double startLon, double endLat, double endLon, String routeJson) {
        points.clear();
        if (routeJson != null && routeJson.length() > 2) {
            try {
                JSONArray arr = new JSONArray(routeJson);
                for (int i = 0; i < arr.length(); i++) {
                    JSONArray pt = arr.optJSONArray(i);
                    if (pt != null && pt.length() >= 2) {
                        double lat = pt.optDouble(0, 0.0);
                        double lon = pt.optDouble(1, 0.0);
                        if (isValidCoord(lat, lon)) {
                            points.add(new double[]{lat, lon});
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (points.isEmpty() && isValidCoord(startLat, startLon)) {
            points.add(new double[]{startLat, startLon});
        }
        if (isValidCoord(endLat, endLon)) {
            if (points.isEmpty()) {
                points.add(new double[]{endLat, endLon});
            } else {
                double[] last = points.get(points.size() - 1);
                if (Math.abs(last[0] - endLat) > 0.00005 || Math.abs(last[1] - endLon) > 0.00005) {
                    points.add(new double[]{endLat, endLon});
                }
            }
        }
        invalidate();
    }

    private static boolean isValidCoord(double lat, double lon) {
        return Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0
                && (Math.abs(lat) > 0.0001 || Math.abs(lon) > 0.0001);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float d = getResources().getDisplayMetrics().density;
        float corner = d * 14f;

        cardRect.set(0f, 0f, w, h);
        canvas.drawRoundRect(cardRect, corner, corner, bgPaint);

        // Subtle map-style grid
        float step = d * 28f;
        for (float x = step; x < w; x += step) {
            canvas.drawLine(x, 0f, x, h, gridPaint);
        }
        for (float y = step; y < h; y += step) {
            canvas.drawLine(0f, y, w, y, gridPaint);
        }

        if (points.isEmpty()) {
            canvas.drawText("GPS route will appear once movement is recorded", w / 2f, h / 2f + d * 4f, textPaint);
            return;
        }

        double minLat = points.get(0)[0], maxLat = minLat;
        double minLon = points.get(0)[1], maxLon = minLon;
        for (double[] pt : points) {
            if (pt[0] < minLat) minLat = pt[0];
            if (pt[0] > maxLat) maxLat = pt[0];
            if (pt[1] < minLon) minLon = pt[1];
            if (pt[1] > maxLon) maxLon = pt[1];
        }

        float pad = d * 26f;
        float drawW = Math.max(1f, w - pad * 2f);
        float drawH = Math.max(1f, h - pad * 2f);

        // Cosine-corrected longitude scaling so north/south proportions look natural
        double avgLatRad = Math.toRadians((minLat + maxLat) * 0.5);
        double lonScale = Math.max(0.2, Math.cos(avgLatRad));
        double spanLat = Math.max(0.0008, maxLat - minLat);
        double spanLon = Math.max(0.0008, (maxLon - minLon) * lonScale);

        double scale = Math.min(drawW / spanLon, drawH / spanLat);
        double usedW = spanLon * scale;
        double usedH = spanLat * scale;
        double offsetX = (w - usedW) * 0.5;
        double offsetY = (h - usedH) * 0.5;

        float pinR = d * 6.5f;
        if (points.size() == 1) {
            canvas.drawCircle(w / 2f, h / 2f, pinR, startFill);
            canvas.drawCircle(w / 2f, h / 2f, pinR, ringPaint);
            return;
        }

        routePath.reset();
        float startX = 0f, startY = 0f, endX = 0f, endY = 0f;
        for (int i = 0; i < points.size(); i++) {
            double[] pt = points.get(i);
            float x = (float) (offsetX + ((pt[1] - minLon) * lonScale) * scale);
            float y = (float) (offsetY + (maxLat - pt[0]) * scale);
            if (i == 0) {
                routePath.moveTo(x, y);
                startX = x;
                startY = y;
            } else {
                routePath.lineTo(x, y);
                endX = x;
                endY = y;
            }
        }

        canvas.drawPath(routePath, glowPaint);
        canvas.drawPath(routePath, linePaint);

        canvas.drawCircle(startX, startY, pinR, startFill);
        canvas.drawCircle(startX, startY, pinR, ringPaint);
        canvas.drawCircle(endX, endY, pinR, endFill);
        canvas.drawCircle(endX, endY, pinR, ringPaint);
    }
}
