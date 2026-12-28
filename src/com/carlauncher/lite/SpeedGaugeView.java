package com.carlauncher.lite;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/**
 * Ultra-fast 60fps Canvas speedometer arc gauge.
 * Caches the static track arc + tick marks into a Bitmap (only rebuilt on resize),
 * avoids all per-frame string/object churn where possible, and stops invalidating when idle.
 */
public class SpeedGaugeView extends View {
    private static final float START_ANGLE = 138f;
    private static final float SWEEP_ANGLE = 264f;

    private static final int COLOR_TRACK = Color.parseColor("#1E2837");
    private static final int COLOR_TICK = Color.parseColor("#35455B");
    private static final int COLOR_TEAL = Color.parseColor("#00D4AA");
    private static final int COLOR_AMBER = Color.parseColor("#F59E0B");
    private static final int COLOR_RED = Color.parseColor("#EF4444");
    private static final int COLOR_TEXT = Color.parseColor("#F4F7FB");
    private static final int COLOR_MUTED = Color.parseColor("#8C9BB0");
    private static final int COLOR_SUB = Color.parseColor("#6E7F96");
    private static final int COLOR_AVG = Color.parseColor("#FCD34D");

    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint speedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private Bitmap bgCache;
    private float cachedCx, cachedCy, cachedRadius, cachedSize;
    private float cachedSpeedBaseline, cachedUnitBaseline, cachedGpsY, cachedAvgY;

    private float targetSpeedKmh = 0f;
    private float displayedSpeedKmh = 0f;
    private float tripAvgKmh = 0f;
    private float tripMaxKmh = 0f;
    private boolean useMph = false;
    private boolean gpsLocked = false;

    private int lastShownSpeed = -1;
    private String speedStr = "0";
    private int lastAvgShown = -1;
    private int lastMaxShown = -1;
    private boolean lastAvgMph = false;
    private String avgLineStr = "AVG 0 km/h  ·  MAX 0";

    public SpeedGaugeView(Context context) {
        super(context);
        init();
    }

    public SpeedGaugeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public SpeedGaugeView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(COLOR_TEAL);

        Typeface med = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        speedPaint.setColor(COLOR_TEXT);
        speedPaint.setTextAlign(Paint.Align.CENTER);
        speedPaint.setTypeface(med);

        unitPaint.setColor(COLOR_TEAL);
        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setTypeface(med);
        unitPaint.setLetterSpacing(0.14f);

