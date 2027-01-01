package com.carlauncher.companion;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Material 3 Dark design system helper factory (cards, tonal pills, ripples, typography).
 */
public final class M3 {
    public static final int BG = 0xFF040B15;
    public static final int SURFACE = 0xFF06101E;
    public static final int CARD = 0xFF09182B;
    public static final int CARD_HIGH = 0xFF0F243D;
    public static final int OUTLINE = 0xFF2A4668;
    public static final int PRIMARY = 0xFF2EA8FF;
    public static final int PRIMARY_CONT = 0xFF102B4A;
    public static final int SECONDARY = 0xFF38BDF8;
    public static final int TEXT = 0xFFF8FAFC;
    public static final int MUTED = 0xFF8DA4BE;
    public static final int SUBTLE = 0xFF56708E;
    public static final int SUCCESS = 0xFF22E58B;
    public static final int SUCCESS_CONT = 0xFF0D3326;
    public static final int WARNING = 0xFFFBBF24;
    public static final int ERROR = 0xFFFF5A5F;
    public static final int ERROR_CONT = 0xFF3B161A;

    private M3() {}

    public static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static Drawable cardBg(Context ctx, int fill, int stroke, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) gd.setStroke(dp(ctx, 1), stroke);
        return gd;
    }

    public static Drawable rippleCard(Context ctx, int fill, int stroke, float radiusDp) {
        Drawable content = cardBg(ctx, fill, stroke, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(0x28FFFFFF), content, content);
    }

    public static Drawable gradientPill(Context ctx, int c1, int c2, float radiusDp) {
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{c1, c2});
        gd.setCornerRadius(dp(ctx, radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), gd, gd);
    }

    public static Drawable pillBg(Context ctx, int fill, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        return gd;
    }

    public static Drawable topSheetBg(Context ctx, int fill, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        float r = dp(ctx, radiusDp);
        gd.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        return gd;
    }

    public static Drawable circleRipple(Context ctx, int fill, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fill);
        if (stroke != 0) gd.setStroke(dp(ctx, 1), stroke);
        return new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), gd, gd);
    }

    public static TextView label(Context ctx, String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return tv;
    }

    public static TextView pillChip(Context ctx, String text, int fg, int bg) {
        TextView tv = label(ctx, text, 10.5f, fg, true);
        tv.setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4));
        tv.setBackground(pillBg(ctx, bg, 999f));
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    public static TextView primaryButton(Context ctx, String text) {
        TextView btn = label(ctx, text, 15f, Color.WHITE, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(ctx, 20), dp(ctx, 14), dp(ctx, 20), dp(ctx, 14));
        btn.setBackground(gradientPill(ctx, 0xFF38BDF8, 0xFF6366F1, 999f));
        btn.setClickable(true);
        btn.setFocusable(true);
        return btn;
    }

    public static TextView tonalButton(Context ctx, String text, int fg, int bg) {
        TextView btn = label(ctx, text, 14f, fg, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12));
        btn.setBackground(rippleCard(ctx, bg, 0, 999f));
        btn.setClickable(true);
        btn.setFocusable(true);
        return btn;
    }

    public static ImageView icon(Context ctx, int resId, int tint, float sizeDp) {
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(resId);
        iv.setColorFilter(tint);
        int px = dp(ctx, sizeDp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        return iv;
    }
}
