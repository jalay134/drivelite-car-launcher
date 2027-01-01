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
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Full-screen native Material 3 Trip Details screen matching the ride-summary aesthetic:
 * Interactive dark-mode OpenStreetMap Canvas map + glowing route + floating FABs +
 * overlapping rounded bottom sheet + Route Details timeline + Distance hero + Avg/Max/Time KPIs.
 */
public class TripDetailActivity extends Activity {
    public static final String EXTRA_TRIP_JSON = "trip_json";

    private Models.Trip trip;
    private TextView tvTitle;
    private TextView tvStartName;
    private TextView tvEndName;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF0E1626);
        getWindow().setNavigationBarColor(M3.BG);

        try {
            String raw = getIntent().getStringExtra(EXTRA_TRIP_JSON);
            if (raw != null) trip = Models.Trip.fromJson(new JSONObject(raw));
        } catch (Exception ignored) {}

        if (trip == null) {
            finish();
            return;
        }

        SimpleDateFormat df = new SimpleDateFormat("EEE, d MMM · hh:mm a", Locale.getDefault());
        SimpleDateFormat tf = new SimpleDateFormat("hh:mm a", Locale.getDefault());

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(M3.BG);
        scroll.setFillViewport(true);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(M3.BG);
        scroll.addView(page);

        // Top interactive native OpenStreetMap route map
        FrameLayout mapContainer = new FrameLayout(this);
        final OsmRouteMapView mapView = new OsmRouteMapView(this);
        mapView.setTrip(trip);
        mapContainer.addView(mapView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 315)));

        // Floating Back FAB
        ImageView btnBack = makeFloatingIcon(R.drawable.ic_back);
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(M3.dp(this, 44), M3.dp(this, 44), Gravity.TOP | Gravity.START);
        backLp.setMargins(M3.dp(this, 16), M3.dp(this, 16), 0, 0);
        mapContainer.addView(btnBack, backLp);

        // Floating Share FAB
        ImageView btnShareTop = makeFloatingIcon(R.drawable.ic_share);
        btnShareTop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shareTrip(); }
        });
        FrameLayout.LayoutParams shLp = new FrameLayout.LayoutParams(M3.dp(this, 44), M3.dp(this, 44), Gravity.TOP | Gravity.END);
        shLp.setMargins(0, M3.dp(this, 16), M3.dp(this, 16), 0);
        mapContainer.addView(btnShareTop, shLp);

        // Floating Re-center FAB
        ImageView btnRecenter = makeFloatingIcon(R.drawable.ic_recenter);
        btnRecenter.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { mapView.recenter(); }
        });
        FrameLayout.LayoutParams rcLp = new FrameLayout.LayoutParams(M3.dp(this, 42), M3.dp(this, 42), Gravity.BOTTOM | Gravity.END);
        rcLp.setMargins(0, 0, M3.dp(this, 16), M3.dp(this, 42));
        mapContainer.addView(btnRecenter, rcLp);

        page.addView(mapContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 315)));

        // Overlapping rounded Material 3 sheet body
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(M3.topSheetBg(this, M3.BG, 28f));
        sheet.setPadding(M3.dp(this, 20), M3.dp(this, 12), M3.dp(this, 20), M3.dp(this, 28));
        LinearLayout.LayoutParams sheetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sheetLp.topMargin = -M3.dp(this, 28);
        page.addView(sheet, sheetLp);

        // Sheet drag handle pill
        View handle = new View(this);
        handle.setBackground(M3.pillBg(this, 0xFF334155, 999f));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(M3.dp(this, 38), M3.dp(this, 4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.bottomMargin = M3.dp(this, 16);
        sheet.addView(handle, hLp);

        // Title row + Synced pill
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        tvTitle = M3.label(this, trip.title, 26f, M3.TEXT, true);
        titleCol.addView(tvTitle);
        TextView tvDate = M3.label(this, df.format(new Date(trip.startMs)), 13.5f, M3.MUTED, false);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = M3.dp(this, 3);
        titleCol.addView(tvDate, dLp);
        titleRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView syncedChip = M3.pillChip(this, "✓ SYNCED", M3.SUCCESS, M3.SUCCESS_CONT);
        titleRow.addView(syncedChip);
        sheet.addView(titleRow);

        // Route Details section
        TextView secLabel = M3.label(this, "ROUTE DETAILS", 11f, M3.SUBTLE, true);
        secLabel.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.topMargin = M3.dp(this, 22);
        secLp.bottomMargin = M3.dp(this, 12);
        sheet.addView(secLabel, secLp);

        LinearLayout timelineCard = new LinearLayout(this);
        timelineCard.setOrientation(LinearLayout.VERTICAL);
        timelineCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 20f));
        timelineCard.setPadding(M3.dp(this, 16), M3.dp(this, 16), M3.dp(this, 16), M3.dp(this, 16));

        tvStartName = M3.label(this, trip.displayStart(), 15.5f, M3.TEXT, true);
        timelineCard.addView(buildStopRow(0xFF22C55E, tvStartName, tf.format(new Date(trip.startMs)), "start", true));

        View connector = new View(this);
        connector.setBackgroundColor(0xFF334155);
        LinearLayout.LayoutParams connLp = new LinearLayout.LayoutParams(M3.dp(this, 2), M3.dp(this, 22));
        connLp.setMargins(M3.dp(this, 9), M3.dp(this, 2), 0, M3.dp(this, 2));
        timelineCard.addView(connector, connLp);

        tvEndName = M3.label(this, trip.displayEnd(), 15.5f, M3.TEXT, true);
        timelineCard.addView(buildStopRow(0xFFEF4444, tvEndName, tf.format(new Date(trip.endMs)), "end", false));
        sheet.addView(timelineCard);

        // Hero Distance Card (matches user's uploaded screenshot)
        LinearLayout distCard = new LinearLayout(this);
        distCard.setOrientation(LinearLayout.VERTICAL);
        distCard.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 22f));
        distCard.setPadding(M3.dp(this, 20), M3.dp(this, 18), M3.dp(this, 20), M3.dp(this, 18));
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dcLp.topMargin = M3.dp(this, 16);

        LinearLayout distRow = new LinearLayout(this);
        distRow.setOrientation(LinearLayout.HORIZONTAL);
        distRow.setGravity(Gravity.BOTTOM);
        TextView tvDist = M3.label(this, trip.formattedKm(), 42f, M3.TEXT, true);
        tvDist.setIncludeFontPadding(false);
        distRow.addView(tvDist);
        TextView tvUnit = M3.label(this, " km", 19f, M3.MUTED, true);
        tvUnit.setPadding(0, 0, 0, M3.dp(this, 5));
        distRow.addView(tvUnit);
        distCard.addView(distRow);

        TextView tvDistLbl = M3.label(this, "DISTANCE TRAVELLED", 11f, M3.SUBTLE, true);
        tvDistLbl.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlLp.topMargin = M3.dp(this, 4);
        distCard.addView(tvDistLbl, dlLp);

        View bar = new View(this);
        GradientDrawable gradBar = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFFF59E0B, 0xFF38BDF8, 0xFF818CF8}
        );
        gradBar.setCornerRadius(M3.dp(this, 999));
        bar.setBackground(gradBar);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, M3.dp(this, 6));
        bLp.topMargin = M3.dp(this, 14);
        distCard.addView(bar, bLp);
        sheet.addView(distCard, dcLp);

        // 3-Column Material 3 KPI Cards
        LinearLayout kpis = new LinearLayout(this);
        kpis.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kLp.topMargin = M3.dp(this, 12);
        kpis.addView(buildKpi("AVG SPEED", Math.round(trip.avgKmh) + " km/h", M3.PRIMARY), kpiLp(0, 5));
        kpis.addView(buildKpi("MAX SPEED", Math.round(trip.maxKmh) + " km/h", M3.TEXT), kpiLp(5, 5));
        kpis.addView(buildKpi("DURATION", trip.formattedDuration(), M3.SECONDARY), kpiLp(5, 0));
        sheet.addView(kpis, kLp);

        // Device caption
        TextView devMeta = M3.label(this, "Recorded on " + trip.deviceName, 12f, M3.SUBTLE, false);
        devMeta.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dmLp.topMargin = M3.dp(this, 16);
        sheet.addView(devMeta, dmLp);

        // Action Buttons Row
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = M3.dp(this, 16);

        TextView btnRename = M3.tonalButton(this, "Rename", M3.TEXT, M3.CARD_HIGH);
        btnRename.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptRename(); }
        });
        actions.addView(btnRename, kpiLp(0, 5));

        TextView btnMaps = M3.tonalButton(this, "Google Maps", M3.PRIMARY, M3.PRIMARY_CONT);
        btnMaps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openInGoogleMaps(); }
        });
        actions.addView(btnMaps, kpiLp(5, 5));

        TextView btnDelete = M3.tonalButton(this, "Delete", M3.ERROR, M3.ERROR_CONT);
        btnDelete.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmDelete(); }
        });
        actions.addView(btnDelete, kpiLp(5, 0));
        sheet.addView(actions, aLp);

        setContentView(scroll);
    }

    private ImageView makeFloatingIcon(int resId) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(resId);
        iv.setColorFilter(Color.WHITE);
        int p = M3.dp(this, 11);
        iv.setPadding(p, p, p, p);
        iv.setBackground(M3.circleRipple(this, 0xD8111827, 0x40FFFFFF));
        iv.setClickable(true);
        iv.setFocusable(true);
        return iv;
    }

    private View buildStopRow(int dotColor, TextView nameView, String timeStr, final String which, boolean isStart) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClickable(true);
        row.setBackground(M3.rippleCard(this, Color.TRANSPARENT, 0, 12f));
        row.setPadding(0, M3.dp(this, 2), M3.dp(this, 4), M3.dp(this, 2));

        View dot = new View(this);
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(dotColor);
        gd.setStroke(M3.dp(this, 3), Color.WHITE);
        dot.setBackground(gd);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(M3.dp(this, 20), M3.dp(this, 20));
        dLp.rightMargin = M3.dp(this, 14);
        row.addView(dot, dLp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(nameView);
        TextView tvTime = M3.label(this, timeStr + "  ·  Tap to label", 12f, M3.MUTED, false);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = M3.dp(this, 2);
        col.addView(tvTime, tLp);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptLabelPlace(which); }
        });
        return row;
    }

    private View buildKpi(String title, String val, int valColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(M3.cardBg(this, M3.CARD, M3.OUTLINE, 16f));
        box.setPadding(M3.dp(this, 8), M3.dp(this, 14), M3.dp(this, 8), M3.dp(this, 14));
        TextView tvV = M3.label(this, val, 16f, valColor, true);
        tvV.setGravity(Gravity.CENTER);
        TextView tvL = M3.label(this, title, 9.5f, M3.SUBTLE, true);
        tvL.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lLp.topMargin = M3.dp(this, 4);
        box.addView(tvV);
        box.addView(tvL, lLp);
        return box;
    }

    private LinearLayout.LayoutParams kpiLp(int lDp, int rDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = M3.dp(this, lDp);
        lp.rightMargin = M3.dp(this, rDp);
        return lp;
    }

    private void promptRename() {
        final EditText input = new EditText(this);
        input.setText(trip.title);
        input.setTextColor(M3.TEXT);
        input.setHintTextColor(M3.SUBTLE);
        input.setPadding(M3.dp(this, 18), M3.dp(this, 14), M3.dp(this, 18), M3.dp(this, 14));
        new AlertDialog.Builder(this, R.style.M3DialogTheme)
                .setTitle("Rename Trip")
                .setView(input)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String next = input.getText().toString().trim();
                        if (next.isEmpty()) return;
                        ApiClient.renameTrip(TripDetailActivity.this, trip.tripId, next, new ApiClient.Callback<JSONObject>() {
                            @Override public void onSuccess(JSONObject res) {
                                trip.title = next;
                                tvTitle.setText(next);
                                Toast.makeText(TripDetailActivity.this, "Trip renamed", Toast.LENGTH_SHORT).show();
                            }
                            @Override public void onError(int code, String msg) {
                                Toast.makeText(TripDetailActivity.this, msg, Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void promptLabelPlace(final String which) {
        final double lat = "start".equals(which) ? trip.startLat : trip.endLat;
        final double lon = "start".equals(which) ? trip.startLon : trip.endLon;
        final String curAddr = "start".equals(which) ? trip.displayStart() : trip.displayEnd();
        if (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001) {
            Toast.makeText(this, "No GPS coordinates recorded for this stop", Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText input = new EditText(this);
        input.setHint("e.g. Home, Office, Gym");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setTextColor(M3.TEXT);
        input.setHintTextColor(M3.SUBTLE);
        input.setPadding(M3.dp(this, 18), M3.dp(this, 14), M3.dp(this, 18), M3.dp(this, 14));
        new AlertDialog.Builder(this, R.style.M3DialogTheme)
                .setTitle("Save Place Nickname")
                .setMessage("Future trips within 250 m of this stop will automatically use this name:")
                .setView(input)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String lbl = input.getText().toString().trim();
                        if (lbl.isEmpty()) return;
                        ApiClient.savePlace(TripDetailActivity.this, lbl, curAddr, lat, lon, trip.tripId, which,
                                new ApiClient.Callback<JSONObject>() {
                                    @Override public void onSuccess(JSONObject res) {
                                        if ("start".equals(which)) {
                                            trip.startName = lbl;
                                            tvStartName.setText(lbl);
                                        } else {
                                            trip.endName = lbl;
                                            tvEndName.setText(lbl);
                                        }
                                        Toast.makeText(TripDetailActivity.this, "Saved as " + lbl, Toast.LENGTH_SHORT).show();
                                    }
                                    @Override public void onError(int code, String msg) {
                                        Toast.makeText(TripDetailActivity.this, msg, Toast.LENGTH_SHORT).show();
                                    }
                                });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void openInGoogleMaps() {
        if (Math.abs(trip.startLat) < 0.0001 || Math.abs(trip.endLat) < 0.0001) {
            Toast.makeText(this, "Route coordinates unavailable", Toast.LENGTH_SHORT).show();
            return;
        }
        String url = "https://www.google.com/maps/dir/?api=1&origin=" + trip.startLat + "," + trip.startLon
                + "&destination=" + trip.endLat + "," + trip.endLon;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "No maps app installed", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareTrip() {
        SimpleDateFormat df = new SimpleDateFormat("d MMM, hh:mm a", Locale.getDefault());
        String summary = trip.title + " (" + df.format(new Date(trip.startMs)) + ")\n"
                + "From: " + trip.displayStart() + "\n"
                + "To: " + trip.displayEnd() + "\n"
                + "Distance: " + trip.formattedKm() + " km · Avg: " + Math.round(trip.avgKmh)
                + " km/h · Max: " + Math.round(trip.maxKmh) + " km/h · " + trip.formattedDuration();
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_SUBJECT, trip.title);
        share.putExtra(Intent.EXTRA_TEXT, summary);
        startActivity(Intent.createChooser(share, "Share Trip"));
    }

    private static final String DELETE_PIN_SHA256 =
            "f0536fd5fee13cab8a9b06742397d7a11cafcd4a45860ea46bf9a5b7bd2d029e";

    private static boolean verifyPin(String input) {
        if (input == null) return false;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.trim().getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) hex.append(String.format(Locale.US, "%02x", b & 0xff));
            return DELETE_PIN_SHA256.equals(hex.toString());
        } catch (Exception e) {
            return false;
        }
    }

    private void confirmDelete() {
        final EditText pinInput = new EditText(this);
        pinInput.setHint("Enter 6-digit PIN");
        pinInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
        pinInput.setGravity(Gravity.CENTER);
        pinInput.setTextSize(22f);
        pinInput.setTextColor(M3.TEXT);
        pinInput.setHintTextColor(M3.SUBTLE);
        pinInput.setPadding(M3.dp(this, 18), M3.dp(this, 14), M3.dp(this, 18), M3.dp(this, 14));

        new AlertDialog.Builder(this, R.style.M3DialogTheme)
                .setTitle("PIN Required to Delete")
                .setMessage("Enter your 6-digit PIN to permanently delete \"" + trip.title + "\":")
                .setView(pinInput)
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        final String pin = pinInput.getText().toString().trim();
                        if (!verifyPin(pin)) {
                            Toast.makeText(TripDetailActivity.this, "Incorrect PIN. Trip was NOT deleted.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        ApiClient.deleteTrip(TripDetailActivity.this, trip.tripId, pin, new ApiClient.Callback<JSONObject>() {
                            @Override public void onSuccess(JSONObject res) {
                                Toast.makeText(TripDetailActivity.this, "Trip deleted", Toast.LENGTH_SHORT).show();
                                finish();
                            }
                            @Override public void onError(int code, String msg) {
                                Toast.makeText(TripDetailActivity.this, msg, Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
