package com.carlauncher.companion;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * Suzuki Connect-inspired midnight perspective highway scene featuring the user's
 * Maruti Suzuki Dzire ZXi+ rear cutout photo, glowing electric-blue S-curve route
 * ascending from the car, and 3 labeled route nodes pulled from real synced trips.
 */
public class ConnectHeroRoadView extends View {
    private final float density;
    private Bitmap carBitmap;

    private final Paint lanePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint routeOuterGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint routeMidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint routeCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint horizonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private String topLabel = "Pair stereo to see your latest route";
    private String midLabel = "Syncs automatically on Wi-Fi";
    private String startLabel = "Tap to open trip map";
    private boolean hasTrip = false;

    public ConnectHeroRoadView(Context ctx) {
        super(ctx);
        this.density = ctx.getResources().getDisplayMetrics().density;
        carBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.car_dzire);

        lanePaint.setStyle(Paint.Style.STROKE);
        lanePaint.setStrokeWidth(1.5f * density);
        lanePaint.setStrokeCap(Paint.Cap.ROUND);

        routeOuterGlow.setStyle(Paint.Style.STROKE);
        routeOuterGlow.setStrokeCap(Paint.Cap.ROUND);
        routeOuterGlow.setStrokeJoin(Paint.Join.ROUND);

        routeMidPaint.setStyle(Paint.Style.STROKE);
        routeMidPaint.setStrokeCap(Paint.Cap.ROUND);
        routeMidPaint.setStrokeJoin(Paint.Join.ROUND);

        routeCorePaint.setStyle(Paint.Style.STROKE);
        routeCorePaint.setStrokeCap(Paint.Cap.ROUND);
        routeCorePaint.setStrokeJoin(Paint.Join.ROUND);

        nodeOuterPaint.setStyle(Paint.Style.FILL);
        nodeOuterPaint.setColor(0xFF19589E);

        nodeCorePaint.setStyle(Paint.Style.FILL);
        nodeCorePaint.setColor(0xFF38BDF8);

        pinFillPaint.setStyle(Paint.Style.FILL);
        pinFillPaint.setColor(0xFF0A2442);

        pinRingPaint.setStyle(Paint.Style.STROKE);
        pinRingPaint.setStrokeWidth(2.2f * density);
        pinRingPaint.setColor(0xFF38BDF8);

        labelPaint.setColor(0xFF8EA7C4);
        labelPaint.setTextSize(12.5f * density);
        labelPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    public void setLatestTrip(Models.Trip t) {
        if (t == null) {
            hasTrip = false;
            topLabel = "Pair stereo to see your latest route";
            midLabel = "Auto-syncs on Wi-Fi";
            startLabel = "Tap to open Trip Log";
        } else {
            hasTrip = true;
            topLabel = cleanLabel(t.displayEnd(), "Destination");
            midLabel = cleanLabel(t.title + " · " + t.formattedKm() + " km · Avg " + Math.round(t.avgKmh) + " km/h", "Latest Drive");
            startLabel = cleanLabel(t.displayStart(), "Trip Start");
        }
        invalidate();
    }