        subPaint.setColor(COLOR_MUTED);
        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTypeface(med);
    }

    public void setSpeed(float speedKmh, boolean mph, boolean locked) {
        setSpeed(speedKmh, this.tripAvgKmh, this.tripMaxKmh, mph, locked);
    }

    public void setSpeed(float speedKmh, float avgKmh, float maxKmh, boolean mph, boolean locked) {
        float cleanSpeed = Math.max(0f, speedKmh);
        float cleanAvg = Math.max(0f, avgKmh);
        float cleanMax = Math.max(0f, maxKmh);

        boolean changed = Math.abs(cleanSpeed - targetSpeedKmh) >= 0.25f
                || Math.abs(cleanAvg - tripAvgKmh) >= 0.5f
                || Math.abs(cleanMax - tripMaxKmh) >= 0.5f
                || mph != useMph
                || locked != gpsLocked;

        if (!changed) return;

        this.targetSpeedKmh = cleanSpeed;
        this.tripAvgKmh = cleanAvg;
        this.tripMaxKmh = cleanMax;
        this.useMph = mph;
        this.gpsLocked = locked;

        int shownSpeed = TripStore.formatSpeed(targetSpeedKmh, useMph);
        if (shownSpeed != lastShownSpeed) {
            lastShownSpeed = shownSpeed;
            speedStr = String.valueOf(shownSpeed);
        }

        int avgShown = TripStore.formatSpeed(tripAvgKmh, useMph);
        int maxShown = TripStore.formatSpeed(tripMaxKmh, useMph);
        if (avgShown != lastAvgShown || maxShown != lastMaxShown || useMph != lastAvgMph) {
            lastAvgShown = avgShown;
            lastMaxShown = maxShown;
            lastAvgMph = useMph;
            avgLineStr = "AVG " + avgShown + (useMph ? " mph  ·  MAX " : " km/h  ·  MAX ") + maxShown;
        }

        if (Math.abs(targetSpeedKmh - displayedSpeedKmh) < 0.35f) {
            displayedSpeedKmh = targetSpeedKmh;
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildCache(w, h);
    }

    private void rebuildCache(int w, int h) {
        if (bgCache != null) {
            bgCache.recycle();
            bgCache = null;
        }
        if (w <= 0 || h <= 0) return;

        cachedSize = Math.min(w, h);
        float stroke = Math.max(10f, cachedSize * 0.062f);
        float pad = stroke * 1.15f;
        cachedCx = w * 0.5f;
        cachedCy = h * 0.50f;
        cachedRadius = (cachedSize * 0.5f) - pad;

        arcRect.set(cachedCx - cachedRadius, cachedCy - cachedRadius,
                cachedCx + cachedRadius, cachedCy + cachedRadius);
        arcPaint.setStrokeWidth(stroke);

        speedPaint.setTextSize(cachedSize * 0.36f);
        cachedSpeedBaseline = cachedCy + (speedPaint.getTextSize() * 0.28f);
        unitPaint.setTextSize(cachedSize * 0.072f);
        cachedUnitBaseline = cachedSpeedBaseline + cachedSize * 0.105f;
        cachedGpsY = cachedCy + cachedRadius * 0.72f;
        cachedAvgY = cachedCy + cachedRadius * 0.90f;

        try {
            bgCache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bgCache);

            Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeCap(Paint.Cap.ROUND);
            track.setStrokeWidth(stroke);
            track.setColor(COLOR_TRACK);
            c.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE, false, track);

            Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
            tick.setStyle(Paint.Style.STROKE);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeWidth(Math.max(2f, stroke * 0.16f));
            tick.setColor(COLOR_TICK);

            float innerR = cachedRadius - stroke * 0.85f;
            float outerR = cachedRadius - stroke * 0.58f;
            for (int i = 0; i <= 12; i++) {
                double rad = Math.toRadians(START_ANGLE + (SWEEP_ANGLE * i / 12f));
                float cos = (float) Math.cos(rad);
                float sin = (float) Math.sin(rad);
                c.drawLine(
                        cachedCx + cos * innerR, cachedCy + sin * innerR,
                        cachedCx + cos * outerR, cachedCy + sin * outerR,
                        tick
                );
            }
        } catch (OutOfMemoryError ignored) {
            bgCache = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (cachedSize <= 0f) return;

        if (bgCache != null) {
            canvas.drawBitmap(bgCache, 0f, 0f, null);
        }

        // Smooth easing — stops calling postInvalidateOnAnimation once settled
        float diff = targetSpeedKmh - displayedSpeedKmh;
        boolean animating = Math.abs(diff) > 0.35f;
        if (animating) {
            displayedSpeedKmh += diff * 0.28f;
        } else {
            displayedSpeedKmh = targetSpeedKmh;
        }

        float maxScale = useMph ? 120f : 180f;
        float displayVal = useMph ? (float) (displayedSpeedKmh * TripStore.KM_TO_MILES) : displayedSpeedKmh;
        if (displayVal < 1.5f) displayVal = 0f;
        float fraction = Math.min(1f, Math.max(0f, displayVal / maxScale));

        if (fraction > 0.004f) {
            arcPaint.setColor(displayedSpeedKmh >= 120f ? COLOR_RED : (displayedSpeedKmh >= 80f ? COLOR_AMBER : COLOR_TEAL));
            canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE * fraction, false, arcPaint);
        }

        canvas.drawText(speedStr, cachedCx, cachedSpeedBaseline, speedPaint);

        unitPaint.setColor(gpsLocked ? COLOR_TEAL : COLOR_MUTED);
        canvas.drawText(useMph ? "MPH" : "KM/H", cachedCx, cachedUnitBaseline, unitPaint);

        subPaint.setTextSize(cachedSize * 0.052f);
        subPaint.setColor(COLOR_SUB);
        canvas.drawText(gpsLocked ? "GPS LIVE" : "ACQUIRING GPS", cachedCx, cachedGpsY, subPaint);

        subPaint.setTextSize(cachedSize * 0.056f);
        subPaint.setColor(COLOR_AVG);
        canvas.drawText(avgLineStr, cachedCx, cachedAvgY, subPaint);

        if (animating) {
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (bgCache != null) {
            bgCache.recycle();
            bgCache = null;
        }
    }
}
