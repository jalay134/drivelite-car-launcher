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
import android.text.TextWatcher;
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
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * DriveLite Mobile v2.0.0 — Full NATIVE Material 3 Android Companion App.
 * Zero WebView! Native screens, cards, ripple feedback, bottom nav with pill indicator,
 * interactive OpenStreetMap Canvas map, instant offline cache, 6-digit stereo pairing,
 * saved place nicknames, and Google Sign-In via one-time OAuth deep-link handoff.
 */
public class MainActivity extends Activity {
    private static final int TAB_HOME = 0;
    private static final int TAB_TRIPS = 1;
    private static final int TAB_GARAGE = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Models.Dashboard dashboard = new Models.Dashboard();
    private int activeTab = TAB_HOME;
    private String activeFilter = "all";
    private String searchQuery = "";
    private boolean isRefreshing = false;

    private String currentPairCode = "";
    private long pairCodeExpiresMs = 0L;
    private TextView tvPairCode;
    private TextView tvPairTimer;
    private ProgressBar pbPairTimer;

    private FrameLayout rootFrame;
    private LinearLayout mainScaffold;
    private FrameLayout contentHost;
    private TextView tvSyncStrip;
    private ProgressBar pbSyncStrip;
    private TextView tvHeaderTitle;
    private TextView[] navLabels = new TextView[3];
    private View[] navPills = new View[3];
    private ImageView[] navIcons = new ImageView[3];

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
        getWindow().setStatusBarColor(M3.BG);
        getWindow().setNavigationBarColor(M3.SURFACE);

        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(M3.BG);
        setContentView(rootFrame);

        handleAuthDeepLink(getIntent());

