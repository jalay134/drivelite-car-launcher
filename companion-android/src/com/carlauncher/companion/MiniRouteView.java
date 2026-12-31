package com.carlauncher.companion;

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
 * Compact native GPS route sparkline card rendered right inside Trip list cards.
 */
public class MiniRouteView extends View {
    private final List<double[]> pts = new ArrayList<>();
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    public MiniRouteView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        bg.setColor(0xFF0E1626);
        grid.setColor(0x1694A3B8);
        grid.setStrokeWidth(Math.max(1f, d * 0.7f));
        glow.setColor(0x456366F1);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(d * 6f);
        glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(0xFF818CF8);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(d * 2.5f);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        startDot.setColor(0xFF22C55E);
        endDot.setColor(0xFFEF4444);
        ring.setColor(Color.WHITE);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(d * 1.5f);
    }

    public void setTrip(Models.Trip t) {
        pts.clear();
        if (t == null) { invalidate(); return; }
        try {
            JSONArray arr = new JSONArray(t.routeJson != null ? t.routeJson : "[]");
            for (int i = 0; i < arr.length(); i++) {
                JSONArray p = arr.optJSONArray(i);
                if (p != null && p.length() >= 2) {
                    double lat = p.optDouble(0, 0), lon = p.optDouble(1, 0);
                    if (Math.abs(lat) > 0.0001 || Math.abs(lon) > 0.0001) pts.add(new double[]{lat, lon});
                }
            }
        } catch (Exception ignored) {}
        if (pts.isEmpty() && (Math.abs(t.startLat) > 0.0001 || Math.abs(t.startLon) > 0.0001)) {
            pts.add(new double[]{t.startLat, t.startLon});
        }
        if (Math.abs(t.endLat) > 0.0001 || Math.abs(t.endLon) > 0.0001) {
            pts.add(new double[]{t.endLat, t.endLon});
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
        rect.set(0, 0, w, h);
        c.drawRoundRect(rect, d * 12f, d * 12f, bg);
        float step = d * 18f;
        for (float x = step; x < w; x += step) c.drawLine(x, 0, x, h, grid);
        for (float y = step; y < h; y += step) c.drawLine(0, y, w, y, grid);
        if (pts.isEmpty()) return;

        double minLat = pts.get(0)[0], maxLat = minLat, minLon = pts.get(0)[1], maxLon = minLon;
        for (double[] p : pts) {
            if (p[0] < minLat) minLat = p[0];
            if (p[0] > maxLat) maxLat = p[0];
            if (p[1] < minLon) minLon = p[1];
            if (p[1] > maxLon) maxLon = p[1];
        }
        float pad = d * 14f;
        double cos = Math.max(0.2, Math.cos(Math.toRadians((minLat + maxLat) * 0.5)));
        double spanLat = Math.max(0.001, maxLat - minLat);
        double spanLon = Math.max(0.001, (maxLon - minLon) * cos);
        double scale = Math.min((w - pad * 2) / spanLon, (h - pad * 2) / spanLat);
        double ox = (w - spanLon * scale) * 0.5, oy = (h - spanLat * scale) * 0.5;
        float r = d * 4f;
        if (pts.size() == 1) {
            c.drawCircle(w / 2f, h / 2f, r, startDot);
            c.drawCircle(w / 2f, h / 2f, r, ring);
            return;
        }
        path.reset();
        float sx = 0, sy = 0, ex = 0, ey = 0;
        for (int i = 0; i < pts.size(); i++) {
            float x = (float) (ox + ((pts.get(i)[1] - minLon) * cos) * scale);
            float y = (float) (oy + (maxLat - pts.get(i)[0]) * scale);
            if (i == 0) { path.moveTo(x, y); sx = x; sy = y; }
            else { path.lineTo(x, y); ex = x; ey = y; }
        }
        c.drawPath(path, glow);
        c.drawPath(path, line);
        c.drawCircle(sx, sy, r, startDot);
        c.drawCircle(sx, sy, r, ring);
        c.drawCircle(ex, ey, r, endDot);
        c.drawCircle(ex, ey, r, ring);
    }
}
