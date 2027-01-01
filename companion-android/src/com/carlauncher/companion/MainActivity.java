package com.carlauncher.companion;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * DriveLite Mobile v3.0.0 — 100% Native Android Companion App
 * Suzuki Connect-inspired dark midnight UI featuring:
 *  - User's Maruti Suzuki Dzire ZXi+ rear photo on perspective highway + glowing route
 *  - Classic 6-digit Odometer reading (two-way sync with stereo + auto-increment from trips)
 *  - Fuel level / range intentionally dismissed per user preference
 *  - Circular Avg Speed dial gauge with radial ticks
 *  - Interactive dark OpenStreetMap Trip Details, 6-digit stereo pairing & saved places
 */
public class MainActivity extends Activity {
    private static final int TAB_HOME = 0;
    private static final int TAB_TRIPS = 1;
    private static final int TAB_GARAGE = 2;
    private static final int TAB_SETTINGS = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Models.Dashboard dashboard = new Models.Dashboard();
    private int activeTab = TAB_HOME;
    private String activeFilter = "all";
    private String searchQuery = "";
    private boolean isRefreshing = false;
    private String lastSyncSubtitle = "Checking sync...";
    private int lastSyncColor = 0xFF22E58B;

    private String currentPairCode = "";
    private long pairCodeExpiresMs = 0L;
    private TextView tvPairCode;
    private TextView tvPairTimer;
    private ProgressBar pbPairTimer;

    private FrameLayout rootFrame;
    private LinearLayout mainScaffold;
    private FrameLayout contentHost;
    private ImageView[] navIcons = new ImageView[4];
    private View[] navDots = new View[4];

    private final Runnable pairCountdownRunnable = new Runnable() {
        @Override
        public void run() {
            if (currentPairCode.isEmpty() || tvPairTimer == null || pbPairTimer == null) return;
            long rem = pairCodeExpiresMs - System.currentTimeMillis();
            if (rem <= 0) {
                tvPairTimer.setText("Expired — tap Generate for a new code");
                pbPairTimer.setProgress(0);
                return;
            }
            long secs = rem / 1000L;
            tvPairTimer.setText(String.format(Locale.US, "Valid for %d:%02d", secs / 60, secs % 60));
            pbPairTimer.setProgress((int) Math.min(100, Math.round((rem * 100.0) / (10 * 60 * 1000.0))));
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF030A14);
        getWindow().setNavigationBarColor(0xFF040C17);

        rootFrame = new FrameLayout(this);
        rootFrame.setBackground(midnightBg());
        setContentView(rootFrame);

        handleAuthDeepLink(getIntent());

        if (MobileStore.get(this).isSignedIn()) {
            Models.Dashboard cached = MobileStore.get(this).loadCachedDashboard();
            if (cached != null) dashboard = cached;
            updateSyncStatusLabel(false, null);
            showMainApp();
            refreshDashboard(false);
        } else {
            showWelcomeScreen();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAuthDeepLink(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (MobileStore.get(this).isSignedIn() && mainScaffold != null && mainScaffold.getParent() != null) {
            refreshDashboard(false);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(pairCountdownRunnable);
    }

    private GradientDrawable midnightBg() {
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF030912, 0xFF071324, 0xFF050F1E, 0xFF030A14}
        );
    }

    private void handleAuthDeepLink(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri data = intent.getData();
        if (!"drivelitemobile".equals(data.getScheme()) || !"auth".equals(data.getHost())) return;
        String code = data.getQueryParameter("code");
        if (code != null && !code.isEmpty()) {
            completeAuthCode(code);
        }
    }

    private void completeAuthCode(String code) {
        Toast.makeText(this, "Finishing sign-in...", Toast.LENGTH_SHORT).show();
        ApiClient.exchangeAuthCode(this, code, new ApiClient.Callback<JSONObject>() {
            @Override
            public void onSuccess(JSONObject res) {
                Toast.makeText(MainActivity.this, "Welcome to DriveLite connect!", Toast.LENGTH_SHORT).show();
                showMainApp();
                refreshDashboard(true);
            }

            @Override
            public void onError(int code, String msg) {
                new AlertDialog.Builder(MainActivity.this, R.style.M3DialogTheme)
                        .setTitle("Sign-In Failed")
                        .setMessage(msg)
                        .setPositiveButton("OK", null)
                        .show();
            }
        });
    }

    // =========================================================================
    // WELCOME / SIGN-IN SCREEN
    // =========================================================================

    private void showWelcomeScreen() {
        handler.removeCallbacks(pairCountdownRunnable);
        rootFrame.removeAllViews();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(midnightBg());

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.setPadding(M3.dp(this, 24), M3.dp(this, 44), M3.dp(this, 24), M3.dp(this, 32));
        scroll.addView(wrap);

        wrap.addView(buildBrandLockup("Your Car · Connected", M3.PRIMARY));

        ImageView carHero = new ImageView(this);
        carHero.setImageResource(R.drawable.car_dzire);
        carHero.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                M3.dp(this, 230), M3.dp(this, 210));
        cLp.topMargin = M3.dp(this, 22);
        wrap.addView(carHero, cLp);

        TextView headline = M3.label(this, "Every drive,\nodometer & route synced.", 26f, M3.TEXT, true);
        headline.setGravity(Gravity.CENTER);
        headline.setLineSpacing(M3.dp(this, 3), 1f);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = M3.dp(this, 10);
        wrap.addView(headline, hLp);

        TextView sub = M3.label(this,
                "Track live odometer updates, average speeds, start & end locations, and interactive maps synced automatically from your car stereo.",
                13.5f, M3.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setLineSpacing(M3.dp(this, 3), 1f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = M3.dp(this, 10);
        wrap.addView(sub, sLp);

        TextView btnGoogle = M3.primaryButton(this, "Continue with Google");
        btnGoogle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openGoogleAuthHandoff(); }
        });
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gLp.topMargin = M3.dp(this, 26);
        wrap.addView(btnGoogle, gLp);

