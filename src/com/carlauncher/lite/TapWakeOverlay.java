package com.carlauncher.lite;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Lightweight system-wide pitch-black "1-Tap Wake" standby overlay.
 * Keeps the touch digitizer alive at minimum brightness (0.01f) with a subtle dim clock
 * so a single tap anywhere on the screen instantly wakes the display while driving —
 * without needing to reach for the Power or Volume buttons.
 *
 * Pressing Power a second time while this overlay is visible allows true hardware sleep.
 */
public final class TapWakeOverlay {
    private static final long CLOCK_TICK_MS = 15_000L;
    private static final long HINT_HIDE_MS = 3_500L;
    private static final long STANDBY_REENTRY_GUARD_MS = 1_200L;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static WindowManager windowManager;
    private static FrameLayout overlayView;
    private static TextView tvClock;
    private static TextView tvDate;
    private static TextView tvHint;
    private static LinearLayout contentBox;
    private static volatile boolean showing = false;
    private static volatile long enteredAtMs = 0L;
    private static int burnInStep = 0;

    private static final Runnable clockTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!showing) return;
            updateClockText();
            shiftForBurnIn();
            mainHandler.postDelayed(this, CLOCK_TICK_MS);
        }
    };

    private static final Runnable hideHintRunnable = new Runnable() {
        @Override
        public void run() {
            if (showing && tvHint != null) {
                tvHint.animate().alpha(0f).setDuration(600L).start();
            }
        }
    };

    private TapWakeOverlay() {}

    public static boolean isShowing() {
        return showing;
    }

    public static long getEnteredAtMs() {
        return enteredAtMs;
    }

    public static boolean canBypassToRealSleep(long nowMs) {
        return showing && (nowMs - enteredAtMs) > STANDBY_REENTRY_GUARD_MS;
    }

    public static boolean canDrawOverlays(Context context) {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return Settings.canDrawOverlays(context);
        } catch (Exception e) {
            return false;
        }
    }

    public static void show(final Context context) {
        final Context app = context.getApplicationContext();
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                showOnMain(app);
            }
        });
    }

    public static void hideAndWake(final Context context) {
        final Context app = context.getApplicationContext();
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                hideOnMain(app, true);
            }
        });
    }

    public static void hideSilently(final Context context) {
        final Context app = context.getApplicationContext();
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                hideOnMain(app, false);
            }
        });
    }

    @SuppressWarnings("deprecation")
    public static void pulseWakeScreen(Context context, boolean bright) {
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            int flags = (bright ? PowerManager.SCREEN_BRIGHT_WAKE_LOCK : PowerManager.SCREEN_DIM_WAKE_LOCK)
                    | PowerManager.ACQUIRE_CAUSES_WAKEUP
                    | PowerManager.ON_AFTER_RELEASE;
            PowerManager.WakeLock wl = pm.newWakeLock(flags, "drivelite:tap_wake");
            wl.setReferenceCounted(false);
            wl.acquire(1_800L);
        } catch (Exception ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private static void showOnMain(final Context app) {
        if (showing) {
            pulseWakeScreen(app, false);
            return;
        }
        if (!canDrawOverlays(app)) {
            return;
        }

        try {
            windowManager = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            if (windowManager == null) return;

            FrameLayout root = new FrameLayout(app);
            root.setBackgroundColor(Color.BLACK);
            root.setKeepScreenOn(true);
            root.setClickable(true);
            root.setFocusable(false);
            if (Build.VERSION.SDK_INT >= 16) {
                root.setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                );
            }

            LinearLayout box = new LinearLayout(app);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
            );
            root.addView(box, boxLp);

            TextView clock = new TextView(app);
            clock.setTextColor(0xFF94A3B8);
            clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 84f);
            clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            clock.setIncludeFontPadding(false);
            box.addView(clock);

            TextView date = new TextView(app);
            date.setTextColor(0xFF475569);
            date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            date.setGravity(Gravity.CENTER);
            box.addView(date);

            TextView hint = new TextView(app);
            hint.setText("Tap anywhere to wake · Press Power again to sleep");
            hint.setTextColor(0xFF64748B);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL
            );
            hintLp.topMargin = dp(app, 22);
            root.addView(hint, hintLp);

            // Wake immediately on ACTION_DOWN (fastest single-tap response while driving)
            root.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        hideOnMain(app, true);
                        return true;
                    }
                    return false;
                }
            });

            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON;

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    flags,
                    PixelFormat.OPAQUE
            );
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.screenBrightness = 0.01f;

            overlayView = root;
            contentBox = box;
            tvClock = clock;
            tvDate = date;
            tvHint = hint;

            updateClockText();
            windowManager.addView(overlayView, lp);
            showing = true;
            enteredAtMs = System.currentTimeMillis();

            // Flip panel back ON at min brightness so touch digitizer remains responsive
            pulseWakeScreen(app, false);

            mainHandler.removeCallbacks(clockTickRunnable);
            mainHandler.postDelayed(clockTickRunnable, CLOCK_TICK_MS);
            mainHandler.removeCallbacks(hideHintRunnable);
            mainHandler.postDelayed(hideHintRunnable, HINT_HIDE_MS);
        } catch (Exception ignored) {
            showing = false;
            overlayView = null;
        }
    }

    private static void hideOnMain(Context app, boolean wakeBright) {
        mainHandler.removeCallbacks(clockTickRunnable);
        mainHandler.removeCallbacks(hideHintRunnable);
        View view = overlayView;
        overlayView = null;
        contentBox = null;
        tvClock = null;
        tvDate = null;
        tvHint = null;
        showing = false;

        if (view != null && windowManager != null) {
            try {
                windowManager.removeView(view);
            } catch (Exception ignored) {
            }
        }
        if (wakeBright) {
            pulseWakeScreen(app, true);
        }
    }

    private static void updateClockText() {
        if (tvClock == null || tvDate == null) return;
        try {
            Date now = new Date();
            boolean is24 = DateFormat.is24HourFormat(tvClock.getContext());
            SimpleDateFormat tf = new SimpleDateFormat(is24 ? "HH:mm" : "h:mm a", Locale.getDefault());
            SimpleDateFormat df = new SimpleDateFormat("EEE, d MMM", Locale.getDefault());
            tvClock.setText(tf.format(now));
            tvDate.setText(df.format(now));
        } catch (Exception ignored) {
        }
    }

    private static void shiftForBurnIn() {
        if (contentBox == null) return;
        burnInStep = (burnInStep + 1) % 8;
        Context ctx = contentBox.getContext();
        float dx = ((burnInStep % 3) - 1) * dp(ctx, 10);
        float dy = ((burnInStep / 3) - 1) * dp(ctx, 8);
        contentBox.animate().translationX(dx).translationY(dy).setDuration(800L).start();
    }

    private static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }
}
