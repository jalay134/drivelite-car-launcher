package com.carlauncher.lite;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.format.DateFormat;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * DriveLite v1.2.0: Ultra-fast offline car stereo HOME launcher.
 * Features:
 * - 60fps cached GPS speed gauge, Today total, Trip distance, Avg speed, Trip Log
 * - 5 essential home tiles + instant cached All Apps drawer (long-press to pin)
 * - Siri/Google-Assistant-style animated BIXY voice overlay + live transcript + System Mic fallback
 * - Night / Screen-Off Clock Mode (single tap or side button wakes immediately)
 * - Keeps WorldTech top/side buttons working by default + SWC tester/remapper
 * - Permission-gated foreground services (Android 6–14 crash-safe) + built-in crash log popup
 */
public class MainActivity extends Activity {
    public static final String ACTION_TOGGLE_CLOCK = "com.carlauncher.lite.TOGGLE_CLOCK";
    public static final String ACTION_CLOCK_ON = "com.carlauncher.lite.CLOCK_ON";
    public static final String ACTION_CLOCK_OFF = "com.carlauncher.lite.CLOCK_OFF";
    public static final String ACTION_OPEN_APPS = "com.carlauncher.lite.OPEN_APPS";
    public static final String ACTION_SET_WINDOW_BRIGHTNESS = "com.carlauncher.lite.SET_WINDOW_BRIGHTNESS";
    public static final String EXTRA_BRIGHTNESS = "brightness";

    private static final int REQ_PERMISSIONS = 2001;
    private static final int REQ_VOICE_FALLBACK = 2002;

    private TextView tvClock;
    private TextView tvDate;
    private TextView tvGpsStatus;
    private View dotGps;
    private View dotBixy;
    private TextView tvBixyStatus;
    private SpeedGaugeView speedGauge;

    private TextView tvTodayDist;
    private TextView tvTodayUnit;
    private TextView tvTodaySub;

    private TextView tvTripLabel;
    private TextView tvTripDist;
    private TextView tvTripUnit;
    private TextView tvTripSub;
    private TextView tvTripSummary;

    private TextView subAa;
    private TextView subMaps;
    private TextView subMusic;
    private TextView subBt;
    private TextView subSettings;

    // Night / Screen-Off Clock Mode views
    private View overlayClock;
    private View clockContent;
    private TextView tvNightClock;
    private TextView tvNightDate;
    private TextView tvNightStats;
    private TextView tvNightHint;
    private TextView btnNightStatsToggle;
    private TextView btnNightDimToggle;
    private boolean clockModeActive = false;
    private boolean nightShowStats = false;
    private boolean nightUltraDim = true;
    private int burnInStep = 0;

    // Ultra-fast All Apps Drawer views
    private View overlayApps;
    private GridView gridApps;
    private TextView tvAppsTitle;
    private AppGridAdapter appAdapter;
    private final List<AppLauncher.AppEntry> drawerApps = new ArrayList<>();

    // Siri-style Animated Bixy Voice Overlay views
    private View overlayBixy;
    private View dotBixyOverlay;
    private TextView tvBixyOverlayState;
    private TextView tvBixyOverlayHeard;
    private TextView tvBixyOverlayReply;
    private BixyWaveView bixyWave;
    private boolean bixyOverlayActive = false;

    // Cached objects to eliminate GC churn on low-RAM car stereos
    private final SimpleDateFormat cachedDateFmt = new SimpleDateFormat("EEE, d MMM", Locale.getDefault());
    private SimpleDateFormat cachedTimeFmt;
    private boolean cachedIs24h = false;
    private GradientDrawable gpsDotDrawable;
    private GradientDrawable bixyDotDrawable;
    private GradientDrawable bixyOverlayDotDrawable;
    private String lastTripSummaryText = "";

    // Wi-Fi GitHub OTA update state
    private ConnectivityManager.NetworkCallback wifiCallback;
    private boolean wifiCallbackRegistered = false;
    private boolean pendingInstallAfterPerm = false;
    private boolean updateDialogShowing = false;

    private float lastSpeedKmh = 0f;
    private float lastAccuracyM = -1f;
    private boolean lastGpsLocked = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean receiverRegistered = false;

    private final Runnable clockRunnable = new Runnable() {
        @Override
        public void run() {
            updateClockAndDate();
            TripStore.get(MainActivity.this).ensureCurrentDate();
            refreshOdometerUI();
            if (clockModeActive) {
                applyClockBurnInShift();
            }
            handler.postDelayed(this, 15_000L);
        }
    };

    private final Runnable hideHintRunnable = new Runnable() {
        @Override
        public void run() {
            if (tvNightHint != null && clockModeActive) {
                tvNightHint.animate().alpha(0f).setDuration(600L).start();
            }
        }
    };

    private final Runnable autoHideBixyRunnable = new Runnable() {
        @Override
        public void run() {
            if (bixyOverlayActive
                    && !BixyService.STATE_ACTIVE.equals(BixyService.latestState)
                    && !BixyService.STATE_SPEAKING.equals(BixyService.latestState)) {
                hideBixyOverlay();
            }
        }
    };

    private final BroadcastReceiver gpsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (GpsTrackerService.ACTION_GPS_UPDATE.equals(action)) {
                lastSpeedKmh = intent.getFloatExtra(GpsTrackerService.EXTRA_SPEED_KMH, 0f);
                lastAccuracyM = intent.getFloatExtra(GpsTrackerService.EXTRA_ACCURACY_M, -1f);
                lastGpsLocked = intent.getBooleanExtra(GpsTrackerService.EXTRA_GPS_LOCKED, false);
                refreshGpsUI();
                refreshOdometerUI();
            } else if (BixyService.ACTION_STATUS.equals(action)) {
                refreshBixyUI();
                handleBixyOverlayBroadcast(intent);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        installCrashLogger();
        super.onCreate(savedInstanceState);
        applyWakeFlags();
        setContentView(R.layout.activity_main);
        applySystemBarMode();
        bindViews();
        wireInteractions();
        syncLiveStateFromService();
        updateClockAndDate();
        refreshTileSubtitles();
        refreshGpsUI();
        refreshOdometerUI();
        refreshBixyUI();
        preloadAppsIntoDrawer();
        ensurePermissionsAndStartService();
        handleToggleIntent(getIntent());
        showPreviousCrashIfAny();
    }

    @SuppressWarnings("deprecation")
    private void applyWakeFlags() {
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            } else {
                getWindow().addFlags(
                        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                );
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleToggleIntent(intent);
    }

    private void handleToggleIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (ACTION_TOGGLE_CLOCK.equals(action)) {
            if (clockModeActive) exitClockMode(); else enterClockMode();
        } else if (ACTION_CLOCK_ON.equals(action)) {
            enterClockMode();
        } else if (ACTION_CLOCK_OFF.equals(action)) {
            TapWakeOverlay.hideAndWake(this);
            exitClockMode();
        } else if (ACTION_OPEN_APPS.equals(action)) {
            openAppsDrawer();
        } else if (ACTION_SET_WINDOW_BRIGHTNESS.equals(action)) {
            float b = intent.getFloatExtra(EXTRA_BRIGHTNESS, -1f);
            if (b >= 0f && b <= 1f) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = Math.max(0.05f, b);
                getWindow().setAttributes(lp);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applySystemBarMode();
        registerGpsReceiver();
        registerWifiUpdateCallback();
        syncLiveStateFromService();
        handler.removeCallbacks(clockRunnable);
        handler.post(clockRunnable);
        refreshTileSubtitles();
        refreshGpsUI();
        refreshOdometerUI();
        refreshBixyUI();
        if (hasLocationPermission()) {
            startTrackerService(null);
        }
        if (pendingInstallAfterPerm && AppUpdater.canInstallPackages(this)) {
            pendingInstallAfterPerm = false;
            AppUpdater.launchInstaller(this);
        } else {
            // Auto-check GitHub when stereo is on Wi-Fi (respects 30-min throttle)
            checkForUpdates(false);
        }
    }