        TextView btnCode = M3.tonalButton(this, "Enter 6-Digit Sign-In Code", M3.TEXT, M3.CARD_HIGH);
        btnCode.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptAuthCode(); }
        });
        LinearLayout.LayoutParams cdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cdLp.topMargin = M3.dp(this, 10);
        wrap.addView(btnCode, cdLp);

        LinearLayout feats = new LinearLayout(this);
        feats.setOrientation(LinearLayout.VERTICAL);
        feats.setBackground(M3.cardBg(this, 0xCC09182B, M3.OUTLINE, 18f));
        feats.setPadding(M3.dp(this, 16), M3.dp(this, 14), M3.dp(this, 16), M3.dp(this, 14));
        feats.addView(M3.label(this, "✓  Classic 6-digit odometer synced with stereo", 13f, M3.TEXT, false));
        TextView f2 = M3.label(this, "✓  Auto-updates total km after every trip", 13f, M3.TEXT, false);
        f2.setPadding(0, M3.dp(this, 6), 0, 0);
        feats.addView(f2);
        TextView f3 = M3.label(this, "✓  Interactive dark OpenStreetMap route view", 13f, M3.TEXT, false);
        f3.setPadding(0, M3.dp(this, 6), 0, 0);
        feats.addView(f3);
        LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flLp.topMargin = M3.dp(this, 22);
        wrap.addView(feats, flLp);

        rootFrame.addView(scroll);
    }

    private LinearLayout buildBrandLockup(String subtitleText, int subtitleColor) {
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView topWord = M3.label(this, "DRIVELITE", 10.5f, 0xFFD9E6F5, true);
        topWord.setLetterSpacing(0.22f);
        topWord.setIncludeFontPadding(false);
        center.addView(topWord);

        TextView botWord = M3.label(this, "connect", 21.5f, Color.WHITE, true);
        botWord.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        botWord.setIncludeFontPadding(false);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = -M3.dp(this, 3);
        center.addView(botWord, bLp);

        if (subtitleText != null && !subtitleText.isEmpty()) {
            TextView sub = M3.label(this, subtitleText, 12f, subtitleColor, false);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.topMargin = M3.dp(this, 2);
            center.addView(sub, sLp);
        }
        return center;
    }

    private void openGoogleAuthHandoff() {
        Uri uri = Uri.parse(ApiClient.MOBILE_AUTH_URL);
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            Bundle extras = new Bundle();
            extras.putBinder("android.support.customtabs.extra.SESSION", null);
            intent.putExtras(extras);
            intent.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", M3.BG);
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Exception ex) {
                Toast.makeText(this, "Open in browser: " + ApiClient.MOBILE_AUTH_URL, Toast.LENGTH_LONG).show();
            }
        }
    }

    private void promptAuthCode() {
        final EditText input = new EditText(this);
        input.setHint("6-digit code");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setGravity(Gravity.CENTER);
        input.setTextSize(22f);
        input.setTextColor(M3.TEXT);
        input.setHintTextColor(M3.SUBTLE);
        input.setPadding(M3.dp(this, 16), M3.dp(this, 16), M3.dp(this, 16), M3.dp(this, 16));
        new AlertDialog.Builder(this, R.style.M3DialogTheme)
                .setTitle("Enter Sign-In Code")
                .setMessage("Paste the 6-digit code shown after signing in with Google:")
                .setView(input)
                .setPositiveButton("Continue", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        completeAuthCode(input.getText().toString().trim());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // =========================================================================
    // MAIN SHELL (Content Host + Sleek Dark Bottom Navigation Bar)
    // =========================================================================

    private void showMainApp() {
        rootFrame.removeAllViews();

        mainScaffold = new LinearLayout(this);
        mainScaffold.setOrientation(LinearLayout.VERTICAL);
        mainScaffold.setBackground(midnightBg());

        contentHost = new FrameLayout(this);
        mainScaffold.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Thin hairline divider above bottom bar
        View navLine = new View(this);
        navLine.setBackgroundColor(0xFF13263D);
        mainScaffold.addView(navLine, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 1)));

        // Minimal Suzuki Connect bottom icon bar (4 icons)
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(0xFF040C17);
        navBar.setPadding(M3.dp(this, 6), M3.dp(this, 11), M3.dp(this, 6), M3.dp(this, 13));
        navBar.addView(buildNavItem(TAB_HOME, R.drawable.ic_nav_home));
        navBar.addView(buildNavItem(TAB_TRIPS, R.drawable.ic_nav_trips));
        navBar.addView(buildNavItem(TAB_GARAGE, R.drawable.ic_nav_garage));
        navBar.addView(buildNavItem(TAB_SETTINGS, R.drawable.ic_settings));
        mainScaffold.addView(navBar);

        rootFrame.addView(mainScaffold);
        switchTab(activeTab);
    }

    private View buildNavItem(final int tabIdx, int iconRes) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setClickable(true);
        item.setFocusable(true);
        item.setPadding(0, M3.dp(this, 2), 0, M3.dp(this, 2));
        item.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(tabIdx); }
        });

        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(M3.dp(this, 24), M3.dp(this, 24));
        item.addView(iv, ivLp);

        View dot = new View(this);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(M3.PRIMARY);
        dot.setBackground(dg);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(M3.dp(this, 4), M3.dp(this, 4));
        dLp.topMargin = M3.dp(this, 4);
        item.addView(dot, dLp);

        navIcons[tabIdx] = iv;
        navDots[tabIdx] = dot;

        FrameLayout wrap = new FrameLayout(this);
        wrap.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wrap.addView(item, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    private void switchTab(int tab) {
        activeTab = tab;
        for (int i = 0; i < 4; i++) {
            boolean sel = (i == tab);
            navIcons[i].setColorFilter(sel ? M3.PRIMARY : 0xFFB8C9DC);
            navDots[i].setVisibility(sel ? View.VISIBLE : View.INVISIBLE);
        }
        renderActiveTab();
    }

    private void renderActiveTab() {
        if (contentHost == null) return;
        contentHost.removeAllViews();
        if (activeTab == TAB_HOME) {
            contentHost.addView(buildConnectHomeView());
        } else if (activeTab == TAB_TRIPS) {
            contentHost.addView(buildTripsView());
        } else if (activeTab == TAB_GARAGE) {
            contentHost.addView(buildGarageView());
        } else {
            contentHost.addView(buildSettingsView());
        }
    }

    private void updateSyncStatusLabel(boolean offlineError, String customErr) {
        if (isRefreshing) {
            lastSyncSubtitle = "Syncing from Cloud...";
            lastSyncColor = M3.PRIMARY;
            return;
        }
        if (offlineError) {
            lastSyncSubtitle = customErr != null ? customErr : "Connectivity Lost";
            lastSyncColor = M3.ERROR;
            return;
        }
        if (dashboard.devices.isEmpty()) {
            lastSyncSubtitle = "Stereo Not Paired";
            lastSyncColor = M3.ERROR;
            return;
        }
        long last = 0L;
        for (Models.StereoDevice d : dashboard.devices) {
            if (d.lastSyncMs > last) last = d.lastSyncMs;
        }
        if (last > 0L) {
            long mins = Math.max(0L, (System.currentTimeMillis() - last) / 60_000L);
            if (mins < 2) lastSyncSubtitle = "Connected · Synced just now";
            else if (mins < 60) lastSyncSubtitle = "Connected · Synced " + mins + "m ago";
            else {
                SimpleDateFormat tf = new SimpleDateFormat("hh:mm a", Locale.getDefault());
                lastSyncSubtitle = "Synced · " + tf.format(new Date(last));
            }
            lastSyncColor = M3.SUCCESS;
        } else {
            lastSyncSubtitle = "Stereo Paired · Waiting for Wi-Fi";
            lastSyncColor = M3.WARNING;
        }
    }

    private void refreshDashboard(final boolean showToast) {
        if (isRefreshing || !MobileStore.get(this).isSignedIn()) return;
        isRefreshing = true;
        updateSyncStatusLabel(false, null);
        if (activeTab == TAB_HOME) renderActiveTab();

        ApiClient.fetchDashboard(this, new ApiClient.Callback<Models.Dashboard>() {
            @Override
            public void onSuccess(Models.Dashboard result) {
                isRefreshing = false;
                dashboard = result;
                updateSyncStatusLabel(false, null);
                renderActiveTab();
                if (showToast) {
                    Toast.makeText(MainActivity.this, "Synced · " + result.trips.size() + " trips", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(int code, String msg) {
                isRefreshing = false;
                if (code == 401) {
                    MobileStore.get(MainActivity.this).clearSession();
                    Toast.makeText(MainActivity.this, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show();
                    showWelcomeScreen();
                    return;
                }
                updateSyncStatusLabel(true, "Connectivity Lost");
                renderActiveTab();
                if (showToast) {
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    // =========================================================================
    // TAB 1: SUZUKI CONNECT-STYLE HOME (NO FUEL · 6-DIGIT ODO · DZIRE HERO)
    // =========================================================================

    private View buildConnectHomeView() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 1) Top Header Bar: Avatar left | DRIVELITE connect + status center | Gear right
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(M3.dp(this, 18), M3.dp(this, 14), M3.dp(this, 18), M3.dp(this, 10));

        TextView avatar = M3.label(this, getInitials(MobileStore.get(this).getDisplayName()), 14f, 0xFF0A1B30, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(M3.circleRipple(this, 0xFFD9E3EF, 0));
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(TAB_SETTINGS); }
        });
        header.addView(avatar, new LinearLayout.LayoutParams(M3.dp(this, 36), M3.dp(this, 36)));

        LinearLayout brandWrap = buildBrandLockup(lastSyncSubtitle, lastSyncColor);
        header.addView(brandWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_settings);
        gear.setColorFilter(Color.WHITE);
        int gp = M3.dp(this, 6);
        gear.setPadding(gp, gp, gp, gp);
        gear.setBackground(M3.circleRipple(this, 0x00000000, 0));
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(TAB_SETTINGS); }
        });
        header.addView(gear, new LinearLayout.LayoutParams(M3.dp(this, 36), M3.dp(this, 36)));
        root.addView(header);

        // Compute Today & Avg Speed metrics from real synced trips
        String todayStr = todayYmd();
        double todayMeters = 0.0, todayAvgSum = 0.0;
        float todayMax = 0f;
        int todayCount = 0;
        for (Models.Trip t : dashboard.trips) {
            if (todayStr.equals(t.date)) {
                todayMeters += t.meters;
                todayAvgSum += t.avgKmh;
                if (t.maxKmh > todayMax) todayMax = (float) t.maxKmh;
                todayCount++;
            }
        }
        Models.Trip latestTrip = dashboard.trips.isEmpty() ? null : dashboard.trips.get(0);
        double gaugeAvgSpeed = todayCount > 0
                ? (todayAvgSum / todayCount)
                : (latestTrip != null ? latestTrip.avgKmh : 0.0);
        String gaugeLabel = todayCount > 0 ? "Avg Speed" : (latestTrip != null ? "Last Avg" : "Avg Speed");
        double odometerKm = dashboard.effectiveOdometerKm();

        // 2) Top Outlined Status Card (NO Fuel level/Range! Today | Odometer | 4 green status icons)
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackground(M3.cardBg(this, 0x55081526, 0xFF536C89, 20f));
        statusCard.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 18), M3.dp(this, 14));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.setMargins(M3.dp(this, 16), M3.dp(this, 8), M3.dp(this, 16), 0);

        LinearLayout topMetrics = new LinearLayout(this);
        topMetrics.setOrientation(LinearLayout.HORIZONTAL);
        topMetrics.setGravity(Gravity.CENTER_VERTICAL);

        // Left side: Today's Drive (replaces dismissed Fuel/Range)
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setClickable(true);
        leftCol.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(TAB_TRIPS); }
        });
        leftCol.addView(M3.label(this, "Today", 13.5f, 0xFF8AA1BA, false));
        LinearLayout todayValRow = new LinearLayout(this);
        todayValRow.setOrientation(LinearLayout.HORIZONTAL);
        todayValRow.setGravity(Gravity.BOTTOM);
        todayValRow.setPadding(0, M3.dp(this, 6), 0, 0);
        TextView tvTodayNum = M3.label(this, String.format(Locale.US, "%.1f", todayMeters / 1000.0), 23f, Color.WHITE, false);
        tvTodayNum.setIncludeFontPadding(false);
        todayValRow.addView(tvTodayNum);
        TextView tvTodayUnit = M3.label(this, " km", 13.5f, 0xFF8AA1BA, false);
        tvTodayUnit.setPadding(0, 0, 0, M3.dp(this, 2));
        todayValRow.addView(tvTodayUnit);
        leftCol.addView(todayValRow);
        TextView tvTodayMeta = M3.label(this,
                todayCount + (todayCount == 1 ? " trip" : " trips")
                        + (todayMax > 1 ? " · Max " + Math.round(todayMax) : ""),
                10.5f, 0xFF6982A0, false);
        tvTodayMeta.setPadding(0, M3.dp(this, 3), 0, 0);
        leftCol.addView(tvTodayMeta);
        topMetrics.addView(leftCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Thin vertical divider matching reference card
        View vDiv = new View(this);
        vDiv.setBackgroundColor(0xFF4C6480);
        LinearLayout.LayoutParams vdLp = new LinearLayout.LayoutParams(M3.dp(this, 1), M3.dp(this, 50));
        vdLp.setMargins(M3.dp(this, 10), 0, M3.dp(this, 14), 0);
        topMetrics.addView(vDiv, vdLp);

        // Right side: Classic 6-digit Odometer (tappable to set reading!)
        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setClickable(true);
        rightCol.setFocusable(true);
        rightCol.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSetOdometerDialog(); }
        });

        LinearLayout odoLabelRow = new LinearLayout(this);
        odoLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        odoLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        odoLabelRow.addView(M3.label(this, "Odometer", 13.5f, 0xFF8AA1BA, false));
        ImageView editIco = M3.icon(this, R.drawable.ic_edit, 0xFF567494, 12.5f);
        LinearLayout.LayoutParams eiLp = (LinearLayout.LayoutParams) editIco.getLayoutParams();
        eiLp.leftMargin = M3.dp(this, 6);
        odoLabelRow.addView(editIco);
        rightCol.addView(odoLabelRow);

        LinearLayout odoValRow = new LinearLayout(this);
        odoValRow.setOrientation(LinearLayout.HORIZONTAL);
        odoValRow.setGravity(Gravity.BOTTOM);
        odoValRow.setPadding(0, M3.dp(this, 6), 0, 0);

        TextView tvOdoDigits = new TextView(this);
        tvOdoDigits.setText(formatStyledOdometer(odometerKm));
        tvOdoDigits.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f);
        tvOdoDigits.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvOdoDigits.setLetterSpacing(0.05f);
        tvOdoDigits.setIncludeFontPadding(false);
        odoValRow.addView(tvOdoDigits);

        TextView tvOdoUnit = M3.label(this, " km", 13.5f, 0xFF8AA1BA, false);
        tvOdoUnit.setPadding(0, 0, 0, M3.dp(this, 2));
        odoValRow.addView(tvOdoUnit);
        rightCol.addView(odoValRow);

        TextView tvOdoHint = M3.label(this,
                dashboard.odometer != null && dashboard.odometer.setAtMs > 0L
                        ? "Auto-updates from trips · Tap to edit"
                        : "Tap to set dashboard reading",
                10.5f, 0xFF6982A0, false);
        tvOdoHint.setPadding(0, M3.dp(this, 3), 0, 0);
        rightCol.addView(tvOdoHint);
        topMetrics.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.18f));
        statusCard.addView(topMetrics);

        // Bottom Green Status Icons Row (matches Suzuki Connect emerald icon row)
        LinearLayout iconRow = new LinearLayout(this);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        iconRow.setGravity(Gravity.CENTER);
        iconRow.setPadding(M3.dp(this, 8), M3.dp(this, 18), M3.dp(this, 8), M3.dp(this, 4));
        boolean paired = !dashboard.devices.isEmpty();
        boolean hasTrips = !dashboard.trips.isEmpty();
        boolean syncedOk = (lastSyncColor == M3.SUCCESS);

        iconRow.addView(buildStatusIcon(R.drawable.ic_stat_cloud, syncedOk || hasTrips));
        iconRow.addView(buildStatusIcon(R.drawable.ic_stat_stereo, paired));
        iconRow.addView(buildStatusIcon(R.drawable.ic_stat_gps, hasTrips));
        iconRow.addView(buildStatusIcon(R.drawable.ic_stat_car, true));
        statusCard.addView(iconRow);
        root.addView(statusCard, scLp);

        // 3) Centered Avg Speed Dial Gauge + Left Floating Quick Action Button
        FrameLayout gaugeSection = new FrameLayout(this);
        LinearLayout.LayoutParams gsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 152));
        gsLp.topMargin = M3.dp(this, 10);

        AvgSpeedGaugeView gauge = new AvgSpeedGaugeView(this);
        gauge.setAvgSpeed(gaugeAvgSpeed, "km/h", gaugeLabel);
        FrameLayout.LayoutParams gLp = new FrameLayout.LayoutParams(
                M3.dp(this, 146), M3.dp(this, 146), Gravity.CENTER);
        gaugeSection.addView(gauge, gLp);

        // Floating circular button on left (matching reference photo!) -> Sync / Refresh
        FrameLayout fabWrap = new FrameLayout(this);
        FrameLayout.LayoutParams fwLp = new FrameLayout.LayoutParams(
                M3.dp(this, 50), M3.dp(this, 50), Gravity.START | Gravity.CENTER_VERTICAL);
        fwLp.leftMargin = M3.dp(this, 18);
        fwLp.bottomMargin = M3.dp(this, 10);

        ImageView fabSync = new ImageView(this);
        fabSync.setImageResource(R.drawable.ic_refresh);
        fabSync.setColorFilter(Color.WHITE);
        int fp = M3.dp(this, 13);
        fabSync.setPadding(fp, fp, fp, fp);
        GradientDrawable fabBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF143C6B, 0xFF0A213D}
        );
        fabBg.setShape(GradientDrawable.OVAL);
        fabBg.setStroke(M3.dp(this, 1), 0xFF2863A3);
        fabSync.setBackground(fabBg);
        fabSync.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { refreshDashboard(true); }
        });
        fabWrap.addView(fabSync, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Tiny emerald status dot on top-right of the floating action button
        View statusDot = new View(this);
        GradientDrawable sdBg = new GradientDrawable();
        sdBg.setShape(GradientDrawable.OVAL);
        sdBg.setColor(syncedOk ? M3.SUCCESS : (paired ? M3.WARNING : M3.ERROR));
        sdBg.setStroke(M3.dp(this, 1), 0xFF040B15);
        statusDot.setBackground(sdBg);
        FrameLayout.LayoutParams sdotLp = new FrameLayout.LayoutParams(
                M3.dp(this, 10), M3.dp(this, 10), Gravity.TOP | Gravity.END);
        sdotLp.setMargins(0, M3.dp(this, 2), M3.dp(this, 2), 0);
        fabWrap.addView(statusDot, sdotLp);

        gaugeSection.addView(fabWrap, fwLp);
        root.addView(gaugeSection, gsLp);

        // 4) Bottom Hero Perspective Road + Glowing Blue Route + User's Dzire ZXi+ Photo
        ConnectHeroRoadView heroRoad = new ConnectHeroRoadView(this);
        heroRoad.setLatestTrip(latestTrip);
        final Models.Trip latestRef = latestTrip;
        heroRoad.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (latestRef != null) {
                    Intent i = new Intent(MainActivity.this, TripDetailActivity.class);
                    i.putExtra(TripDetailActivity.EXTRA_TRIP_JSON, latestRef.toJson().toString());
                    startActivity(i);
                } else {
                    switchTab(TAB_GARAGE);
                }
            }
        });
        LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        heroRoad.setMinimumHeight(M3.dp(this, 280));
        root.addView(heroRoad, hrLp);

        return scroll;
    }

    private View buildStatusIcon(int resId, boolean active) {
        FrameLayout f = new FrameLayout(this);
        f.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView iv = new ImageView(this);
        iv.setImageResource(resId);
        iv.setColorFilter(active ? M3.SUCCESS : 0xFF425A75);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(M3.dp(this, 24), M3.dp(this, 24), Gravity.CENTER);
        f.addView(iv, lp);
        return f;
    }

    /**
     * Formats odometer like Suzuki Connect: "000823" with dim leading zeros and crisp bright digits.
     */
    private SpannableString formatStyledOdometer(double km) {
        long whole = Math.max(0L, Math.round(km));
        String full = String.format(Locale.US, "%06d", whole);
        int firstNonZero = full.length() - 1;
        for (int i = 0; i < full.length(); i++) {
            if (full.charAt(i) != '0') {
                firstNonZero = i;
                break;
            }
        }
        SpannableString ss = new SpannableString(full);
        if (firstNonZero > 0) {
            ss.setSpan(new ForegroundColorSpan(0xFF3E556F), 0, firstNonZero, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        ss.setSpan(new ForegroundColorSpan(0xFFF8FAFC), firstNonZero, full.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    // =========================================================================
    // SET ODOMETER DIALOG (Syncs to Cloud Hub -> Stereo)
    // =========================================================================

    private void showSetOdometerDialog() {
        final EditText input = new EditText(this);
        input.setHint("e.g. 823 or 12450");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        double cur = dashboard.effectiveOdometerKm();
        if (cur > 0.0) {
            input.setText(String.valueOf(Math.round(cur)));
            input.setSelection(input.getText().length());
        }
        input.setTextColor(M3.TEXT);
        input.setHintTextColor(M3.SUBTLE);
        input.setGravity(Gravity.CENTER);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        input.setPadding(M3.dp(this, 16), M3.dp(this, 16), M3.dp(this, 16), M3.dp(this, 16));

        new AlertDialog.Builder(this, R.style.M3DialogTheme)
                .setTitle("Update Odometer Reading (km)")
                .setMessage("Enter your car's current dashboard odometer reading. Future trips synced from your car stereo automatically add onto this reading.")
                .setView(input)
                .setPositiveButton("Save & Sync", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String raw = input.getText().toString().trim().replace(",", "");
                        try {
                            final double val = Double.parseDouble(raw);
                            if (val < 0 || val > 9_999_999) {
                                Toast.makeText(MainActivity.this, "Enter a valid km reading.", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            ApiClient.setOdometer(MainActivity.this, val, new ApiClient.Callback<JSONObject>() {
                                @Override
                                public void onSuccess(JSONObject result) {
                                    JSONObject odo = result.optJSONObject("odometer");
                                    if (odo != null) {
                                        dashboard.odometer = Models.Odometer.fromJson(odo);
                                    }
                                    Toast.makeText(MainActivity.this, "Odometer updated & synced!", Toast.LENGTH_SHORT).show();
                                    renderActiveTab();
                                    refreshDashboard(false);
                                }

                                @Override
                                public void onError(int code, String msg) {
                                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                                }
                            });
                        } catch (Exception e) {
                            Toast.makeText(MainActivity.this, "Enter a valid number.", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // =========================================================================
    // TAB 2: TRIPS (Search + Filters + Route Cards)
    // =========================================================================

    private View buildTripsView() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        page.addView(buildSubPageHeader("Trips", true));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(M3.dp(this, 16), M3.dp(this, 4), M3.dp(this, 16), M3.dp(this, 24));
        scroll.addView(body);

        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 999f));
        searchBox.setPadding(M3.dp(this, 14), M3.dp(this, 2), M3.dp(this, 14), M3.dp(this, 2));
        searchBox.addView(M3.icon(this, R.drawable.ic_search, M3.MUTED, 19f));

        final EditText etSearch = new EditText(this);
        etSearch.setHint("Search area or trip name...");
        etSearch.setText(searchQuery);
        etSearch.setTextColor(M3.TEXT);
        etSearch.setHintTextColor(M3.SUBTLE);
        etSearch.setBackground(null);
        etSearch.setSingleLine(true);
        etSearch.setTextSize(14f);
        etSearch.setPadding(M3.dp(this, 10), M3.dp(this, 10), M3.dp(this, 6), M3.dp(this, 10));
        searchBox.addView(etSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(searchBox);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chLp.setMargins(0, M3.dp(this, 12), 0, M3.dp(this, 12));
        String[][] defs = {{"all", "All"}, {"today", "Today"}, {"week", "7 Days"}, {"month", "Month"}};
        for (int i = 0; i < defs.length; i++) {
            final String key = defs[i][0];
            boolean sel = key.equals(activeFilter);
            TextView chip = M3.pillChip(this, defs[i][1], sel ? M3.BG : M3.MUTED, sel ? M3.TEXT : M3.CARD);
            chip.setTextSize(12f);
            chip.setPadding(M3.dp(this, 14), M3.dp(this, 7), M3.dp(this, 14), M3.dp(this, 7));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { activeFilter = key; renderActiveTab(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = M3.dp(this, 8);
            chips.addView(chip, lp);
        }
        body.addView(chips, chLp);

        final LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer);

        populateFilteredTrips(listContainer);

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString().trim().toLowerCase(Locale.US);
                populateFilteredTrips(listContainer);
            }
        });
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    private void populateFilteredTrips(LinearLayout container) {
        container.removeAllViews();
        String today = todayYmd();
        String month = today.substring(0, 7);
        long weekAgo = System.currentTimeMillis() - 7L * 86_400_000L;
        int shown = 0;
        for (Models.Trip t : dashboard.trips) {
            if ("today".equals(activeFilter) && !today.equals(t.date)) continue;
            if ("week".equals(activeFilter) && t.startMs < weekAgo) continue;
            if ("month".equals(activeFilter) && (t.date == null || !t.date.startsWith(month))) continue;
            if (!searchQuery.isEmpty()) {
                String hay = (t.title + " " + t.startName + " " + t.endName).toLowerCase(Locale.US);
                if (!hay.contains(searchQuery)) continue;
            }
            container.addView(buildTripCard(t, shown == 0));
            shown++;
        }
        if (shown == 0) {
            container.addView(buildEmptyTripsCard());
        }
    }

    // =========================================================================
    // TAB 3: GARAGE (Odometer Card + Pair Stereo + Connected Stereos)
    // =========================================================================

    private View buildGarageView() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(buildSubPageHeader("Garage", true));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(M3.dp(this, 16), M3.dp(this, 4), M3.dp(this, 16), M3.dp(this, 24));
        scroll.addView(body);

        // Odometer Reading Card
        LinearLayout odoCard = new LinearLayout(this);
        odoCard.setOrientation(LinearLayout.VERTICAL);
        odoCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        odoCard.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 18), M3.dp(this, 16));
        odoCard.addView(M3.label(this, "Vehicle Odometer", 17f, M3.TEXT, true));
        TextView odoNum = new TextView(this);
        odoNum.setText(formatStyledOdometer(dashboard.effectiveOdometerKm()));
        odoNum.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f);
        odoNum.setLetterSpacing(0.08f);
        odoNum.setPadding(0, M3.dp(this, 6), 0, M3.dp(this, 2));
        odoCard.addView(odoNum);
        odoCard.addView(M3.label(this, "Automatically adds distance from every synced trip.", 12.5f, M3.MUTED, false));
        TextView btnSetOdo = M3.tonalButton(this, "Update Odometer Reading", M3.PRIMARY, M3.PRIMARY_CONT);
        btnSetOdo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSetOdometerDialog(); }
        });
        LinearLayout.LayoutParams soLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        soLp.topMargin = M3.dp(this, 12);
        odoCard.addView(btnSetOdo, soLp);
        body.addView(odoCard);

        // Pair Stereo Card
        LinearLayout pairCard = new LinearLayout(this);
        pairCard.setOrientation(LinearLayout.VERTICAL);
        pairCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        pairCard.setPadding(M3.dp(this, 18), M3.dp(this, 18), M3.dp(this, 18), M3.dp(this, 18));
        LinearLayout.LayoutParams pcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcLp.topMargin = M3.dp(this, 14);
        pairCard.addView(M3.label(this, "Pair Your Car Stereo", 17f, M3.TEXT, true));
        TextView pSub = M3.label(this,
                "Generate a 6-digit code and enter it inside DriveLite ⚙ → Cloud Sync & Phone App on your car stereo.",
                13f, M3.MUTED, false);
        pSub.setPadding(0, M3.dp(this, 5), 0, M3.dp(this, 12));
        pairCard.addView(pSub);

        LinearLayout codeBox = new LinearLayout(this);
        codeBox.setOrientation(LinearLayout.VERTICAL);
        codeBox.setGravity(Gravity.CENTER);
        codeBox.setBackground(M3.cardBg(this, M3.BG, M3.PRIMARY_CONT, 16f));
        codeBox.setPadding(M3.dp(this, 14), M3.dp(this, 14), M3.dp(this, 14), M3.dp(this, 14));
        codeBox.setVisibility(currentPairCode.isEmpty() ? View.GONE : View.VISIBLE);

        tvPairCode = M3.label(this, currentPairCode.isEmpty() ? "------" : currentPairCode, 38f, M3.PRIMARY, true);
        tvPairCode.setLetterSpacing(0.22f);
        codeBox.addView(tvPairCode);

        tvPairTimer = M3.label(this, "Valid for 10:00", 12f, M3.MUTED, false);
        codeBox.addView(tvPairTimer);

        pbPairTimer = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbPairTimer.setMax(100);
        LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 4));
        ptLp.topMargin = M3.dp(this, 8);
        codeBox.addView(pbPairTimer, ptLp);
        pairCard.addView(codeBox);

        final LinearLayout codeBoxRef = codeBox;
        TextView btnGen = M3.primaryButton(this, currentPairCode.isEmpty() ? "Generate 6-Digit Code" : "Generate New Code");
        btnGen.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { generatePairCode(codeBoxRef); }
        });
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gLp.topMargin = M3.dp(this, 12);
        pairCard.addView(btnGen, gLp);
        body.addView(pairCard, pcLp);

        if (!currentPairCode.isEmpty()) {
            handler.removeCallbacks(pairCountdownRunnable);
            handler.post(pairCountdownRunnable);
        }

        // Connected Stereos Card
        LinearLayout devCard = new LinearLayout(this);
        devCard.setOrientation(LinearLayout.VERTICAL);
        devCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        devCard.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 18), M3.dp(this, 16));
        LinearLayout.LayoutParams dvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dvLp.topMargin = M3.dp(this, 14);
        devCard.addView(M3.label(this, "Connected Stereos", 16f, M3.TEXT, true));
        if (dashboard.devices.isEmpty()) {
            TextView none = M3.label(this, "No car stereos paired yet.", 13f, M3.MUTED, false);
            none.setPadding(0, M3.dp(this, 8), 0, 0);
            devCard.addView(none);
        } else {
            SimpleDateFormat df = new SimpleDateFormat("d MMM, hh:mm a", Locale.getDefault());
            for (final Models.StereoDevice d : dashboard.devices) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, M3.dp(this, 12), 0, 0);

                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(M3.label(this, d.deviceName, 14.5f, M3.TEXT, true));
                String syncStr = d.lastSyncMs > 0 ? "Last sync: " + df.format(new Date(d.lastSyncMs)) : "Waiting for Wi-Fi sync";
                col.addView(M3.label(this, syncStr, 12f, M3.MUTED, false));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnUnlink = M3.tonalButton(this, "Unlink", M3.ERROR, M3.ERROR_CONT);
                btnUnlink.setTextSize(12f);
                btnUnlink.setPadding(M3.dp(this, 12), M3.dp(this, 7), M3.dp(this, 12), M3.dp(this, 7));
                btnUnlink.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { confirmUnlink(d); }
                });
                row.addView(btnUnlink);
                devCard.addView(row);
            }
        }
        body.addView(devCard, dvLp);

        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    // =========================================================================
    // TAB 4: SETTINGS & ACCOUNT (Saved Places + Profile + Sign Out)
    // =========================================================================

    private View buildSettingsView() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(buildSubPageHeader("Settings", false));

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(M3.dp(this, 16), M3.dp(this, 4), M3.dp(this, 16), M3.dp(this, 24));
        scroll.addView(body);

        // Profile Card
        LinearLayout accCard = new LinearLayout(this);
        accCard.setOrientation(LinearLayout.VERTICAL);
        accCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        accCard.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 18), M3.dp(this, 16));
        accCard.addView(M3.label(this, MobileStore.get(this).getDisplayName(), 18f, M3.TEXT, true));
        TextView em = M3.label(this, MobileStore.get(this).getEmail(), 13f, M3.MUTED, false);
        em.setPadding(0, M3.dp(this, 3), 0, M3.dp(this, 12));
        accCard.addView(em);
        accCard.addView(M3.pillChip(this, lastSyncSubtitle, lastSyncColor, 0xFF0E223A));
        body.addView(accCard);

        // Saved Places Card
        LinearLayout placeCard = new LinearLayout(this);
        placeCard.setOrientation(LinearLayout.VERTICAL);
        placeCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        placeCard.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 18), M3.dp(this, 16));
        LinearLayout.LayoutParams plLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plLp.topMargin = M3.dp(this, 14);
        placeCard.addView(M3.label(this, "Saved Place Nicknames", 16f, M3.TEXT, true));
        if (dashboard.places.isEmpty()) {
            TextView none = M3.label(this, "Tap any start or end location in Trip Details to label Home, Office, or Gym.", 13f, M3.MUTED, false);
            none.setPadding(0, M3.dp(this, 8), 0, 0);
            placeCard.addView(none);
        } else {
            for (final Models.SavedPlace p : dashboard.places) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, M3.dp(this, 12), 0, 0);
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(M3.label(this, p.label, 14.5f, M3.TEXT, true));
                col.addView(M3.label(this, p.address, 12f, M3.MUTED, false));
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView btnRm = M3.tonalButton(this, "Remove", M3.ERROR, M3.ERROR_CONT);
                btnRm.setTextSize(12f);
                btnRm.setPadding(M3.dp(this, 12), M3.dp(this, 7), M3.dp(this, 12), M3.dp(this, 7));
                btnRm.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { removePlace(p); }
                });
                row.addView(btnRm);
                placeCard.addView(row);
            }
        }
        body.addView(placeCard, plLp);

        // App Info + Sign Out
        LinearLayout infoCard = new LinearLayout(this);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        infoCard.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 18), M3.dp(this, 16));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iLp.topMargin = M3.dp(this, 14);
        infoCard.addView(M3.label(this, "DriveLite connect v3.0.0", 15f, M3.TEXT, true));
        TextView iv = M3.label(this, "Connected to DriveLite Cloud Hub · asia-southeast1\nAll driving & GPS logging stays 100% offline on stereo.", 12.5f, M3.MUTED, false);
        iv.setPadding(0, M3.dp(this, 4), 0, M3.dp(this, 14));
        infoCard.addView(iv);
        TextView btnSignOut = M3.tonalButton(this, "Sign Out", M3.ERROR, M3.ERROR_CONT);
        btnSignOut.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ApiClient.logout(MainActivity.this);
                dashboard = new Models.Dashboard();
                currentPairCode = "";
                showWelcomeScreen();
            }
        });
        infoCard.addView(btnSignOut);
        body.addView(infoCard, iLp);

        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    private View buildSubPageHeader(String title, boolean showRefresh) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 16), M3.dp(this, 12));
        bar.addView(M3.label(this, title, 22f, M3.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (showRefresh) {
            ImageView btnRefresh = new ImageView(this);
            btnRefresh.setImageResource(R.drawable.ic_refresh);
            btnRefresh.setColorFilter(M3.TEXT);
            int rp = M3.dp(this, 9);
            btnRefresh.setPadding(rp, rp, rp, rp);
            btnRefresh.setBackground(M3.circleRipple(this, M3.CARD, M3.OUTLINE));
            btnRefresh.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { refreshDashboard(true); }
            });
            bar.addView(btnRefresh, new LinearLayout.LayoutParams(M3.dp(this, 38), M3.dp(this, 38)));
        }
        return bar;
    }

    // =========================================================================
    // REUSABLE TRIP CARD & HELPERS
    // =========================================================================

    private View buildTripCard(final Models.Trip t, boolean featured) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(M3.rippleCard(this, M3.CARD, M3.OUTLINE, 20f));
        card.setPadding(M3.dp(this, 16), M3.dp(this, 14), M3.dp(this, 16), M3.dp(this, 14));
        card.setClickable(true);
        card.setFocusable(true);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = M3.dp(this, 12);
        card.setLayoutParams(cLp);

        if (featured) {
            MiniRouteView mini = new MiniRouteView(this);
            mini.setTrip(t);
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 118));
            mLp.bottomMargin = M3.dp(this, 12);
            card.addView(mini, mLp);
        }

        SimpleDateFormat df = new SimpleDateFormat("d MMM, hh:mm a", Locale.getDefault());
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout tCol = new LinearLayout(this);
        tCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout titleLine = new LinearLayout(this);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        titleLine.addView(M3.label(this, t.title, 16f, M3.TEXT, true));
        TextView syncPill = M3.pillChip(this, "✓ Synced", M3.SUCCESS, M3.SUCCESS_CONT);
        syncPill.setTextSize(9.5f);
        syncPill.setPadding(M3.dp(this, 7), M3.dp(this, 2), M3.dp(this, 7), M3.dp(this, 2));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.leftMargin = M3.dp(this, 8);
        titleLine.addView(syncPill, spLp);
        tCol.addView(titleLine);
        tCol.addView(M3.label(this, df.format(new Date(t.startMs)), 12f, M3.MUTED, false));
        top.addView(tCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        top.addView(M3.label(this, t.formattedKm() + " km", 18.5f, M3.PRIMARY, true));
        card.addView(top);

        LinearLayout stops = new LinearLayout(this);
        stops.setOrientation(LinearLayout.VERTICAL);
        stops.setPadding(0, M3.dp(this, 10), 0, M3.dp(this, 10));
        stops.addView(buildMiniStop(0xFF22E58B, t.displayStart()));
        stops.addView(new View(this), new LinearLayout.LayoutParams(1, M3.dp(this, 5)));
        stops.addView(buildMiniStop(0xFFFF5A5F, t.displayEnd()));
        card.addView(stops);

        View div = new View(this);
        div.setBackgroundColor(0xFF1A304A);
        card.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 1)));

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setPadding(0, M3.dp(this, 9), 0, 0);
        foot.addView(M3.label(this, "Avg " + Math.round(t.avgKmh) + " km/h", 12f, M3.TEXT, true), weightLp(0, 0));
        foot.addView(M3.label(this, "Max " + Math.round(t.maxKmh) + " km/h", 12f, M3.MUTED, false), weightLp(0, 0));
        TextView tvDur = M3.label(this, t.formattedDuration(), 12f, M3.MUTED, false);
        tvDur.setGravity(Gravity.END);
        foot.addView(tvDur, weightLp(0, 0));
        card.addView(foot);

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, TripDetailActivity.class);
                i.putExtra(TripDetailActivity.EXTRA_TRIP_JSON, t.toJson().toString());
                startActivity(i);
            }
        });
        return card;
    }

    private View buildMiniStop(int color, String text) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(color);
        dot.setBackground(gd);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(M3.dp(this, 8), M3.dp(this, 8));
        dLp.rightMargin = M3.dp(this, 9);
        r.addView(dot, dLp);
        TextView tv = M3.label(this, text, 13f, 0xFFDCE7F5, false);
        tv.setSingleLine(true);
        r.addView(tv);
        return r;
    }

    private View buildEmptyTripsCard() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 20f));
        box.setPadding(M3.dp(this, 24), M3.dp(this, 30), M3.dp(this, 24), M3.dp(this, 30));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = M3.dp(this, 16);
        box.setLayoutParams(bLp);
        box.addView(M3.label(this, "No trips synced yet", 17f, M3.TEXT, true));
        TextView sub = M3.label(this, "Pair your car stereo in the Garage tab. Every drive syncs here automatically on Wi-Fi.", 13f, M3.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, M3.dp(this, 6), 0, M3.dp(this, 14));
        box.addView(sub);
        TextView btn = M3.tonalButton(this, "Pair Stereo", M3.PRIMARY, M3.PRIMARY_CONT);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(TAB_GARAGE); }
        });
        box.addView(btn);
        return box;
    }

    private void generatePairCode(final LinearLayout codeBox) {
        Toast.makeText(this, "Generating pairing code...", Toast.LENGTH_SHORT).show();
        ApiClient.createPairCode(this, new ApiClient.Callback<JSONObject>() {
            @Override public void onSuccess(JSONObject res) {
                currentPairCode = res.optString("code", "");
                pairCodeExpiresMs = res.optLong("expiresAtMs", System.currentTimeMillis() + 600_000L);
                codeBox.setVisibility(View.VISIBLE);
                if (tvPairCode != null) tvPairCode.setText(currentPairCode);
                handler.removeCallbacks(pairCountdownRunnable);
                handler.post(pairCountdownRunnable);
            }
            @Override public void onError(int code, String msg) {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void confirmUnlink(final Models.StereoDevice d) {
        new AlertDialog.Builder(this, R.style.M3DialogTheme)
                .setTitle("Unlink Stereo?")
                .setMessage("Stop syncing from \"" + d.deviceName + "\"?")
                .setPositiveButton("Unlink", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface di, int w) {
                        ApiClient.revokeDevice(MainActivity.this, d.deviceId, new ApiClient.Callback<JSONObject>() {
                            @Override public void onSuccess(JSONObject res) {
                                Toast.makeText(MainActivity.this, "Stereo unlinked", Toast.LENGTH_SHORT).show();
                                refreshDashboard(true);
                            }
                            @Override public void onError(int code, String msg) {
                                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void removePlace(final Models.SavedPlace p) {
        ApiClient.deletePlace(this, p.placeId, new ApiClient.Callback<JSONObject>() {
            @Override public void onSuccess(JSONObject res) {
                Toast.makeText(MainActivity.this, "Removed " + p.label, Toast.LENGTH_SHORT).show();
                refreshDashboard(true);
            }
            @Override public void onError(int code, String msg) {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private LinearLayout.LayoutParams weightLp(int lDp, int rDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = M3.dp(this, lDp);
        lp.rightMargin = M3.dp(this, rDp);
        return lp;
    }

    private static String todayYmd() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    private static String getInitials(String name) {
        if (name == null || name.trim().isEmpty()) return "D";
        String[] parts = name.trim().split("\\s+");
        if (parts.length >= 2) {
            return ("" + parts[0].charAt(0) + parts[1].charAt(0)).toUpperCase(Locale.US);
        }
        return ("" + parts[0].charAt(0)).toUpperCase(Locale.US);
    }
}
