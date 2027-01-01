package com.carlauncher.companion;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;

/**
 * Sleek circular Suzuki Connect-style Avg Speed gauge with fine radial ticks,
 * glowing arc progress ring, and centered crisp numeric readout.
 */
public class AvgSpeedGaugeView extends View {
    private final Paint outerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeTickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private double avgSpeedKmh = 0.0;
    private double maxScaleKmh = 120.0;
    private String unitText = "km/h";
    private String labelText = "Avg Speed";
    private final float density;

    public AvgSpeedGaugeView(Context ctx) {
        super(ctx);
        this.density = ctx.getResources().getDisplayMetrics().density;

        outerRingPaint.setStyle(Paint.Style.STROKE);
        outerRingPaint.setStrokeWidth(2.6f * density);
        outerRingPaint.setStrokeCap(Paint.Cap.ROUND);
        outerRingPaint.setColor(0xFF9EB4CC);

        activeArcPaint.setStyle(Paint.Style.STROKE);
        activeArcPaint.setStrokeWidth(3.2f * density);
        activeArcPaint.setStrokeCap(Paint.Cap.ROUND);
        activeArcPaint.setColor(0xFF2EA8FF);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(8.5f * density);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setColor(0x2A2EA8FF);

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeWidth(1.1f * density);
        tickPaint.setColor(0xFF4F6987);

        activeTickPaint.setStyle(Paint.Style.STROKE);
        activeTickPaint.setStrokeWidth(1.4f * density);
        activeTickPaint.setColor(0xFF60C8FF);

        valuePaint.setColor(0xFFF8FAFC);
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));

        unitPaint.setColor(0xFFB6CAE0);
        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        labelPaint.setColor(0xFFDCE7F5);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    public void setAvgSpeed(double kmh, String unit, String label) {
        this.avgSpeedKmh = Math.max(0.0, kmh);
        this.unitText = unit != null ? unit : "km/h";
        this.labelText = label != null ? label : "Avg Speed";
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f + 4f * density;
        float radius = Math.min(w, h) / 2f - 8f * density;

        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);

        // Faint metallic circular shadow behind dial
        Paint innerBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        innerBg.setStyle(Paint.Style.FILL);
        innerBg.setColor(0x280C2340);
        canvas.drawCircle(cx, cy, radius - 3f * density, innerBg);

        // 252-degree sweep starting from bottom-left (144 deg) clockwise
        float startAngle = 144f;
        float totalSweep = 252f;

        // Soft silver outer halo ring (like Suzuki Connect)
        outerRingPaint.setShader(new SweepGradient(cx, cy,
                new int[]{0xFF39506B, 0xFF9FB4CC, 0xFFC8D7E8, 0xFF9FB4CC, 0xFF39506B},
                new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}));
        canvas.drawArc(arcRect, startAngle, totalSweep, false, outerRingPaint);
        outerRingPaint.setShader(null);

        // Fine radial ticks along the inside of the ring
        int tickCount = 34;
        float frac = (float) Math.min(1.0, avgSpeedKmh / maxScaleKmh);
        for (int i = 0; i <= tickCount; i++) {
            float t = i / (float) tickCount;
            double deg = startAngle + t * totalSweep;
            double rad = Math.toRadians(deg);
            boolean major = (i % 5 == 0);
            float rOuter = radius - 3.5f * density;
            float rInner = radius - (major ? 10.5f : 7.0f) * density;
            float x1 = cx + (float) Math.cos(rad) * rInner;
            float y1 = cy + (float) Math.sin(rad) * rInner;
            float x2 = cx + (float) Math.cos(rad) * rOuter;
            float y2 = cy + (float) Math.sin(rad) * rOuter;
            canvas.drawLine(x1, y1, x2, y2, (t <= frac && avgSpeedKmh > 0.5) ? activeTickPaint : tickPaint);
        }

        // Electric blue progress arc overlay when speed > 0
        if (avgSpeedKmh > 0.5) {
            float sweep = Math.max(8f, totalSweep * frac);
            canvas.drawArc(arcRect, startAngle, sweep, false, glowPaint);
            canvas.drawArc(arcRect, startAngle, sweep, false, activeArcPaint);
        }

        // Center speed number + unit + Avg Speed label
        valuePaint.setTextSize(radius * 0.52f);
        unitPaint.setTextSize(radius * 0.19f);
        labelPaint.setTextSize(radius * 0.19f);

        String num = String.valueOf(Math.round(avgSpeedKmh));
        canvas.drawText(num, cx, cy - radius * 0.04f, valuePaint);
        canvas.drawText(unitText, cx, cy + radius * 0.22f, unitPaint);
        canvas.drawText(labelText, cx, cy + radius * 0.46f, labelPaint);
    }
}
