package com.carlauncher.lite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Lightweight Siri / Google Assistant-style animated glowing wave visualizer for BIXY.
 * Smoothly reacts to live microphone RMS levels and stops animating when hidden/idle.
 */
public class BixyWaveView extends View {
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private float targetLevel = 0.15f;
    private float currentLevel = 0.15f;
    private float phase = 0f;
    private boolean animating = false;
    private int mode = 0; // 0=idle/standby, 1=listening, 2=speaking, 3=error

    private LinearGradient gradListen;
    private LinearGradient gradSpeak;

    public BixyWaveView(Context context) {
        super(context);
        init();
    }

    public BixyWaveView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public BixyWaveView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeJoin(Paint.Join.ROUND);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeWidth(14f);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0) return;
        gradListen = new LinearGradient(0, 0, w, 0,
                new int[]{
                        Color.parseColor("#00D4AA"),
                        Color.parseColor("#3B82F6"),
                        Color.parseColor("#8B5CF6"),
                        Color.parseColor("#00D4AA")
                },
                null, Shader.TileMode.CLAMP);
        gradSpeak = new LinearGradient(0, 0, w, 0,
                new int[]{
                        Color.parseColor("#F59E0B"),
                        Color.parseColor("#00D4AA"),
                        Color.parseColor("#3B82F6"),
                        Color.parseColor("#F59E0B")
                },
                null, Shader.TileMode.CLAMP);
    }

    public void setMode(int newMode) {
        this.mode = newMode;
        if (newMode == 1) {
            targetLevel = Math.max(targetLevel, 0.25f);
            startLoop();
        } else if (newMode == 2) {
            targetLevel = 0.55f;
            startLoop();
        } else if (newMode == 3) {
            targetLevel = 0.08f;
            stopLoop();
            invalidate();
        } else {
            targetLevel = 0.12f;
            stopLoop();
            invalidate();
        }
    }

    public void setRmsDb(float rmsDb) {
        // Typical SpeechRecognizer RMS ranges roughly from -2 dB (quiet) to 10+ dB (loud)
        float norm = (rmsDb + 2f) / 11f;
        targetLevel = Math.max(0.14f, Math.min(1.0f, norm));
        if (animating) {
            postInvalidateOnAnimation();
        }
    }

    private void startLoop() {
        if (!animating) {
            animating = true;
            postInvalidateOnAnimation();
        }
    }

    private void stopLoop() {
        animating = false;
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            stopLoop();
        } else if (mode == 1 || mode == 2) {
            startLoop();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cy = h * 0.5f;
        float maxAmp = h * 0.38f;

        if (mode == 2) {
            // Gentle pulsing speech wave
            targetLevel = 0.42f + 0.28f * (float) Math.abs(Math.sin(phase * 1.4f));
        }

        currentLevel += (targetLevel - currentLevel) * 0.22f;
        if (mode == 1) {
            // Gradually relax toward baseline between speech syllables
            targetLevel = Math.max(0.18f, targetLevel * 0.96f);
        }

        LinearGradient activeGrad = (mode == 2) ? gradSpeak : gradListen;
        wavePaint.setShader(mode == 3 ? null : activeGrad);
        glowPaint.setShader(mode == 3 ? null : activeGrad);
        if (mode == 3) {
            wavePaint.setColor(Color.parseColor("#EF4444"));
            glowPaint.setColor(Color.parseColor("#33EF4444"));
        }

        // Draw 3 layered glowing sine ribbons (Siri-style)
        float[] ampScale = {1.0f, 0.68f, 0.42f};
        float[] freq = {2.1f, 3.0f, 4.1f};
        float[] speedMul = {1.0f, -1.35f, 1.75f};
        int[] alpha = {235, 160, 110};
        float[] stroke = {5.5f, 3.8f, 2.6f};

        int step = Math.max(6, w / 48);
        for (int r = 0; r < 3; r++) {
            path.reset();
            float amp = maxAmp * currentLevel * ampScale[r];
            for (int x = 0; x <= w; x += step) {
                float normX = x / (float) w;
                // Smooth tapered edges so waves fade cleanly to zero at left/right sides
                float env = (float) Math.sin(normX * Math.PI);
                env = env * env;
                float y = cy + (float) Math.sin((normX * Math.PI * 2.0 * freq[r]) + (phase * speedMul[r])) * amp * env;
                if (x == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            if (r == 0) {
                glowPaint.setAlpha(60);
                canvas.drawPath(path, glowPaint);
            }
            wavePaint.setStrokeWidth(stroke[r]);
            wavePaint.setAlpha(alpha[r]);
            canvas.drawPath(path, wavePaint);
        }

        if (animating && getVisibility() == VISIBLE) {
            phase += 0.14f;
            postInvalidateOnAnimation();
        }
    }
}