    private static String cleanLabel(String s, String fallback) {
        if (s == null || s.trim().isEmpty()) return fallback;
        return s.trim();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w * 0.50f;
        float roadBottomY = h - 10f * density;
        float carDrawW = Math.min(w * 0.36f, 152f * density);
        float carDrawH = carBitmap != null
                ? carDrawW * ((float) carBitmap.getHeight() / (float) carBitmap.getWidth())
                : carDrawW * 0.92f;
        float carTop = roadBottomY - carDrawH - 4f * density;
        float carBottom = carTop + carDrawH;

        // Subtle atmospheric horizon glow behind the car
        horizonPaint.setShader(new RadialGradient(
                cx, carTop + carDrawH * 0.45f, w * 0.52f,
                new int[]{0x2E1C4E85, 0x100E2A4D, 0x00040B15},
                new float[]{0f, 0.5f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0, 0, w, h, horizonPaint);

        // Perspective dark highway lane lines converging upward behind the car
        float vpY = carTop - h * 0.22f;
        float leftBotX = w * 0.08f;
        float rightBotX = w * 0.92f;
        float leftTopX = cx - carDrawW * 0.58f;
        float rightTopX = cx + carDrawW * 0.58f;

        LinearGradient laneGrad = new LinearGradient(
                0, roadBottomY, 0, Math.max(0, vpY),
                new int[]{0x003B5677, 0x7A496A8E, 0x002B4868},
                new float[]{0f, 0.42f, 1f},
                Shader.TileMode.CLAMP
        );
        lanePaint.setShader(laneGrad);
        canvas.drawLine(leftBotX, roadBottomY, leftTopX, Math.max(0, vpY), lanePaint);
        canvas.drawLine(rightBotX, roadBottomY, rightTopX, Math.max(0, vpY), lanePaint);
        lanePaint.setShader(null);

        // Glowing electric-blue S-curve route ascending from right of car up to top-left pin
        float p0x = w * 0.80f;
        float p0y = carTop + carDrawH * 0.14f;
        float p1x = w * 0.67f;
        float p1y = carTop - h * 0.10f;
        float p2x = w * 0.53f;
        float p2y = carTop - h * 0.25f;
        float p3x = w * 0.36f;
        float p3y = Math.max(38f * density, h * 0.14f);

        Path routePath = new Path();
        routePath.moveTo(p0x, p0y);
        routePath.cubicTo(p0x - w * 0.06f, p0y - h * 0.07f, p1x + w * 0.08f, p1y + h * 0.05f, p1x, p1y);
        routePath.cubicTo(p1x - w * 0.03f, p1y - h * 0.10f, p2x + w * 0.08f, p2y + h * 0.03f, p2x, p2y);
        routePath.cubicTo(p2x - w * 0.14f, p2y - h * 0.06f, p3x + w * 0.06f, p3y + h * 0.13f, p3x, p3y);

        // Fade-in gradient from car side to bright glowing top pin
        LinearGradient routeGradGlow = new LinearGradient(
                p0x, p0y, p3x, p3y,
                new int[]{0x001E88E5, 0x262EA8FF, 0x4238BDF8},
                new float[]{0f, 0.35f, 1f},
                Shader.TileMode.CLAMP
        );
        routeOuterGlow.setStrokeWidth(15f * density);
        routeOuterGlow.setShader(routeGradGlow);
        canvas.drawPath(routePath, routeOuterGlow);

        LinearGradient routeGradMid = new LinearGradient(
                p0x, p0y, p3x, p3y,
                new int[]{0x081565C0, 0xCC1E90FF, 0xFF38BDF8},
                new float[]{0f, 0.30f, 1f},
                Shader.TileMode.CLAMP
        );
        routeMidPaint.setStrokeWidth(6.5f * density);
        routeMidPaint.setShader(routeGradMid);
        canvas.drawPath(routePath, routeMidPaint);

        LinearGradient routeGradCore = new LinearGradient(
                p0x, p0y, p3x, p3y,
                new int[]{0x0038BDF8, 0x997DD3FC, 0xFFE0F2FE},
                new float[]{0f, 0.4f, 1f},
                Shader.TileMode.CLAMP
        );
        routeCorePaint.setStrokeWidth(2.0f * density);
        routeCorePaint.setShader(routeGradCore);
        canvas.drawPath(routePath, routeCorePaint);

        // Route stop nodes (perspective ovals along path)
        float startDotX = (p0x * 0.32f + p1x * 0.68f);
        float startDotY = (p0y * 0.32f + p1y * 0.68f);
        nodeOuterPaint.setColor(0x552275C5);
        canvas.drawOval(new RectF(startDotX - 11f * density, startDotY - 4.5f * density,
                startDotX + 11f * density, startDotY + 4.5f * density), nodeOuterPaint);
        nodeCorePaint.setColor(0xFF2EA8FF);
        canvas.drawOval(new RectF(startDotX - 7f * density, startDotY - 2.8f * density,
                startDotX + 7f * density, startDotY + 2.8f * density), nodeCorePaint);

        nodeOuterPaint.setColor(0x662B8AD9);
        canvas.drawOval(new RectF(p2x - 13f * density, p2y - 5f * density,
                p2x + 13f * density, p2y + 5f * density), nodeOuterPaint);
        nodeCorePaint.setColor(0xFF56C2FF);
        canvas.drawOval(new RectF(p2x - 8.5f * density, p2y - 3.2f * density,
                p2x + 8.5f * density, p2y + 3.2f * density), nodeCorePaint);

        // Destination teardrop pin at top node (p3)
        canvas.drawOval(new RectF(p3x - 13f * density, p3y - 5f * density,
                p3x + 13f * density, p3y + 5f * density), nodeOuterPaint);
        canvas.drawOval(new RectF(p3x - 8.5f * density, p3y - 3.2f * density,
                p3x + 8.5f * density, p3y + 3.2f * density), nodeCorePaint);

        float pinR = 8.5f * density;
        float pinCy = p3y - 16f * density;
        Path pin = new Path();
        pin.moveTo(p3x, p3y - 1f * density);
        pin.quadTo(p3x - pinR * 1.15f, pinCy + pinR * 0.6f, p3x - pinR, pinCy);
        pin.arcTo(new RectF(p3x - pinR, pinCy - pinR, p3x + pinR, pinCy + pinR), 180f, 180f, false);
        pin.quadTo(p3x + pinR * 1.15f, pinCy + pinR * 0.6f, p3x, p3y - 1f * density);
        pin.close();
        canvas.drawPath(pin, pinFillPaint);
        canvas.drawPath(pin, pinRingPaint);
        canvas.drawCircle(p3x, pinCy, 2.8f * density, nodeCorePaint);

        // Clean right-side labels (ellipsized cleanly like Suzuki Connect)
        labelPaint.setColor(hasTrip ? 0xFFC5D6EA : 0xFF8AA3BF);
        drawEllipsized(canvas, topLabel, p3x + 18f * density, pinCy + 4f * density, w - (p3x + 30f * density));

        labelPaint.setColor(hasTrip ? 0xFF9EB4CE : 0xFF728BA8);
        drawEllipsized(canvas, midLabel, p2x + 20f * density, p2y - 6f * density, w - (p2x + 32f * density));

        labelPaint.setColor(0xFF6B85A3);
        drawEllipsized(canvas, startLabel, startDotX + 18f * density, startDotY + 4f * density, w - (startDotX + 26f * density));

        // Soft ground shadow + subtle blue reflection under the Dzire ZXi+
        shadowPaint.setShader(new RadialGradient(
                cx, carBottom - 4f * density, carDrawW * 0.56f,
                new int[]{0xD0000000, 0x50000000, 0x00000000},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        ));
        canvas.save();
        canvas.scale(1f, 0.25f, cx, carBottom - 4f * density);
        canvas.drawCircle(cx, carBottom - 4f * density, carDrawW * 0.56f, shadowPaint);
        canvas.restore();

        // Draw the user's blue Maruti Suzuki Dzire ZXi+ cutout!
        if (carBitmap != null) {
            RectF dst = new RectF(cx - carDrawW / 2f, carTop, cx + carDrawW / 2f, carBottom);
            Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(carBitmap, null, dst, bmpPaint);
        }
    }

    private void drawEllipsized(Canvas canvas, String text, float x, float y, float maxWidth) {
        if (maxWidth <= 24f * density || text == null || text.isEmpty()) return;
        CharSequence clipped = TextUtils.ellipsize(text, labelPaint, maxWidth, TextUtils.TruncateAt.END);
        canvas.drawText(clipped, 0, clipped.length(), x, y, labelPaint);
    }
}