        if (MobileStore.get(this).isSignedIn()) {
            Models.Dashboard cached = MobileStore.get(this).loadCachedDashboard();
            if (cached != null) dashboard = cached;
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
                Toast.makeText(MainActivity.this, "Welcome to DriveLite Mobile!", Toast.LENGTH_SHORT).show();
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
    // WELCOME / SIGN-IN SCREEN (Material 3 Dark)
    // =========================================================================

    private void showWelcomeScreen() {
        handler.removeCallbacks(pairCountdownRunnable);
        rootFrame.removeAllViews();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(M3.BG);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.setPadding(M3.dp(this, 22), M3.dp(this, 36), M3.dp(this, 22), M3.dp(this, 28));
        scroll.addView(wrap);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(M3.dp(this, 72), M3.dp(this, 72));
        lLp.bottomMargin = M3.dp(this, 16);
        wrap.addView(logo, lLp);

        TextView badge = M3.pillChip(this, "MATERIAL 3 · CLOUD SYNC", M3.PRIMARY, M3.PRIMARY_CONT);
        wrap.addView(badge);

        TextView title = M3.label(this, "Every drive,\nmapped & synced.", 32f, M3.TEXT, true);
        title.setGravity(Gravity.CENTER);
        title.setLineSpacing(M3.dp(this, 2), 1f);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = M3.dp(this, 14);
        wrap.addView(title, tLp);

        TextView sub = M3.label(this,
                "View every trip from your DriveLite car stereo with real interactive maps, start & end locations, and average speeds.",
                14.5f, M3.MUTED, false);
        sub.setGravity(Gravity.CENTER);
        sub.setLineSpacing(M3.dp(this, 4), 1f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = M3.dp(this, 10);
        wrap.addView(sub, sLp);

        // Native route preview hero card
        LinearLayout preview = new LinearLayout(this);
        preview.setOrientation(LinearLayout.VERTICAL);
        preview.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        preview.setPadding(M3.dp(this, 14), M3.dp(this, 14), M3.dp(this, 14), M3.dp(this, 14));
        MiniRouteView demo = new MiniRouteView(this);
        Models.Trip sample = new Models.Trip();
        sample.routeJson = "[[23.020,72.580],[23.025,72.590],[23.038,72.595],[23.046,72.612],[23.058,72.620]]";
        sample.startLat = 23.020; sample.startLon = 72.580;
        sample.endLat = 23.058; sample.endLon = 72.620;
        demo.setTrip(sample);
        preview.addView(demo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 128)));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.topMargin = M3.dp(this, 22);
        wrap.addView(preview, pLp);

        // Primary Google Sign-In button
        TextView btnGoogle = M3.primaryButton(this, "Continue with Google");
        btnGoogle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openGoogleAuthHandoff(); }
        });
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gLp.topMargin = M3.dp(this, 24);
        wrap.addView(btnGoogle, gLp);

        // Secondary 6-digit handoff code option
        TextView btnCode = M3.tonalButton(this, "Enter 6-Digit Sign-In Code", M3.TEXT, M3.CARD_HIGH);
        btnCode.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptAuthCode(); }
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = M3.dp(this, 10);
        wrap.addView(btnCode, cLp);

        // Feature highlights card
        LinearLayout feats = new LinearLayout(this);
        feats.setOrientation(LinearLayout.VERTICAL);
        feats.setBackground(M3.cardBg(this, M3.SURFACE, M3.OUTLINE, 18f));
        feats.setPadding(M3.dp(this, 16), M3.dp(this, 14), M3.dp(this, 16), M3.dp(this, 14));
        feats.addView(M3.label(this, "✓  100% Native Material 3 Android App", 13f, M3.TEXT, false));
        TextView f2 = M3.label(this, "✓  Interactive dark OpenStreetMap route view", 13f, M3.TEXT, false);
        f2.setPadding(0, M3.dp(this, 6), 0, 0);
        feats.addView(f2);
        TextView f3 = M3.label(this, "✓  Offline cache + instant 6-digit stereo pairing", 13f, M3.TEXT, false);
        f3.setPadding(0, M3.dp(this, 6), 0, 0);
        feats.addView(f3);
        LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flLp.topMargin = M3.dp(this, 20);
        wrap.addView(feats, flLp);

        rootFrame.addView(scroll);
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
    // MAIN NATIVE MATERIAL 3 SHELL (Top App Bar + Content + Bottom Nav)
    // =========================================================================

    private void showMainApp() {
        rootFrame.removeAllViews();

        mainScaffold = new LinearLayout(this);
        mainScaffold.setOrientation(LinearLayout.VERTICAL);
        mainScaffold.setBackgroundColor(M3.BG);

        // Top App Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(M3.BG);
        topBar.setPadding(M3.dp(this, 18), M3.dp(this, 14), M3.dp(this, 14), M3.dp(this, 10));

        ImageView ico = new ImageView(this);
        ico.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(M3.dp(this, 34), M3.dp(this, 34));
        iLp.rightMargin = M3.dp(this, 12);
        topBar.addView(ico, iLp);

        tvHeaderTitle = M3.label(this, "DriveLite", 21f, M3.TEXT, true);
        topBar.addView(tvHeaderTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView btnRefresh = new ImageView(this);
        btnRefresh.setImageResource(R.drawable.ic_refresh);
        btnRefresh.setColorFilter(M3.TEXT);
        int rp = M3.dp(this, 9);
        btnRefresh.setPadding(rp, rp, rp, rp);
        btnRefresh.setBackground(M3.circleRipple(this, M3.CARD, M3.OUTLINE));
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { refreshDashboard(true); }
        });
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(M3.dp(this, 40), M3.dp(this, 40));
        refLp.rightMargin = M3.dp(this, 8);
        topBar.addView(btnRefresh, refLp);

        String initials = getInitials(MobileStore.get(this).getDisplayName());
        TextView avatar = M3.label(this, initials, 13f, Color.WHITE, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(M3.circleRipple(this, 0xFF6366F1, 0));
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(TAB_GARAGE); }
        });
        topBar.addView(avatar, new LinearLayout.LayoutParams(M3.dp(this, 38), M3.dp(this, 38)));
        mainScaffold.addView(topBar);

        // Live Sync Status Bar strip
        LinearLayout syncWrap = new LinearLayout(this);
        syncWrap.setOrientation(LinearLayout.VERTICAL);
        syncWrap.setPadding(M3.dp(this, 18), 0, M3.dp(this, 18), M3.dp(this, 6));
        tvSyncStrip = M3.label(this, "✓ Synced · All trips up to date", 11.5f, M3.SUCCESS, true);
        syncWrap.addView(tvSyncStrip);
        pbSyncStrip = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbSyncStrip.setMax(100);
        pbSyncStrip.setProgress(100);
        pbSyncStrip.setVisibility(View.GONE);
        LinearLayout.LayoutParams spbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 3));
        spbLp.topMargin = M3.dp(this, 4);
        syncWrap.addView(pbSyncStrip, spbLp);
        mainScaffold.addView(syncWrap);

        // Content host
        contentHost = new FrameLayout(this);
        mainScaffold.addView(contentHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Material 3 Bottom Navigation Bar with pill indicator
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(M3.SURFACE);
        navBar.setPadding(M3.dp(this, 8), M3.dp(this, 10), M3.dp(this, 8), M3.dp(this, 12));
        navBar.addView(buildNavItem(TAB_HOME, "Home", R.drawable.ic_nav_home));
        navBar.addView(buildNavItem(TAB_TRIPS, "Trips", R.drawable.ic_nav_trips));
        navBar.addView(buildNavItem(TAB_GARAGE, "Garage", R.drawable.ic_nav_garage));
        mainScaffold.addView(navBar);

        rootFrame.addView(mainScaffold);
        switchTab(activeTab);
    }

    private View buildNavItem(final int tabIdx, String text, int iconRes) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setClickable(true);
        item.setFocusable(true);
        item.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(tabIdx); }
        });

        FrameLayout pill = new FrameLayout(this);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(M3.dp(this, 62), M3.dp(this, 32));
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        FrameLayout.LayoutParams ivLp = new FrameLayout.LayoutParams(M3.dp(this, 22), M3.dp(this, 22), Gravity.CENTER);
        pill.addView(iv, ivLp);
        item.addView(pill, pLp);

        TextView lbl = M3.label(this, text, 11.5f, M3.MUTED, true);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lLp.topMargin = M3.dp(this, 4);
        item.addView(lbl, lLp);

        navPills[tabIdx] = pill;
        navIcons[tabIdx] = iv;
        navLabels[tabIdx] = lbl;
        return new FrameLayoutWrapper(item);
    }

    private final class FrameLayoutWrapper extends FrameLayout {
        FrameLayoutWrapper(View child) {
            super(MainActivity.this);
            setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            addView(child, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void switchTab(int tab) {
        activeTab = tab;
        for (int i = 0; i < 3; i++) {
            boolean sel = (i == tab);
            navPills[i].setBackground(sel ? M3.pillBg(this, M3.PRIMARY_CONT, 999f) : null);
            navIcons[i].setColorFilter(sel ? M3.PRIMARY : M3.MUTED);
            navLabels[i].setTextColor(sel ? M3.TEXT : M3.MUTED);
        }
        tvHeaderTitle.setText(tab == TAB_HOME ? "DriveLite" : (tab == TAB_TRIPS ? "Trips" : "Garage"));
        renderActiveTab();
    }

    private void renderActiveTab() {
        if (contentHost == null) return;
        contentHost.removeAllViews();
        if (activeTab == TAB_HOME) {
            contentHost.addView(buildHomeView());
        } else if (activeTab == TAB_TRIPS) {
            contentHost.addView(buildTripsView());
        } else {
            contentHost.addView(buildGarageView());
        }
    }

    private void refreshDashboard(boolean userTriggered) {
        if (isRefreshing || !MobileStore.get(this).isSignedIn()) return;
        isRefreshing = true;
        if (tvSyncStrip != null) {
            tvSyncStrip.setText("↻ Syncing from cloud...");
            tvSyncStrip.setTextColor(M3.PRIMARY);
        }
        if (pbSyncStrip != null) {
            pbSyncStrip.setIndeterminate(true);
            pbSyncStrip.setVisibility(View.VISIBLE);
        }
        ApiClient.fetchDashboard(this, new ApiClient.Callback<Models.Dashboard>() {
            @Override
            public void onSuccess(Models.Dashboard result) {
                isRefreshing = false;
                dashboard = result;
                if (pbSyncStrip != null) {
                    pbSyncStrip.setIndeterminate(false);
                    pbSyncStrip.setProgress(100);
                    pbSyncStrip.setVisibility(View.GONE);
                }
                if (tvSyncStrip != null) {
                    SimpleDateFormat tf = new SimpleDateFormat("hh:mm a", Locale.getDefault());
                    tvSyncStrip.setText("✓ Synced · " + result.trips.size() + " trips · " + tf.format(new Date()));
                    tvSyncStrip.setTextColor(M3.SUCCESS);
                }
                renderActiveTab();
            }

            @Override
            public void onError(int code, String msg) {
                isRefreshing = false;
                if (pbSyncStrip != null) pbSyncStrip.setVisibility(View.GONE);
                if (code == 401) {
                    MobileStore.get(MainActivity.this).clearSession();
                    Toast.makeText(MainActivity.this, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show();
                    showWelcomeScreen();
                    return;
                }
                if (tvSyncStrip != null) {
                    tvSyncStrip.setText("• " + msg);
                    tvSyncStrip.setTextColor(M3.WARNING);
                }
            }
        });
    }

    // =========================================================================
    // TAB 1: HOME (Material 3 Dashboard + Latest Drive + KPIs)
    // =========================================================================

    private View buildHomeView() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(M3.dp(this, 16), M3.dp(this, 4), M3.dp(this, 16), M3.dp(this, 24));
        scroll.addView(body);

        String todayStr = todayYmd();
        double todayMeters = 0, totalMeters = 0, todayAvgSum = 0;
        int todayCount = 0;
        for (Models.Trip t : dashboard.trips) {
            totalMeters += t.meters;
            if (todayStr.equals(t.date)) {
                todayMeters += t.meters;
                todayAvgSum += t.avgKmh;
                todayCount++;
            }
        }
        double todayAvg = todayCount > 0 ? todayAvgSum / todayCount : 0;

        // Hero Today Summary Card
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable heroGrad = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF172C4A, 0xFF111827}
        );
        heroGrad.setCornerRadius(M3.dp(this, 24));
        heroGrad.setStroke(M3.dp(this, 1), 0xFF28436A);
        hero.setBackground(heroGrad);
        hero.setPadding(M3.dp(this, 20), M3.dp(this, 18), M3.dp(this, 20), M3.dp(this, 18));

        LinearLayout hTop = new LinearLayout(this);
        hTop.setOrientation(LinearLayout.HORIZONTAL);
        hTop.setGravity(Gravity.CENTER_VERTICAL);
        hTop.addView(M3.label(this, "TODAY'S DRIVE", 11f, M3.PRIMARY, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hTop.addView(M3.pillChip(this, dashboard.devices.size() > 0 ? "✓ STEREO LINKED" : "PAIR STEREO",
                dashboard.devices.size() > 0 ? M3.SUCCESS : M3.WARNING,
                dashboard.devices.size() > 0 ? M3.SUCCESS_CONT : 0xFF332611));
        hero.addView(hTop);

        LinearLayout kmRow = new LinearLayout(this);
        kmRow.setOrientation(LinearLayout.HORIZONTAL);
        kmRow.setGravity(Gravity.BOTTOM);
        kmRow.setPadding(0, M3.dp(this, 8), 0, 0);
        TextView bigKm = M3.label(this, String.format(Locale.US, "%.1f", todayMeters / 1000.0), 44f, M3.TEXT, true);
        bigKm.setIncludeFontPadding(false);
        kmRow.addView(bigKm);
        TextView bigUnit = M3.label(this, " km", 18f, M3.MUTED, true);
        bigUnit.setPadding(0, 0, 0, M3.dp(this, 6));
        kmRow.addView(bigUnit);
        hero.addView(kmRow);

        hero.addView(M3.label(this,
                todayCount + (todayCount == 1 ? " trip today" : " trips today")
                        + "  ·  Avg " + Math.round(todayAvg) + " km/h",
                13f, M3.MUTED, false));
        body.addView(hero);

        // 2-Column KPI Cards
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = M3.dp(this, 12);
        row2.addView(buildStatCard("ALL-TIME", String.format(Locale.US, "%.1f km", totalMeters / 1000.0), M3.PRIMARY), weightLp(0, 6));
        row2.addView(buildStatCard("TOTAL TRIPS", String.valueOf(dashboard.trips.size()), M3.SECONDARY), weightLp(6, 0));
        body.addView(row2, r2Lp);

        if (dashboard.trips.isEmpty()) {
            body.addView(buildEmptyTripsCard());
        } else {
            // Latest Drive featured card with MiniRouteView
            TextView sec = M3.label(this, "Latest Drives", 16f, M3.TEXT, true);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.setMargins(M3.dp(this, 2), M3.dp(this, 20), 0, M3.dp(this, 10));
            body.addView(sec, sLp);

            int max = Math.min(5, dashboard.trips.size());
            for (int i = 0; i < max; i++) {
                body.addView(buildTripCard(dashboard.trips.get(i), i == 0));
            }
            if (dashboard.trips.size() > 5) {
                TextView btnAll = M3.tonalButton(this, "View All " + dashboard.trips.size() + " Trips", M3.PRIMARY, M3.PRIMARY_CONT);
                btnAll.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { switchTab(TAB_TRIPS); }
                });
                body.addView(btnAll);
            }
        }
        return scroll;
    }

    // =========================================================================
    // TAB 2: TRIPS (Filter Chips + Search + All Trip Cards)
    // =========================================================================

    private View buildTripsView() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(M3.dp(this, 16), M3.dp(this, 4), M3.dp(this, 16), M3.dp(this, 24));
        scroll.addView(body);

        // Search bar (Material 3 filled pill)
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

        // Filter Chips row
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
        return scroll;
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
            container.addView(buildTripCard(t, false));
            shown++;
        }
        if (shown == 0) {
            container.addView(buildEmptyTripsCard());
        }
    }

    // =========================================================================
    // TAB 3: GARAGE (Pair Stereo + Devices + Saved Places + Account)
    // =========================================================================

    private View buildGarageView() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(M3.dp(this, 16), M3.dp(this, 4), M3.dp(this, 16), M3.dp(this, 24));
        scroll.addView(body);

        // Pair Stereo Card
        LinearLayout pairCard = new LinearLayout(this);
        pairCard.setOrientation(LinearLayout.VERTICAL);
        pairCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        pairCard.setPadding(M3.dp(this, 18), M3.dp(this, 18), M3.dp(this, 18), M3.dp(this, 18));
        pairCard.addView(M3.label(this, "Pair Your Car Stereo", 18f, M3.TEXT, true));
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
        body.addView(pairCard);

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

        // Account Card
        LinearLayout accCard = new LinearLayout(this);
        accCard.setOrientation(LinearLayout.VERTICAL);
        accCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        accCard.setPadding(M3.dp(this, 18), M3.dp(this, 16), M3.dp(this, 18), M3.dp(this, 16));
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        acLp.topMargin = M3.dp(this, 14);
        accCard.addView(M3.label(this, "Account", 16f, M3.TEXT, true));
        TextView accTxt = M3.label(this,
                MobileStore.get(this).getDisplayName() + "\n" + MobileStore.get(this).getEmail(),
                13f, M3.MUTED, false);
        accTxt.setPadding(0, M3.dp(this, 6), 0, M3.dp(this, 14));
        accCard.addView(accTxt);
        TextView btnSignOut = M3.tonalButton(this, "Sign Out", M3.ERROR, M3.ERROR_CONT);
        btnSignOut.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ApiClient.logout(MainActivity.this);
                dashboard = new Models.Dashboard();
                currentPairCode = "";
                showWelcomeScreen();
            }
        });
        accCard.addView(btnSignOut);
        body.addView(accCard, acLp);

        return scroll;
    }

    // =========================================================================
    // REUSABLE MATERIAL 3 CARDS & HELPERS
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
        titleLine.addView(M3.label(this, t.title, 16.5f, M3.TEXT, true));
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

        TextView dist = M3.label(this, t.formattedKm() + " km", 19f, M3.PRIMARY, true);
        top.addView(dist);
        card.addView(top);

        // Start & End rows
        LinearLayout stops = new LinearLayout(this);
        stops.setOrientation(LinearLayout.VERTICAL);
        stops.setPadding(0, M3.dp(this, 10), 0, M3.dp(this, 10));
        stops.addView(buildMiniStop(0xFF22C55E, t.displayStart()));
        View sp = new View(this);
        stops.addView(sp, new LinearLayout.LayoutParams(1, M3.dp(this, 5)));
        stops.addView(buildMiniStop(0xFFEF4444, t.displayEnd()));
        card.addView(stops);

        // Footer meta
        View div = new View(this);
        div.setBackgroundColor(0xFF22304A);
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
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(M3.dp(this, 9), M3.dp(this, 9));
        dLp.rightMargin = M3.dp(this, 9);
        r.addView(dot, dLp);
        TextView tv = M3.label(this, text, 13f, 0xFFE2E8F0, false);
        tv.setSingleLine(true);
        r.addView(tv);
        return r;
    }

    private View buildStatCard(String lbl, String val, int color) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 18f));
        c.setPadding(M3.dp(this, 16), M3.dp(this, 14), M3.dp(this, 16), M3.dp(this, 14));
        TextView l = M3.label(this, lbl, 10.5f, M3.SUBTLE, true);
        l.setLetterSpacing(0.08f);
        TextView v = M3.label(this, val, 22f, color, true);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vLp.topMargin = M3.dp(this, 4);
        c.addView(l);
        c.addView(v, vLp);
        return c;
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