    private void syncLiveStateFromService() {
        lastSpeedKmh = GpsTrackerService.latestSpeedKmh;
        lastAccuracyM = GpsTrackerService.latestAccuracyM;
        lastGpsLocked = GpsTrackerService.latestGpsLocked;
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clockRunnable);
        handler.removeCallbacks(hideHintRunnable);
        handler.removeCallbacks(autoHideBixyRunnable);
        if (bixyWave != null) bixyWave.setMode(0);
        unregisterGpsReceiver();
        unregisterWifiUpdateCallback();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applySystemBarMode();
        }
    }

    @Override
    public void onBackPressed() {
        if (bixyOverlayActive) {
            hideBixyOverlay();
        } else if (overlayApps != null && overlayApps.getVisibility() == View.VISIBLE) {
            closeAppsDrawer();
        } else if (clockModeActive) {
            exitClockMode();
        }
        // Otherwise intentional no-op on HOME launcher
    }

    private final Rect tmpTouchRect = new Rect();

    private boolean isPointInsideView(View v, float rawX, float rawY) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        if (!v.getGlobalVisibleRect(tmpTouchRect)) return false;
        return tmpTouchRect.contains(Math.round(rawX), Math.round(rawY));
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // Instant zero-delay wake on single tap anywhere on the screen while in Clock Mode
        if (clockModeActive && ev != null && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float x = ev.getRawX();
            float y = ev.getRawY();
            if (!isPointInsideView(btnNightStatsToggle, x, y)
                    && !isPointInsideView(btnNightDimToggle, x, y)) {
                exitClockMode();
                TapWakeOverlay.pulseWakeScreen(this, true);
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        // Wake Clock Mode cleanly on hardware Power / Wakeup / Home / Back / Volume buttons
        if (clockModeActive && event.getAction() == KeyEvent.ACTION_DOWN) {
            if (code == KeyEvent.KEYCODE_POWER || code == KeyEvent.KEYCODE_WAKEUP
                    || code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_BACK
                    || code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
                exitClockMode();
                TapWakeOverlay.pulseWakeScreen(this, true);
                if (code == KeyEvent.KEYCODE_BACK) return true;
            }
        }
        if (SwcHelper.notifyIfCapturing(event)) {
            return true;
        }
        if (SwcHelper.handleCustomMapping(this, event)) {
            return true;
        }
        if (SwcHelper.handleStandardSwcKey(this, event)) {
            return true;
        }
        // Always let unknown stereo side/MCU bezel keys pass straight through to the system!
        return super.dispatchKeyEvent(event);
    }

    private void applySystemBarMode() {
        View decor = getWindow().getDecorView();
        if (clockModeActive || TripStore.get(this).isHideStatusBar()) {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        } else {
            // Keep stereo's own top system bar (Back/Home/Recent/Power/Vol+/Vol-) visible & tappable!
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    private void bindViews() {
        tvClock = findViewById(R.id.tv_clock);
        tvDate = findViewById(R.id.tv_date);
        tvGpsStatus = findViewById(R.id.tv_gps_status);
        dotGps = findViewById(R.id.dot_gps);
        dotBixy = findViewById(R.id.dot_bixy);
        tvBixyStatus = findViewById(R.id.tv_bixy_status);
        speedGauge = findViewById(R.id.speed_gauge);

        tvTodayDist = findViewById(R.id.tv_today_dist);
        tvTodayUnit = findViewById(R.id.tv_today_unit);
        tvTodaySub = findViewById(R.id.tv_today_sub);

        tvTripLabel = findViewById(R.id.tv_trip_label);
        tvTripDist = findViewById(R.id.tv_trip_dist);
        tvTripUnit = findViewById(R.id.tv_trip_unit);
        tvTripSub = findViewById(R.id.tv_trip_sub);
        tvTripSummary = findViewById(R.id.tv_trip_summary);

        subAa = findViewById(R.id.sub_android_auto);
        subMaps = findViewById(R.id.sub_maps);
        subMusic = findViewById(R.id.sub_music);
        subBt = findViewById(R.id.sub_bluetooth);
        subSettings = findViewById(R.id.sub_settings);

        overlayClock = findViewById(R.id.overlay_clock);
        clockContent = findViewById(R.id.clock_content);
        tvNightClock = findViewById(R.id.tv_night_clock);
        tvNightDate = findViewById(R.id.tv_night_date);
        tvNightStats = findViewById(R.id.tv_night_stats);
        tvNightHint = findViewById(R.id.tv_night_hint);
        btnNightStatsToggle = findViewById(R.id.btn_night_stats_toggle);
        btnNightDimToggle = findViewById(R.id.btn_night_dim_toggle);

        overlayApps = findViewById(R.id.overlay_apps);
        gridApps = findViewById(R.id.grid_apps);
        tvAppsTitle = findViewById(R.id.tv_apps_title);
        appAdapter = new AppGridAdapter();
        gridApps.setAdapter(appAdapter);

        overlayBixy = findViewById(R.id.overlay_bixy);
        dotBixyOverlay = findViewById(R.id.dot_bixy_overlay);
        tvBixyOverlayState = findViewById(R.id.tv_bixy_overlay_state);
        tvBixyOverlayHeard = findViewById(R.id.tv_bixy_overlay_heard);
        tvBixyOverlayReply = findViewById(R.id.tv_bixy_overlay_reply);
        bixyWave = findViewById(R.id.bixy_wave);

        gpsDotDrawable = makeDotDrawable(Color.parseColor("#F59E0B"));
        bixyDotDrawable = makeDotDrawable(Color.parseColor("#00D4AA"));
        bixyOverlayDotDrawable = makeDotDrawable(Color.parseColor("#00D4AA"));
        dotGps.setBackground(gpsDotDrawable);
        dotBixy.setBackground(bixyDotDrawable);
        dotBixyOverlay.setBackground(bixyOverlayDotDrawable);
    }

    private GradientDrawable makeDotDrawable(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private void wireInteractions() {
        findViewById(R.id.card_speed).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TripStore store = TripStore.get(MainActivity.this);
                boolean next = !store.isUseMph();
                store.setUseMph(next);
                refreshGpsUI();
                refreshOdometerUI();
                Toast.makeText(MainActivity.this,
                        next ? "Switched to mph / miles" : "Switched to km/h / km",
                        Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.pill_gps).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!hasLocationPermission()) {
                    requestAllRuntimePermissions();
                    return;
                }
                LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                boolean gpsOn = lm != null && lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
                if (!gpsOn) {
                    try {
                        startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                    } catch (Exception ignored) {
                    }
                } else {
                    showTripLogDialog();
                }
            }
        });

        // Tap BIXY = Siri-style live voice overlay immediately! Long-press = Settings/ON-OFF dialog
        View pillBixy = findViewById(R.id.pill_bixy);
        pillBixy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerBixyOverlayAndListen();
            }
        });
        pillBixy.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showBixyDialog();
                return true;
            }
        });

        findViewById(R.id.pill_swc).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSwcDialog();
            }
        });

        findViewById(R.id.btn_screen_off).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                enterClockMode();
            }
        });

        findViewById(R.id.btn_apps).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAppsDrawer();
            }
        });

        findViewById(R.id.btn_apps_close).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeAppsDrawer();
            }
        });

        findViewById(R.id.btn_apps_refresh).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tvAppsTitle.setText("All Apps · Refreshing...");
                AppLauncher.preloadAppsAsync(MainActivity.this, new AppLauncher.CacheCallback() {
                    @Override
                    public void onAppsLoaded(final List<AppLauncher.AppEntry> apps) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                updateDrawerList(apps);
                            }
                        });
                    }
                });
            }
        });

        gridApps.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < drawerApps.size()) {
                    AppLauncher.AppEntry entry = drawerApps.get(position);
                    closeAppsDrawer();
                    AppLauncher.launchPackage(MainActivity.this, entry.packageName);
                }
            }
        });

        gridApps.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < drawerApps.size()) {
                    showPinAppDialog(drawerApps.get(position));
                    return true;
                }
                return false;
            }
        });

        // Bixy Animated Overlay controls
        overlayBixy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideBixyOverlay();
            }
        });
        findViewById(R.id.btn_bixy_overlay_close).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideBixyOverlay();
            }
        });
        findViewById(R.id.btn_bixy_overlay_settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideBixyOverlay();
                showBixyDialog();
            }
        });
        findViewById(R.id.btn_bixy_retry).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerBixyOverlayAndListen();
            }
        });
        findViewById(R.id.btn_bixy_sys_mic).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchSystemVoicePopup();
            }
        });

        // Night Clock controls
        overlayClock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exitClockMode();
            }
        });
        btnNightStatsToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nightShowStats = !nightShowStats;
                tvNightStats.setVisibility(nightShowStats ? View.VISIBLE : View.GONE);
                btnNightStatsToggle.setText(nightShowStats ? "CLOCK ONLY" : "SHOW TRIP");
                refreshOdometerUI();
            }
        });
        btnNightDimToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nightUltraDim = !nightUltraDim;
                applyClockBrightness();
                btnNightDimToggle.setText(nightUltraDim ? "DIM: ULTRA" : "DIM: LOW");
            }
        });

        findViewById(R.id.btn_config).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showConfigDialog();
            }
        });

        findViewById(R.id.btn_new_trip).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                promptNewTrip();
            }
        });

        findViewById(R.id.card_today).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTripLogDialog();
            }
        });

        findViewById(R.id.card_trip).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTripLogDialog();
            }
        });

        findViewById(R.id.strip_trips).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTripLogDialog();
            }
        });

        wireTile(R.id.tile_android_auto, AppLauncher.TILE_ANDROID_AUTO, "Android Auto");
        wireTile(R.id.tile_maps, AppLauncher.TILE_MAPS, "Maps");
        wireTile(R.id.tile_music, AppLauncher.TILE_MUSIC, "Music");
        wireTile(R.id.tile_bluetooth, AppLauncher.TILE_BLUETOOTH, "Bluetooth");
        wireTile(R.id.tile_settings, AppLauncher.TILE_SETTINGS, "Settings");
    }

    // --- All Apps Drawer ---

    private void preloadAppsIntoDrawer() {
        List<AppLauncher.AppEntry> cached = AppLauncher.getCachedApps();
        if (cached != null && !cached.isEmpty()) {
            updateDrawerList(cached);
        }
        AppLauncher.preloadAppsAsync(this, new AppLauncher.CacheCallback() {
            @Override
            public void onAppsLoaded(final List<AppLauncher.AppEntry> apps) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        updateDrawerList(apps);
                    }
                });
            }
        });
    }

    private void updateDrawerList(List<AppLauncher.AppEntry> apps) {
        drawerApps.clear();
        drawerApps.addAll(apps);
        appAdapter.notifyDataSetChanged();
        tvAppsTitle.setText("All Apps (" + drawerApps.size() + ")");
    }

    private void openAppsDrawer() {
        if (drawerApps.isEmpty()) {
            updateDrawerList(AppLauncher.listLaunchableApps(this));
        }
        overlayApps.setVisibility(View.VISIBLE);
    }

    private void closeAppsDrawer() {
        overlayApps.setVisibility(View.GONE);
    }

    private void showPinAppDialog(final AppLauncher.AppEntry entry) {
        String[] options = {
                "Open " + entry.label,
                "Pin to Android Auto tile",
                "Pin to Maps tile",
                "Pin to Music tile",
                "Pin to Bluetooth tile",
                "Pin to Settings tile"
        };
        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle(entry.label)
                .setItems(options, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        TripStore store = TripStore.get(MainActivity.this);
                        switch (which) {
                            case 0:
                                closeAppsDrawer();
                                AppLauncher.launchPackage(MainActivity.this, entry.packageName);
                                return;
                            case 1: store.setTilePackage(AppLauncher.TILE_ANDROID_AUTO, entry.packageName); break;
                            case 2: store.setTilePackage(AppLauncher.TILE_MAPS, entry.packageName); break;
                            case 3: store.setTilePackage(AppLauncher.TILE_MUSIC, entry.packageName); break;
                            case 4: store.setTilePackage(AppLauncher.TILE_BLUETOOTH, entry.packageName); break;
                            case 5: store.setTilePackage(AppLauncher.TILE_SETTINGS, entry.packageName); break;
                        }
                        refreshTileSubtitles();
                        Toast.makeText(MainActivity.this, "Pinned " + entry.label, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private class AppGridAdapter extends BaseAdapter {
        private final LayoutInflater inflater = LayoutInflater.from(MainActivity.this);

        @Override
        public int getCount() {
            return drawerApps.size();
        }

        @Override
        public Object getItem(int position) {
            return drawerApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder vh;
            if (convertView == null) {
                convertView = inflater.inflate(R.layout.item_app_drawer, parent, false);
                vh = new ViewHolder();
                vh.icon = convertView.findViewById(R.id.app_icon);
                vh.label = convertView.findViewById(R.id.app_label);
                convertView.setTag(vh);
            } else {
                vh = (ViewHolder) convertView.getTag();
            }
            AppLauncher.AppEntry entry = drawerApps.get(position);
            vh.label.setText(entry.label);
            vh.icon.setImageDrawable(entry.icon);
            return convertView;
        }
    }

    private static final class ViewHolder {
        ImageView icon;
        TextView label;
    }

    // --- Siri-style Animated BIXY Voice Overlay ---

    private void triggerBixyOverlayAndListen() {
        TripStore store = TripStore.get(this);
        if (!store.isBixyEnabled()) {
            store.setBixyEnabled(true);
        }
        if (!hasMicPermission()) {
            showBixyOverlay("MIC PERMISSION NEEDED", "Tap Listen Again after granting microphone", "", 3);
            requestAllRuntimePermissions();
            return;
        }
        showBixyOverlay(
                "BIXY · LISTENING...",
                "Listening — say your command",
                "Try: \"skip track\", \"10 seconds forward\", \"turn on Wi-Fi\", \"open YouTube\"",
                1
        );
        startBixyService(BixyService.ACTION_LISTEN_NOW);
    }

    private void showBixyOverlay(String stateLabel, String heardText, String replyText, int waveMode) {
        handler.removeCallbacks(autoHideBixyRunnable);
        bixyOverlayActive = true;
        overlayBixy.setVisibility(View.VISIBLE);
        tvBixyOverlayState.setText(stateLabel);
        tvBixyOverlayHeard.setText(heardText);
        tvBixyOverlayReply.setText(replyText);
        if (waveMode == 3) {
            bixyOverlayDotDrawable.setColor(Color.parseColor("#EF4444"));
            tvBixyOverlayState.setTextColor(Color.parseColor("#FCA5A5"));
            tvBixyOverlayReply.setTextColor(Color.parseColor("#FCA5A5"));
        } else if (waveMode == 2) {
            bixyOverlayDotDrawable.setColor(Color.parseColor("#F59E0B"));
            tvBixyOverlayState.setTextColor(Color.parseColor("#FCD34D"));
            tvBixyOverlayReply.setTextColor(Color.parseColor("#00D4AA"));
        } else {
            bixyOverlayDotDrawable.setColor(Color.parseColor("#00D4AA"));
            tvBixyOverlayState.setTextColor(Color.parseColor("#00D4AA"));
            tvBixyOverlayReply.setTextColor(Color.parseColor("#00D4AA"));
        }
        bixyWave.setMode(waveMode);
    }

    private void hideBixyOverlay() {
        handler.removeCallbacks(autoHideBixyRunnable);
        bixyOverlayActive = false;
        bixyWave.setMode(0);
        overlayBixy.setVisibility(View.GONE);
    }

    private void handleBixyOverlayBroadcast(Intent intent) {
        String state = intent.getStringExtra(BixyService.EXTRA_STATE);
        String partial = intent.getStringExtra(BixyService.EXTRA_PARTIAL);
        String heard = intent.getStringExtra(BixyService.EXTRA_LAST_HEARD);
        String reply = intent.getStringExtra(BixyService.EXTRA_LAST_REPLY);
        String err = intent.getStringExtra(BixyService.EXTRA_ERROR);
        float rms = intent.getFloatExtra(BixyService.EXTRA_RMS, 0f);

        // Auto-pop overlay if user said "Bixy" hands-free!
        if (BixyService.STATE_ACTIVE.equals(state) && !bixyOverlayActive) {
            showBixyOverlay("BIXY · LISTENING...",
                    (partial != null && !partial.isEmpty()) ? "\"" + partial + "\"" : "Listening — say your command",
                    "", 1);
        }
        if (!bixyOverlayActive) return;

        if (BixyService.STATE_ACTIVE.equals(state)) {
            handler.removeCallbacks(autoHideBixyRunnable);
            bixyWave.setMode(1);
            bixyWave.setRmsDb(rms);
            bixyOverlayDotDrawable.setColor(Color.parseColor("#00D4AA"));
            tvBixyOverlayState.setText("BIXY · LISTENING...");
            tvBixyOverlayState.setTextColor(Color.parseColor("#00D4AA"));
            if (partial != null && !partial.isEmpty()) {
                tvBixyOverlayHeard.setText("\"" + partial + "\"");
            } else if (heard != null && !heard.isEmpty()) {
                tvBixyOverlayHeard.setText("\"" + heard + "\"");
            }
            if (err != null && !err.isEmpty()) {
                tvBixyOverlayReply.setText(err);
                tvBixyOverlayReply.setTextColor(Color.parseColor("#FCD34D"));
            } else if (reply != null && !reply.isEmpty()) {
                tvBixyOverlayReply.setText(reply);
                tvBixyOverlayReply.setTextColor(Color.parseColor("#8C9BB0"));
            }
        } else if (BixyService.STATE_SPEAKING.equals(state)) {
            bixyWave.setMode(2);
            bixyOverlayDotDrawable.setColor(Color.parseColor("#F59E0B"));
            tvBixyOverlayState.setText("BIXY · DONE");
            tvBixyOverlayState.setTextColor(Color.parseColor("#FCD34D"));
            if (heard != null && !heard.isEmpty()) {
                tvBixyOverlayHeard.setText("\"" + heard + "\"");
            }
            if (reply != null && !reply.isEmpty()) {
                tvBixyOverlayReply.setText("✓ " + reply);
                tvBixyOverlayReply.setTextColor(Color.parseColor("#00D4AA"));
            }
            handler.removeCallbacks(autoHideBixyRunnable);
            handler.postDelayed(autoHideBixyRunnable, 2_800L);
        } else if (err != null && !err.isEmpty()) {
            bixyWave.setMode(3);
            bixyOverlayDotDrawable.setColor(Color.parseColor("#EF4444"));
            tvBixyOverlayState.setText("BIXY · CHECK MIC");
            tvBixyOverlayState.setTextColor(Color.parseColor("#FCA5A5"));
            tvBixyOverlayReply.setText(err);
            tvBixyOverlayReply.setTextColor(Color.parseColor("#FCA5A5"));
        } else if (BixyService.STATE_STANDBY.equals(state)) {
            if (reply != null && !reply.isEmpty()) {
                tvBixyOverlayReply.setText(reply);
                handler.removeCallbacks(autoHideBixyRunnable);
                handler.postDelayed(autoHideBixyRunnable, 2_400L);
            }
        }
    }

    /**
     * Fallback Android voice recognition dialog — works on WorldTech/Chinese stereos
     * even when continuous background SpeechRecognizer fails.
     */
    private void launchSystemVoicePopup() {
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak command for Bixy");
            startActivityForResult(intent, REQ_VOICE_FALLBACK);
        } catch (Exception e) {
            Toast.makeText(this, "No voice recognition app found on this stereo.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE_FALLBACK && resultCode == RESULT_OK && data != null) {
            ArrayList<String> res = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (res != null && !res.isEmpty()) {
                String spoken = res.get(0);
                showBixyOverlay("BIXY · RUNNING...", "\"" + spoken + "\"", "Executing...", 2);
                Intent exec = new Intent(this, BixyService.class);
                exec.setAction(BixyService.ACTION_EXEC_TEXT);
                exec.putExtra(BixyService.EXTRA_TEXT, spoken);
                try {
                    startService(exec);
                } catch (Exception ignored) {
                }
            }
        }
    }

    // --- Night / Screen-Off Clock Mode ---

    private void enterClockMode() {
        clockModeActive = true;
        updateClockAndDate();
        refreshOdometerUI();
        overlayClock.setVisibility(View.VISIBLE);
        tvNightStats.setVisibility(nightShowStats ? View.VISIBLE : View.GONE);
        btnNightStatsToggle.setText(nightShowStats ? "CLOCK ONLY" : "SHOW TRIP");
        btnNightDimToggle.setText(nightUltraDim ? "DIM: ULTRA" : "DIM: LOW");
        tvNightHint.setAlpha(1f);
        handler.removeCallbacks(hideHintRunnable);
        handler.postDelayed(hideHintRunnable, 3_500L);
        applyClockBrightness();
        applySystemBarMode();
    }

    private void exitClockMode() {
        clockModeActive = false;
        handler.removeCallbacks(hideHintRunnable);
        overlayClock.setVisibility(View.GONE);
        clockContent.setTranslationX(0f);
        clockContent.setTranslationY(0f);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(lp);
        refreshGpsUI();
        refreshOdometerUI();
        applySystemBarMode();
    }

    private void applyClockBrightness() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = nightUltraDim ? 0.02f : 0.14f;
        getWindow().setAttributes(lp);
    }

    private void applyClockBurnInShift() {
        burnInStep = (burnInStep + 1) % 8;
        float dx = ((burnInStep % 3) - 1) * dp(10);
        float dy = ((burnInStep / 3) - 1) * dp(8);
        clockContent.animate().translationX(dx).translationY(dy).setDuration(800L).start();
    }

    private void wireTile(int viewId, final String tileId, final String tileName) {
        View tile = findViewById(viewId);
        tile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppLauncher.launchTile(MainActivity.this, tileId);
            }
        });
        tile.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showAppPickerDialog(tileId, tileName);
                return true;
            }
        });
    }

    private void updateClockAndDate() {
        Date now = new Date();
        boolean is24 = DateFormat.is24HourFormat(this);
        if (cachedTimeFmt == null || cachedIs24h != is24) {
            cachedIs24h = is24;
            cachedTimeFmt = new SimpleDateFormat(is24 ? "HH:mm" : "h:mm a", Locale.getDefault());
        }
        String timeStr = cachedTimeFmt.format(now);
        String dateStr = cachedDateFmt.format(now);
        tvClock.setText(timeStr);
        tvDate.setText(dateStr);
        if (tvNightClock != null) tvNightClock.setText(timeStr);
        if (tvNightDate != null) tvNightDate.setText(dateStr);
    }

    private void refreshTileSubtitles() {
        subAa.setText(AppLauncher.getTileSubtitle(this, AppLauncher.TILE_ANDROID_AUTO));
        subMaps.setText(AppLauncher.getTileSubtitle(this, AppLauncher.TILE_MAPS));
        subMusic.setText(AppLauncher.getTileSubtitle(this, AppLauncher.TILE_MUSIC));
        subBt.setText(AppLauncher.getTileSubtitle(this, AppLauncher.TILE_BLUETOOTH));
        subSettings.setText(AppLauncher.getTileSubtitle(this, AppLauncher.TILE_SETTINGS));
    }

    private void refreshBixyUI() {
        if (dotBixy == null || tvBixyStatus == null) return;
        boolean enabled = TripStore.get(this).isBixyEnabled();
        String state = BixyService.latestState;

        if (!enabled || BixyService.STATE_OFF.equals(state)) {
            bixyDotDrawable.setColor(Color.parseColor("#64748B"));
            tvBixyStatus.setText("BIXY OFF");
            tvBixyStatus.setTextColor(Color.parseColor("#8C9BB0"));
        } else if (!hasMicPermission() || BixyService.STATE_NO_MIC.equals(state)) {
            bixyDotDrawable.setColor(Color.parseColor("#EF4444"));
            tvBixyStatus.setText("BIXY MIC");
            tvBixyStatus.setTextColor(Color.parseColor("#FCA5A5"));
        } else if (BixyService.STATE_ACTIVE.equals(state) || BixyService.STATE_SPEAKING.equals(state)) {
            bixyDotDrawable.setColor(Color.parseColor("#F59E0B"));
            tvBixyStatus.setText(BixyService.STATE_SPEAKING.equals(state) ? "BIXY..." : "LISTENING");
            tvBixyStatus.setTextColor(Color.parseColor("#FCD34D"));
        } else if (BixyService.STATE_NO_ENGINE.equals(state)) {
            bixyDotDrawable.setColor(Color.parseColor("#F59E0B"));
            tvBixyStatus.setText("BIXY");
            tvBixyStatus.setTextColor(Color.parseColor("#FCD34D"));
        } else {
            bixyDotDrawable.setColor(Color.parseColor("#00D4AA"));
            tvBixyStatus.setText("BIXY");
            tvBixyStatus.setTextColor(Color.parseColor("#F4F7FB"));
        }
    }

    private void refreshGpsUI() {
        TripStore store = TripStore.get(this);
        TripStore.Snapshot s = store.getSnapshot();
        boolean mph = store.isUseMph();
        float avgKmh = TripStore.computeAvgKmh(s.tripMeters, s.tripStartMs, System.currentTimeMillis());
        speedGauge.setSpeed(lastSpeedKmh, avgKmh, s.tripMaxKmh, mph, lastGpsLocked);

        if (!hasLocationPermission()) {
            gpsDotDrawable.setColor(Color.parseColor("#EF4444"));
            tvGpsStatus.setText("GRANT GPS");
            tvGpsStatus.setTextColor(Color.parseColor("#FCA5A5"));
            return;
        }
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        boolean gpsOn = lm != null && lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        if (!gpsOn) {
            gpsDotDrawable.setColor(Color.parseColor("#EF4444"));
            tvGpsStatus.setText("GPS OFF");
            tvGpsStatus.setTextColor(Color.parseColor("#FCA5A5"));
        } else if (lastGpsLocked) {
            gpsDotDrawable.setColor(Color.parseColor("#00D4AA"));
            int acc = lastAccuracyM > 0f ? Math.round(lastAccuracyM) : 0;
            tvGpsStatus.setText(acc > 0 ? "GPS · ±" + acc + "m" : "GPS OK");
            tvGpsStatus.setTextColor(Color.parseColor("#00D4AA"));
        } else {
            gpsDotDrawable.setColor(Color.parseColor("#F59E0B"));
            tvGpsStatus.setText("GPS...");
            tvGpsStatus.setTextColor(Color.parseColor("#FCD34D"));
        }
    }

    private void refreshOdometerUI() {
        TripStore store = TripStore.get(this);
        TripStore.Snapshot s = store.getSnapshot();
        boolean mph = store.isUseMph();
        long nowMs = System.currentTimeMillis();
        String distUnit = mph ? "mi" : "km";
        String speedUnit = mph ? "mph" : "km/h";

        tvTodayDist.setText(TripStore.formatDistance(s.todayMeters, mph));
        tvTodayUnit.setText(distUnit);
        int totalTrips = s.completedTrips.size() + 1;
        int todayMax = TripStore.formatSpeed(s.todayMaxKmh, mph);
        tvTodaySub.setText(totalTrips + (totalTrips == 1 ? " trip" : " trips") + " · Max " + todayMax + " " + speedUnit);

        tvTripLabel.setText("TRIP " + s.tripNumber);
        tvTripDist.setText(TripStore.formatDistance(s.tripMeters, mph));
        tvTripUnit.setText(distUnit);

        long elapsedMin = Math.max(0L, (nowMs - s.tripStartMs) / 60_000L);
        String dur = elapsedMin >= 60
                ? (elapsedMin / 60) + "h " + (elapsedMin % 60) + "m"
                : elapsedMin + "m";
        float avgKmh = TripStore.computeAvgKmh(s.tripMeters, s.tripStartMs, nowMs);
        tvTripSub.setText("Avg " + TripStore.formatSpeed(avgKmh, mph) + " " + speedUnit + " · " + dur);

        speedGauge.setSpeed(lastSpeedKmh, avgKmh, s.tripMaxKmh, mph, lastGpsLocked);

        StringBuilder sb = new StringBuilder();
        for (TripStore.TripRecord r : s.completedTrips) {
            if (sb.length() > 0) sb.append("  •  ");
            float rAvg = TripStore.computeAvgKmh(r.meters, r.startMs, r.endMs);
            sb.append("T").append(r.number).append(": ")
                    .append(TripStore.formatDistance(r.meters, mph)).append(" ").append(distUnit)
                    .append(" (").append(TripStore.formatSpeed(rAvg, mph)).append(" avg)");
        }
        if (sb.length() > 0) sb.append("  •  ");
        sb.append("T").append(s.tripNumber).append(": ")
                .append(TripStore.formatDistance(s.tripMeters, mph)).append(" ").append(distUnit)
                .append(" (").append(TripStore.formatSpeed(avgKmh, mph)).append(" avg)");
        String summary = sb.toString();
        if (!summary.equals(lastTripSummaryText)) {
            lastTripSummaryText = summary;
            tvTripSummary.setText(summary);
        }

        if (tvNightStats != null && nightShowStats) {
            tvNightStats.setText(
                    TripStore.formatSpeed(lastSpeedKmh, mph) + " " + speedUnit
                            + "  ·  Today " + TripStore.formatDistance(s.todayMeters, mph) + " " + distUnit
                            + "  ·  T" + s.tripNumber + " " + TripStore.formatDistance(s.tripMeters, mph) + " " + distUnit
                            + " (Avg " + TripStore.formatSpeed(avgKmh, mph) + ")"
            );
        }
    }

    private void promptNewTrip() {
        TripStore.Snapshot s = TripStore.get(this).getSnapshot();
        boolean mph = TripStore.get(this).isUseMph();
        String u = mph ? "mi" : "km";
        if (s.tripMeters < 500.0) {
            startTrackerService(GpsTrackerService.ACTION_NEW_TRIP);
            Toast.makeText(this, "Trip " + s.tripNumber + " reset to 0.0 " + u, Toast.LENGTH_SHORT).show();
            return;
        }
        String dist = TripStore.formatDistance(s.tripMeters, mph);
        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Start New Trip?")
                .setMessage("Save Trip " + s.tripNumber + " (" + dist + " " + u + ") to today's log and start Trip "
                        + (s.tripNumber + 1) + " from 0.0 " + u + "?\n\nToday's total will keep counting.")
                .setPositiveButton("Start Trip " + (s.tripNumber + 1), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        startTrackerService(GpsTrackerService.ACTION_NEW_TRIP);
                        refreshOdometerUI();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTripLogDialog() {
        TripStore store = TripStore.get(this);
        TripStore.Snapshot s = store.getSnapshot();
        boolean mph = store.isUseMph();
        long nowMs = System.currentTimeMillis();
        String u = mph ? "mi" : "km";
        String su = mph ? "mph" : "km/h";
        SimpleDateFormat tf = new SimpleDateFormat("HH:mm", Locale.getDefault());

        long totalElapsedMs = 0L;
        for (TripStore.TripRecord r : s.completedTrips) {
            if (r.endMs > r.startMs) totalElapsedMs += (r.endMs - r.startMs);
        }
        if (s.tripMeters >= 20.0 && nowMs > s.tripStartMs) {
            totalElapsedMs += (nowMs - s.tripStartMs);
        }
        float todayAvgKmh = totalElapsedMs >= 10_000L
                ? TripStore.computeAvgKmh(s.todayMeters, 1L, 1L + totalElapsedMs)
                : 0f;

        StringBuilder sb = new StringBuilder();
        sb.append("Date: ").append(s.date).append("\n");
        sb.append("Today Total: ").append(TripStore.formatDistance(s.todayMeters, mph)).append(" ").append(u)
                .append("  ·  Avg ").append(TripStore.formatSpeed(todayAvgKmh, mph)).append(" ").append(su)
                .append("  ·  Max ").append(TripStore.formatSpeed(s.todayMaxKmh, mph)).append(" ").append(su).append("\n");
        sb.append("────────────────────────────\n");

        for (TripStore.TripRecord r : s.completedTrips) {
            String startStr = r.startMs > 0 ? tf.format(new Date(r.startMs)) : "--:--";
            String endStr = r.endMs > 0 ? tf.format(new Date(r.endMs)) : "--:--";
            float rAvg = TripStore.computeAvgKmh(r.meters, r.startMs, r.endMs);
            sb.append("Trip ").append(r.number).append("   ")
                    .append(TripStore.formatDistance(r.meters, mph)).append(" ").append(u)
                    .append("   Avg ").append(TripStore.formatSpeed(rAvg, mph)).append(" ").append(su)
                    .append("   (").append(startStr).append(" → ").append(endStr)
                    .append(", max ").append(TripStore.formatSpeed(r.maxKmh, mph)).append(")\n");
        }
        String curStart = s.tripStartMs > 0 ? tf.format(new Date(s.tripStartMs)) : "--:--";
        float curAvg = TripStore.computeAvgKmh(s.tripMeters, s.tripStartMs, nowMs);
        sb.append("Trip ").append(s.tripNumber).append("   ")
                .append(TripStore.formatDistance(s.tripMeters, mph)).append(" ").append(u)
                .append("   Avg ").append(TripStore.formatSpeed(curAvg, mph)).append(" ").append(su)
                .append("   (").append(curStart).append(" → live, max ")
                .append(TripStore.formatSpeed(s.tripMaxKmh, mph)).append(")");

        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Today's Trips")
                .setMessage(sb.toString())
                .setPositiveButton("New Trip", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        promptNewTrip();
                    }
                })
                .setNeutralButton("Reset Day", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        confirmResetDay();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void confirmResetDay() {
        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Reset Today's Total?")
                .setMessage("Clear Today's total distance and all recorded trips for today?")
                .setPositiveButton("Reset", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        startTrackerService(GpsTrackerService.ACTION_RESET_DAY);
                        refreshOdometerUI();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showAppPickerDialog(final String tileId, final String tileName) {
        final List<AppLauncher.AppEntry> apps = AppLauncher.listLaunchableApps(this);
        String[] labels = new String[apps.size() + 1];
        labels[0] = "Auto-detect (Default)";
        for (int i = 0; i < apps.size(); i++) {
            labels[i + 1] = apps.get(i).label + "\n" + apps.get(i).packageName;
        }
        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Assign App for " + tileName)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            TripStore.get(MainActivity.this).setTilePackage(tileId, null);
                        } else {
                            TripStore.get(MainActivity.this).setTilePackage(tileId, apps.get(which - 1).packageName);
                        }
                        refreshTileSubtitles();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showSwcDialog() {
        final int[] lastKey = {-1};
        final int[] lastScan = {-1};
        final String[] lastName = {"Press any steering button..."};

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        container.setPadding(pad, dp(10), pad, dp(8));

        final TextView tvStatus = new TextView(this);
        boolean accOn = SwcHelper.isAccessibilityEnabled(this);
        int mapCount = TripStore.get(this).countSwcMappings();
        tvStatus.setTextColor(accOn ? Color.parseColor("#00D4AA") : Color.parseColor("#F59E0B"));
        tvStatus.setTextSize(13f);
        tvStatus.setText("Global SWC Service: " + (accOn ? "ACTIVE" : "OFF (works on home screen only)")
                + "\nSaved button remaps: " + mapCount);
        container.addView(tvStatus);

        final TextView tvCaptured = new TextView(this);
        tvCaptured.setTextColor(Color.parseColor("#F4F7FB"));
        tvCaptured.setTextSize(15f);
        tvCaptured.setPadding(0, dp(14), 0, dp(14));
        tvCaptured.setText("WAITING FOR BUTTON PRESS...\nPress Vol+, Vol-, Next, Prev, or Mode on your steering wheel or side panel.");
        container.addView(tvCaptured);

        TextView tvHelp = new TextView(this);
        tvHelp.setTextColor(Color.parseColor("#8C9BB0"));
        tvHelp.setTextSize(12f);
        tvHelp.setText("If side buttons or steering wheel keys don't appear here:\n"
                + "• Open 'Car Settings' (in All Apps) → Factory Settings (PIN: 8888 / 1234 / 3368 / 1617).\n"
                + "• Check 'Panel/Touch Key Learning' for left bezel buttons and 'SWC / CANBUS Type' for steering wheel.\n"
                + "• Run diagnose_swc.sh over ADB to capture raw kernel events.");
        container.addView(tvHelp);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(container);

        final AlertDialog dialog = new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Steering Wheel & Side Buttons")
                .setView(scroll)
                .setPositiveButton("Map Last Button", null)
                .setNeutralButton(accOn ? "Clear Remaps" : "Enable Service", null)
                .setNegativeButton("Close", null)
                .create();

        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (lastKey[0] <= 0 && lastScan[0] <= 0) {
                            Toast.makeText(MainActivity.this,
                                    "Press a button first!", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        showSwcActionPicker(lastKey[0], lastScan[0], lastName[0]);
                    }
                });

                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (SwcHelper.isAccessibilityEnabled(MainActivity.this)) {
                            TripStore.get(MainActivity.this).clearAllSwcMappings();
                            Toast.makeText(MainActivity.this, "Cleared all SWC remaps", Toast.LENGTH_SHORT).show();
                            dialog.dismiss();
                        } else {
                            try {
                                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                            } catch (Exception e) {
                                Toast.makeText(MainActivity.this,
                                        "Enable DriveLite Steering Wheel Controls in Accessibility",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    }
                });
            }
        });

        SwcHelper.setCaptureListener(new SwcHelper.KeyCaptureListener() {
            @Override
            public void onKeyCaptured(final int keyCode, final int scanCode,
                                      final String keyName, final String deviceName) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        lastKey[0] = keyCode;
                        lastScan[0] = scanCode;
                        lastName[0] = keyName;
                        TripStore st = TripStore.get(MainActivity.this);
                        String existing = st.getSwcActionByKeyCode(keyCode);
                        if (existing == null) existing = st.getSwcActionByScanCode(scanCode);
                        String mapTxt = existing != null
                                ? SwcHelper.labelForAction(existing)
                                : "Standard / Unmapped";
                        tvCaptured.setText("CAPTURED: " + keyName
                                + "\nkeyCode=" + keyCode + "  ·  scanCode=" + scanCode
                                + "\ndevice: " + deviceName
                                + "\ncurrent action: " + mapTxt);
                    }
                });
            }
        });

        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                SwcHelper.setCaptureListener(null);
            }
        });

        dialog.show();
    }

    private void showSwcActionPicker(final int keyCode, final int scanCode, final String keyName) {
        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Bind " + keyName + " (scan " + scanCode + ")")
                .setItems(SwcHelper.ACTION_LABELS, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String actionId = SwcHelper.ACTION_IDS[which];
                        TripStore st = TripStore.get(MainActivity.this);
                        if (keyCode > 0 && keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                            st.setSwcActionByKeyCode(keyCode, actionId);
                        } else if (scanCode > 0) {
                            st.setSwcActionByScanCode(scanCode, actionId);
                        }
                        Toast.makeText(MainActivity.this,
                                "Mapped " + keyName + " → " + SwcHelper.ACTION_LABELS[which],
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void toggleBixyEnabled() {
        TripStore store = TripStore.get(this);
        boolean next = !store.isBixyEnabled();
        store.setBixyEnabled(next);
        if (next) {
            if (!hasMicPermission()) {
                requestAllRuntimePermissions();
            }
            startBixyService(BixyService.ACTION_START);
            Toast.makeText(this, "Bixy turned ON (always listening)", Toast.LENGTH_SHORT).show();
        } else {
            startBixyService(BixyService.ACTION_STOP);
            Toast.makeText(this, "Bixy turned OFF", Toast.LENGTH_SHORT).show();
        }
        refreshBixyUI();
    }

    private void showBixyDialog() {
        final TripStore store = TripStore.get(this);
        boolean on = store.isBixyEnabled();
        boolean greetOn = store.isBixyGreetingEnabled();
        boolean repliesOn = store.isBixyVoiceRepliesEnabled();
        boolean micOk = hasMicPermission();
        boolean mediaOk = BixyMediaListenerService.isAccessEnabled(this);
        boolean writeOk = Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(this);

        String heard = BixyService.latestHeard.isEmpty() ? "—" : "\"" + BixyService.latestHeard + "\"";
        String reply = BixyService.latestReply.isEmpty() ? "—" : BixyService.latestReply;

        String[] items = {
                "Bixy Always-On Assistant: " + (on ? "ON" : "OFF"),
                "Startup Welcome Chime: " + (greetOn ? "ON" : "OFF"),
                "Spoken Voice Replies: " + (repliesOn ? "ON" : "OFF"),
                "Ask Bixy Now (Animated Wave)",
                "Use System Mic Popup (Compatibility)",
                "Replay Welcome Greeting",
                "Microphone Permission: " + (micOk ? "Granted ✓" : "TAP TO GRANT"),
                "Android Auto Media Access: " + (mediaOk ? "Enabled ✓" : "TAP TO ENABLE (+10s / skip)"),
                "System Brightness Control: " + (writeOk ? "Enabled ✓" : "TAP TO ALLOW"),
                "View Voice Commands List"
        };

        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Bixy · Last: " + heard)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        switch (which) {
                            case 0:
                                toggleBixyEnabled();
                                break;
                            case 1:
                                store.setBixyGreetingEnabled(!store.isBixyGreetingEnabled());
                                Toast.makeText(MainActivity.this,
                                        store.isBixyGreetingEnabled() ? "Startup greeting ON" : "Startup greeting OFF",
                                        Toast.LENGTH_SHORT).show();
                                break;
                            case 2:
                                store.setBixyVoiceRepliesEnabled(!store.isBixyVoiceRepliesEnabled());
                                Toast.makeText(MainActivity.this,
                                        store.isBixyVoiceRepliesEnabled() ? "Voice replies ON" : "Voice replies muted",
                                        Toast.LENGTH_SHORT).show();
                                break;
                            case 3:
                                triggerBixyOverlayAndListen();
                                break;
                            case 4:
                                launchSystemVoicePopup();
                                break;
                            case 5:
                                startBixyService(BixyService.ACTION_GREET_NOW);
                                break;
                            case 6:
                                requestAllRuntimePermissions();
                                break;
                            case 7:
                                try {
                                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                                } catch (Exception e) {
                                    Toast.makeText(MainActivity.this,
                                            "Enable 'Bixy Media Control' in Notification Access",
                                            Toast.LENGTH_LONG).show();
                                }
                                break;
                            case 8:
                                if (Build.VERSION.SDK_INT >= 23) {
                                    try {
                                        Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                                        i.setData(Uri.parse("package:" + getPackageName()));
                                        startActivity(i);
                                    } catch (Exception ignored) {
                                    }
                                }
                                break;
                            case 9:
                                showBixyCommandsHelp(reply);
                                break;
                        }
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showBixyCommandsHelp(String lastReply) {
        String msg = "Say \"Bixy\" + command (works even inside Android Auto!):\n\n"
                + "• MUSIC & ANDROID AUTO\n"
                + "  - \"Bixy change track\" / \"skip track\" / \"next song\"\n"
                + "  - \"Bixy previous track\" / \"last song\"\n"
                + "  - \"Bixy 10 seconds forward\" / \"reverse 10 seconds\"\n"
                + "  - \"Bixy pause\" / \"play\"\n\n"
                + "• STEREO CONTROLS\n"
                + "  - \"Bixy turn on Wi-Fi\" / \"turn off Wi-Fi\"\n"
                + "  - \"Bixy turn on Bluetooth\" / \"turn off Bluetooth\"\n"
                + "  - \"Bixy brightness up / down / 60 percent\"\n"
                + "  - \"Bixy volume up / down / mute / 50 percent\"\n\n"
                + "• APPS, CAR & LAUNCHER\n"
                + "  - \"Bixy open YouTube / Car Settings / BlackHole / Maps\"\n"
                + "  - \"Bixy open all apps\" · \"Bixy screen off\" · \"wake up\"\n"
                + "  - \"Bixy what is my speed / today distance / average speed\"\n"
                + "  - \"Bixy new trip\" · \"Bixy turn off Bixy\"\n\n"
                + "Last reply: " + lastReply;
        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Bixy Voice Commands")
                .setMessage(msg)
                .setPositiveButton("Listen Now", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        triggerBixyOverlayAndListen();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showConfigDialog() {
        final TripStore store = TripStore.get(this);
        boolean mph = store.isUseMph();
        int autoMin = store.getAutoTripMinutes();
        String autoTxt = autoMin == 0 ? "Off (manual only)" : autoMin + " min idle";
        boolean hideBar = store.isHideStatusBar();
        boolean tapWake = store.isTapToWakeEnabled();
        boolean overlayOk = TapWakeOverlay.canDrawOverlays(this);
        String tapWakeTxt = !tapWake ? "OFF"
                : (overlayOk ? "ON (Any App + Power)" : "ON (Grant Overlay for AA/Power)");

        String[] items = {
                "Check for Updates (v" + AppUpdater.getCurrentVersion(this) + ")",
                "Bixy Voice Assistant: " + (store.isBixyEnabled() ? "ON" : "OFF"),
                "All Apps Drawer",
                "Screen Off (Show Clock)",
                "1-Tap Screen Wake: " + tapWakeTxt,
                "Top System Bar: " + (hideBar ? "Hidden" : "Visible (Recommended)"),
                "Units: " + (mph ? "mph / miles" : "km/h / km"),
                "Auto New Trip: " + autoTxt,
                "Steering Wheel & Side Buttons (SWC)",
                "Set as Default Home Launcher",
                "Reset Today's Distance",
                "Open Android System Settings"
        };

        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("DriveLite Settings")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        switch (which) {
                            case 0: checkForUpdates(true); break;
                            case 1: showBixyDialog(); break;
                            case 2: openAppsDrawer(); break;
                            case 3: enterClockMode(); break;
                            case 4: toggleTapToWake(); break;
                            case 5:
                                store.setHideStatusBar(!store.isHideStatusBar());
                                applySystemBarMode();
                                break;
                            case 6:
                                store.setUseMph(!store.isUseMph());
                                refreshGpsUI();
                                refreshOdometerUI();
                                break;
                            case 7: showAutoTripPicker(); break;
                            case 8: showSwcDialog(); break;
                            case 9: openHomeChooser(); break;
                            case 10: confirmResetDay(); break;
                            case 11: AppLauncher.launchTile(MainActivity.this, AppLauncher.TILE_SETTINGS); break;
                        }
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void toggleTapToWake() {
        final TripStore store = TripStore.get(this);
        boolean next = !store.isTapToWakeEnabled();
        if (!next) {
            store.setTapToWakeEnabled(false);
            TapWakeOverlay.hideSilently(this);
            Toast.makeText(this, "1-Tap Screen Wake turned OFF", Toast.LENGTH_SHORT).show();
            return;
        }
        store.setTapToWakeEnabled(true);
        if (Build.VERSION.SDK_INT >= 23 && !TapWakeOverlay.canDrawOverlays(this)) {
            new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                    .setTitle("Enable 1-Tap Wake Over All Apps")
                    .setMessage("1-Tap Wake already works inside DriveLite Clock Mode.\n\n"
                            + "To wake with a single tap after pressing Power or while using Android Auto/Maps, "
                            + "allow \"Display over other apps\" for DriveLite.\n\n"
                            + "Tip: Press Power once for dark 1-Tap Wake standby. Press Power again to really sleep.")
                    .setPositiveButton("Allow Overlay", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            try {
                                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:" + getPackageName()));
                                startActivity(i);
                            } catch (Exception e) {
                                Toast.makeText(MainActivity.this,
                                        "Open Settings -> Apps -> DriveLite -> Display over other apps",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    })
                    .setNegativeButton("Later", null)
                    .show();
        } else {
            Toast.makeText(this,
                    "1-Tap Screen Wake ON · Single tap wakes screen (press Power twice to sleep)",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showAutoTripPicker() {
        final int[] vals = {0, 10, 20, 30, 60};
        String[] labels = {
                "Off (only reset manually)",
                "After 10 minutes parked/off",
                "After 20 minutes parked/off (default)",
                "After 30 minutes parked/off",
                "After 60 minutes parked/off"
        };
        new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Auto-Start New Trip")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        TripStore.get(MainActivity.this).setAutoTripMinutes(vals[which]);
                        Toast.makeText(MainActivity.this,
                                vals[which] == 0 ? "Auto new trip disabled"
                                        : "New trip auto-starts after " + vals[which] + " min idle",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void openHomeChooser() {
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        } catch (Exception e) {
            Intent selector = new Intent(Intent.ACTION_MAIN);
            selector.addCategory(Intent.CATEGORY_HOME);
            selector.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(selector);
            } catch (Exception ignored) {
            }
        }
    }

    private boolean hasLocationPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasMicPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void ensurePermissionsAndStartService() {
        TripStore store = TripStore.get(this);
        boolean needLoc = Build.VERSION.SDK_INT >= 23 && !hasLocationPermission();
        boolean needMic = Build.VERSION.SDK_INT >= 23 && store.isBixyEnabled() && !hasMicPermission() && !store.wasBixyMicAsked();

        if (needLoc || needMic) {
            if (needMic) store.setBixyMicAsked(true);
            requestAllRuntimePermissions();
        } else {
            if (hasLocationPermission()) startTrackerService(null);
            if (store.isBixyEnabled() || store.isBixyGreetingEnabled()) {
                startBixyService(BixyService.ACTION_GREET_IF_DUE);
            }
        }
    }

    private void requestAllRuntimePermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        ArrayList<String> perms = new ArrayList<>();
        if (!hasLocationPermission()) {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
            perms.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (!hasMicPermission()) {
            perms.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        if (!perms.isEmpty()) {
            requestPermissions(perms.toArray(new String[0]), REQ_PERMISSIONS);
        } else {
            if (hasLocationPermission()) startTrackerService(null);
            startBixyService(BixyService.ACTION_GREET_IF_DUE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            refreshGpsUI();
            refreshBixyUI();
            if (hasLocationPermission()) startTrackerService(null);
            TripStore store = TripStore.get(this);
            if (store.isBixyEnabled() || store.isBixyGreetingEnabled()) {
                startBixyService(BixyService.ACTION_GREET_IF_DUE);
            }
        }
    }

    private void startTrackerService(String action) {
        if (action == null && !hasLocationPermission()) return;
        Intent svc = new Intent(this, GpsTrackerService.class);
        if (action != null) svc.setAction(action);
        try {
            if (Build.VERSION.SDK_INT >= 26 && hasLocationPermission()) {
                startForegroundService(svc);
            } else if (action != null) {
                if (GpsTrackerService.ACTION_NEW_TRIP.equals(action)) {
                    TripStore.get(this).startNewTrip();
                } else if (GpsTrackerService.ACTION_RESET_DAY.equals(action)) {
                    TripStore.get(this).resetDay();
                }
                refreshOdometerUI();
            }
        } catch (Exception ignored) {
        }
    }

    private void startBixyService(String action) {
        Intent svc = new Intent(this, BixyService.class);
        if (action != null) svc.setAction(action);
        try {
            boolean isStop = BixyService.ACTION_STOP.equals(action);
            if (!isStop && Build.VERSION.SDK_INT >= 26 && hasMicPermission()) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (Exception ignored) {
        }
    }

    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    String trace = sw.toString();
                    if (trace.length() > 3000) trace = trace.substring(0, 3000);
                    FileOutputStream fos = openFileOutput("last_crash.txt", Context.MODE_PRIVATE);
                    fos.write(trace.getBytes("UTF-8"));
                    fos.close();
                } catch (Exception ignored) {
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    private void showPreviousCrashIfAny() {
        try {
            File f = new File(getFilesDir(), "last_crash.txt");
            if (!f.exists() || f.length() == 0) return;
            byte[] buf = new byte[(int) Math.min(f.length(), 4096)];
            FileInputStream fis = new FileInputStream(f);
            int n = fis.read(buf);
            fis.close();
            f.delete();
            if (n <= 0) return;
            final String trace = new String(buf, 0, n, "UTF-8");
            new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                    .setTitle("Previous Crash Details")
                    .setMessage(trace)
                    .setPositiveButton("OK", null)
                    .show();
        } catch (Exception ignored) {
        }
    }

    private void registerGpsReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(GpsTrackerService.ACTION_GPS_UPDATE);
        filter.addAction(BixyService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(gpsReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(gpsReceiver, filter);
        }
        receiverRegistered = true;
    }

    private void unregisterGpsReceiver() {
        if (!receiverRegistered) return;
        try {
            unregisterReceiver(gpsReceiver);
        } catch (Exception ignored) {
        }
        receiverRegistered = false;
    }

    private void registerWifiUpdateCallback() {
        if (wifiCallbackRegistered || Build.VERSION.SDK_INT < 23) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            wifiCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                checkForUpdates(false);
                            }
                        }
                    }, 1_500L);
                }
            };
            cm.registerNetworkCallback(req, wifiCallback);
            wifiCallbackRegistered = true;
        } catch (Exception ignored) {
        }
    }

    private void unregisterWifiUpdateCallback() {
        if (!wifiCallbackRegistered || wifiCallback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(wifiCallback);
        } catch (Exception ignored) {
        }
        wifiCallbackRegistered = false;
        wifiCallback = null;
    }

    private void checkForUpdates(final boolean manual) {
        if (manual) {
            Toast.makeText(this, "Checking GitHub for updates...", Toast.LENGTH_SHORT).show();
        }
        AppUpdater.checkForUpdate(this, manual, new AppUpdater.CheckCallback() {
            @Override
            public void onUpdateAvailable(AppUpdater.UpdateInfo info) {
                if (isFinishing() || isDestroyed()) return;
                if (updateDialogShowing && !manual) return;
                // Don't interrupt Night Clock Mode unless user manually asked
                if (clockModeActive && !manual) return;
                showUpdateDialog(info);
            }

            @Override
            public void onUpToDate(String currentVersion) {
                if (manual && !isFinishing()) {
                    Toast.makeText(MainActivity.this,
                            "You're up to date (v" + currentVersion + ")",
                            Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(String message) {
                if (manual && !isFinishing()) {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void showUpdateDialog(final AppUpdater.UpdateInfo info) {
        updateDialogShowing = true;

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        container.setPadding(pad, dp(10), pad, dp(8));

        TextView tvMeta = new TextView(this);
        tvMeta.setTextColor(Color.parseColor("#00D4AA"));
        tvMeta.setTextSize(13f);
        tvMeta.setText("Current: v" + info.currentVersion + "   →   New: v" + info.latestVersion);
        container.addView(tvMeta);

        TextView tvHeader = new TextView(this);
        tvHeader.setTextColor(Color.parseColor("#8C9BB0"));
        tvHeader.setTextSize(11f);
        tvHeader.setPadding(0, dp(12), 0, dp(4));
        tvHeader.setText("WHAT'S NEW (CHANGELOG)");
        container.addView(tvHeader);

        TextView tvLog = new TextView(this);
        tvLog.setTextColor(Color.parseColor("#F4F7FB"));
        tvLog.setTextSize(13f);
        tvLog.setLineSpacing(dp(2), 1.0f);
        tvLog.setText(info.changelog);
        container.addView(tvLog);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(container);

        AlertDialog dialog = new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Update Available · " + info.latestTag)
                .setView(scroll)
                .setPositiveButton("Update Now", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        startUpdateDownload(info);
                    }
                })
                .setNeutralButton("Skip", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        TripStore.get(MainActivity.this).setSkippedUpdateVersion(info.latestTag);
                    }
                })
                .setNegativeButton("Later", null)
                .create();

        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                updateDialogShowing = false;
            }
        });
        dialog.show();
    }

    private void startUpdateDownload(final AppUpdater.UpdateInfo info) {
        final AppUpdater.CancelToken token = new AppUpdater.CancelToken();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(14), pad, dp(10));

        final TextView tvProg = new TextView(this);
        tvProg.setTextColor(Color.parseColor("#F4F7FB"));
        tvProg.setTextSize(14f);
        tvProg.setText("Connecting to GitHub...");
        box.addView(tvProg);

        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        pb.setLayoutParams(lp);
        pb.setMax(100);
        pb.setIndeterminate(true);
        box.addView(pb);

        final AlertDialog dlDialog = new AlertDialog.Builder(this, R.style.DarkDialogTheme)
                .setTitle("Downloading " + info.latestTag)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        token.cancelled = true;
                    }
                })
                .create();
        dlDialog.show();

        AppUpdater.downloadApk(this, info, token, new AppUpdater.DownloadCallback() {
            @Override
            public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                if (percent >= 0) {
                    pb.setIndeterminate(false);
                    pb.setProgress(percent);
                    tvProg.setText(percent + "%  (" + (downloadedBytes / 1024) + " / " + (totalBytes / 1024) + " KB)");
                } else {
                    pb.setIndeterminate(true);
                    tvProg.setText("Downloaded " + (downloadedBytes / 1024) + " KB...");
                }
            }

            @Override
            public void onComplete(java.io.File apkFile) {
                try { dlDialog.dismiss(); } catch (Exception ignored) {}
                if (!AppUpdater.canInstallPackages(MainActivity.this)) {
                    pendingInstallAfterPerm = true;
                    new AlertDialog.Builder(MainActivity.this, R.style.DarkDialogTheme)
                            .setTitle("Allow Installing Update")
                            .setMessage("Enable \"Allow from this source\" for DriveLite so it can install "
                                    + info.latestTag + " directly.")
                            .setPositiveButton("Open Settings", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int which) {
                                    AppUpdater.openInstallPermissionSettings(MainActivity.this);
                                }
                            })
                            .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int which) {
                                    pendingInstallAfterPerm = false;
                                }
                            })
                            .show();
                    return;
                }
                if (!AppUpdater.launchInstaller(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "Could not open installer. Please install manually from GitHub.",
                            Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onError(String message) {
                try { dlDialog.dismiss(); } catch (Exception ignored) {}
                Toast.makeText(MainActivity.this, "Update failed: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
