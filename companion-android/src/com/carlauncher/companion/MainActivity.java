package com.carlauncher.companion;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Lightweight DriveLite Mobile companion app (~30 KB).
 * Opens the DriveLite Cloud Hub in Chrome Custom Tabs so Google Sign-In works
 * seamlessly without embedded WebView disallowed_useragent errors, while keeping
 * a crisp native landing screen and offline guide.
 */
public class MainActivity extends Activity {
    public static final String HUB_URL = "https://drivelite-hub-811671792267.asia-southeast1.run.app";
    private boolean autoOpened = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF070B12);
        getWindow().setNavigationBarColor(0xFF070B12);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF070B12);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        TextView badge = new TextView(this);
        badge.setText("CLOUD SYNC · GOOGLE SIGN-IN");
        badge.setTextColor(0xFF38BDF8);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(0x1E38BDF8);
        badgeBg.setCornerRadius(dp(999));
        badge.setBackground(badgeBg);
        root.addView(badge);

        TextView title = new TextView(this);
        title.setText("DriveLite Mobile");
        title.setTextColor(0xFFF8FAFC);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        tLp.topMargin = dp(18);
        root.addView(title, tLp);

        TextView sub = new TextView(this);
        sub.setText("View synced car stereo trips, interactive route maps, start & end locations, average speeds, and generate your 6-digit stereo pairing code.");
        sub.setTextColor(0xFF94A3B8);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        sub.setGravity(Gravity.CENTER);
        sub.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        sLp.topMargin = dp(10);
        root.addView(sub, sLp);

        TextView btnOpen = new TextView(this);
        btnOpen.setText("Open My Trips & Map");
        btnOpen.setTextColor(Color.WHITE);
        btnOpen.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        btnOpen.setTypeface(Typeface.DEFAULT_BOLD);
        btnOpen.setGravity(Gravity.CENTER);
        btnOpen.setPadding(dp(22), dp(15), dp(22), dp(15));
        GradientDrawable btnBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF38BDF8, 0xFF6366F1}
        );
        btnBg.setCornerRadius(dp(14));
        btnOpen.setBackground(btnBg);
        btnOpen.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openHub();
            }
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        bLp.topMargin = dp(28);
        root.addView(btnOpen, bLp);

        LinearLayout steps = new LinearLayout(this);
        steps.setOrientation(LinearLayout.VERTICAL);
        steps.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFF0F172A);
        cardBg.setStroke(dp(1), 0x2494A3B8);
        cardBg.setCornerRadius(dp(16));
        steps.setBackground(cardBg);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        cLp.topMargin = dp(22);

        TextView stepsTitle = new TextView(this);
        stepsTitle.setText("Quick Pairing Steps");
        stepsTitle.setTextColor(0xFFF8FAFC);
        stepsTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        stepsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        steps.addView(stepsTitle);

        TextView stepsBody = new TextView(this);
        stepsBody.setText("1. Tap Open My Trips & Map and sign in with Google.\n"
                + "2. Open the Pair Stereo tab to get a 6-digit code.\n"
                + "3. On your car stereo, open DriveLite ⚙ → Cloud Sync & Phone App → Enter Pairing Code.\n"
                + "4. Every trip syncs automatically whenever your stereo joins Wi-Fi!");
        stepsBody.setTextColor(0xFFCBD5E1);
        stepsBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        stepsBody.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        sbLp.topMargin = dp(8);
        steps.addView(stepsBody, sbLp);
        root.addView(steps, cLp);

        setContentView(root);

        if (!autoOpened) {
            autoOpened = true;
            root.postDelayed(new Runnable() {
                @Override
                public void run() {
                    openHub();
                }
            }, 350L);
        }
    }

    private void openHub() {
        Uri uri = Uri.parse(HUB_URL);
        try {
            // Launch as Chrome Custom Tab for seamless native-feeling Google Sign-In
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            Bundle extras = new Bundle();
            extras.putBinder("android.support.customtabs.extra.SESSION", null);
            intent.putExtras(extras);
            intent.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF0B1120);
            intent.putExtra("android.support.customtabs.extra.ENABLE_URLBAR_HIDING", true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Exception ex) {
                Toast.makeText(this, "Open in browser: " + HUB_URL, Toast.LENGTH_LONG).show();
            }
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
