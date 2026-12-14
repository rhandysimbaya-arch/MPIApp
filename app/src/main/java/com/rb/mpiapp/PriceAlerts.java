package com.rb.mpiapp;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Price alert rules: when the chosen LMP is above the price cap, or the SEC Flag is Y, ring the
 * alarm. Each interval is checked once, when it first appears in the data.
 */
public final class PriceAlerts {

    static final String[] LMP_COLUMNS = {"Final LMP", "RTD LMP", "AP LMP", "SEC LMP", "PSM LMP"};
    private static final String PREFS = "alerts";
    private static final DecimalFormat MONEY = new DecimalFormat("#,##0.00");

    private PriceAlerts() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean priceOn(Context c) {
        return prefs(c).getBoolean("priceOn", false);
    }

    static boolean secOn(Context c) {
        return prefs(c).getBoolean("secOn", false);
    }

    static boolean vibrateOn(Context c) {
        return prefs(c).getBoolean("vibrate", true);
    }

    static boolean anyOn(Context c) {
        return priceOn(c) || secOn(c);
    }

    static String column(Context c) {
        return prefs(c).getString("column", "Final LMP");
    }

    static double cap(Context c) {
        try {
            return Double.parseDouble(prefs(c).getString("cap", ""));
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    /** One-line description for the monitoring notification. */
    static String summary(Context c, String node) {
        List<String> parts = new ArrayList<>();
        if (priceOn(c) && !Double.isNaN(cap(c))) parts.add(column(c) + " > ₱" + MONEY.format(cap(c)));
        if (secOn(c)) parts.add("SEC Flag = Y");
        return node + " • " + (parts.isEmpty() ? "no alerts set" : android.text.TextUtils.join(" • ", parts));
    }

    // ------------------------------------------------------------------ checking

    /**
     * Checks intervals not seen before (rows are newest first). On the first check after the
     * alert is switched on, only the newest interval counts, so old intervals don't all ring.
     */
    static void check(Context c, String node, List<LmpScreen.Interval> rows) {
        if (!anyOn(c) || rows == null || rows.isEmpty()) return;
        SharedPreferences sp = prefs(c);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String s : sp.getString("seen", "").split("\n")) if (!s.isEmpty()) seen.add(s);
        boolean first = seen.isEmpty() || !sp.getString("seenNode", "").equals(node);
        if (first) seen.clear();

        String col = column(c);
        double cap = cap(c);
        List<String> lines = new ArrayList<>();
        String title = null;
        // Each check (price, SEC flag) counts as done for an interval only once its value is
        // published, so a value that fills in a minute later is still checked.
        for (int i = 0; i < rows.size(); i++) {
            LmpScreen.Interval it = rows.get(i);
            String pKey = node + "|" + it.time + "|price", sKey = node + "|" + it.time + "|sec";
            if (first && i > 0) {
                seen.add(pKey);
                seen.add(sKey);
                continue;
            }
            // only current data rings: older (or not yet due) intervals are history
            long t = Forecast.parseKey(it.time), now = System.currentTimeMillis();
            if (t < 0 || t < now - 90 * 60000L || t > now + 35 * 60000L) {
                seen.add(pKey);
                seen.add(sKey);
                continue;
            }
            String clock = it.time.contains(" ") ? it.time.substring(it.time.lastIndexOf(' ') + 1) : it.time;
            if (priceOn(c) && !Double.isNaN(cap) && !seen.contains(pKey)) {
                double v = LmpScreen.num(it.cols.get(col));
                if (!Double.isNaN(v)) {
                    seen.add(pKey);
                    if (v > cap) {
                        lines.add(clock + "  " + col + " ₱" + MONEY.format(v) + "  (cap ₱" + MONEY.format(cap) + ")");
                        if (title == null) title = col + " above your cap";
                    }
                }
            }
            if (secOn(c) && !seen.contains(sKey)) {
                String f = it.cols.get("SEC Flag");
                if (f != null && !f.trim().isEmpty()) {
                    seen.add(sKey);
                    if (f.trim().equalsIgnoreCase("Y") || f.trim().equalsIgnoreCase("Yes")) {
                        lines.add(clock + "  SEC Flag is Y");
                        title = title == null ? "SEC Flag is Y" : "Price alert + SEC Flag";
                    }
                }
            }
        }
        // remember the last 600 checks (two per interval)
        List<String> keep = new ArrayList<>(seen);
        if (keep.size() > 600) keep = keep.subList(keep.size() - 600, keep.size());
        sp.edit().putString("seen", android.text.TextUtils.join("\n", keep)).putString("seenNode", node).apply();

        if (!lines.isEmpty()) {
            AlarmPlayer.ring(c, title, node + "\n" + android.text.TextUtils.join("\n", lines));
        }
    }

    // ------------------------------------------------------------------ settings dialog

    static void showSettings(Activity a, Runnable onSaved) {
        SharedPreferences sp = prefs(a);
        int navy = 0xFF0F4271, gray = 0xFF6B7685;

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 24);
        box.setPadding(p, dp(a, 4), p, 0);

        SwitchMaterial priceSw = new SwitchMaterial(a);
        priceSw.setText("Alert when an LMP is above my price cap");
        priceSw.setTextColor(0xFF1B2330);
        priceSw.setChecked(sp.getBoolean("priceOn", false));
        box.addView(priceSw);

        TextView monLbl = label(a, "LMP to monitor", gray);
        box.addView(monLbl);
        RadioGroup rg = new RadioGroup(a);
        rg.setOrientation(RadioGroup.VERTICAL);
        String current = sp.getString("column", "Final LMP");
        for (int i = 0; i < LMP_COLUMNS.length; i++) {
            RadioButton rb = new RadioButton(a);
            rb.setId(View.generateViewId());
            rb.setText(LMP_COLUMNS[i]);
            rb.setTag(LMP_COLUMNS[i]);
            rb.setTextColor(0xFF1B2330);
            rb.setButtonTintList(android.content.res.ColorStateList.valueOf(navy));
            rg.addView(rb);
            if (LMP_COLUMNS[i].equals(current)) rb.setChecked(true);
        }
        box.addView(rg);

        TextInputLayout til = new TextInputLayout(a, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint("Price cap (PHP/MWh)");
        til.setPrefixText("₱ ");
        til.setBoxStrokeColor(navy);
        til.setHintTextColor(android.content.res.ColorStateList.valueOf(navy));
        TextInputEditText cap = new TextInputEditText(til.getContext());
        cap.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        cap.setText(sp.getString("cap", ""));
        cap.setSingleLine(true);
        til.addView(cap);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(a, 8);
        box.addView(til, tlp);

        SwitchMaterial secSw = new SwitchMaterial(a);
        secSw.setText("Alert when the SEC Flag is Y");
        secSw.setTextColor(0xFF1B2330);
        secSw.setChecked(sp.getBoolean("secOn", false));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(a, 12);
        box.addView(secSw, slp);

        SwitchMaterial vibSw = new SwitchMaterial(a);
        vibSw.setText("Vibrate with the alarm");
        vibSw.setTextColor(0xFF1B2330);
        vibSw.setChecked(sp.getBoolean("vibrate", true));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-1, -2);
        vlp.topMargin = dp(a, 4);
        box.addView(vibSw, vlp);

        TextView note = label(a, "Checked once for every new interval while you're signed in and the app is open. "
                + "The alarm rings until you dismiss it.", gray);
        note.setTextSize(12);
        box.addView(note);

        Runnable sync = () -> {
            boolean on = priceSw.isChecked();
            rg.setAlpha(on ? 1f : 0.4f);
            til.setAlpha(on ? 1f : 0.4f);
            for (int i = 0; i < rg.getChildCount(); i++) rg.getChildAt(i).setEnabled(on);
            til.setEnabled(on);
        };
        priceSw.setOnCheckedChangeListener((v, c) -> sync.run());
        sync.run();

        androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(a)
                .setTitle("Price alert")
                .setIcon(tint(a, R.drawable.ic_bell, navy))
                .setView(wrapScroll(a, box))
                .setPositiveButton("Save", null)
                .setNeutralButton("Test alarm", null)
                .setNegativeButton("Cancel", null)
                .create();
        dlg.setOnShowListener(d -> {
            dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String capText = cap.getText() == null ? "" : cap.getText().toString().trim();
                if (priceSw.isChecked()) {
                    try {
                        Double.parseDouble(capText);
                    } catch (Exception e) {
                        til.setError("Enter a price cap");
                        return;
                    }
                }
                int id = rg.getCheckedRadioButtonId();
                View picked = id == -1 ? null : rg.findViewById(id);
                String col = picked == null ? "Final LMP" : String.valueOf(picked.getTag());
                sp.edit().putBoolean("priceOn", priceSw.isChecked())
                        .putBoolean("secOn", secSw.isChecked())
                        .putBoolean("vibrate", vibSw.isChecked())
                        .putString("column", col)
                        .putString("cap", capText)
                        .putString("seen", "") // start fresh: next check looks at the newest interval
                        .apply();
                dlg.dismiss();
                if (anyOn(a)) askPermissions(a);
                if (onSaved != null) onSaved.run();
                Toast.makeText(a, anyOn(a) ? "Price alert saved" : "Price alerts are off", Toast.LENGTH_SHORT).show();
            });
            dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                askPermissions(a);
                sp.edit().putBoolean("vibrate", vibSw.isChecked()).apply();
                AlarmPlayer.ring(a, "Test alarm", "This is how a price alert looks and sounds.\nTap Dismiss to stop it.");
            });
        });
        dlg.show();
    }

    /** Notifications (Android 13+), full-screen alarms (Android 14+) and battery exemption. */
    static void askPermissions(Activity a) {
        if (Build.VERSION.SDK_INT >= 33
                && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 41);
        }
        NotificationManager nm = (NotificationManager) a.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 34 && nm != null && !nm.canUseFullScreenIntent()) {
            new MaterialAlertDialogBuilder(a)
                    .setTitle("Allow full-screen alarms")
                    .setMessage("To show the alarm screen over other apps and the lock screen, allow \"Full screen notifications\" for MPI UIP.")
                    .setPositiveButton("Open settings", (d, w) -> {
                        try {
                            a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                    Uri.parse("package:" + a.getPackageName())));
                        } catch (Exception ignored) {
                        }
                    })
                    .setNegativeButton("Later", null).show();
        }
    }

    private static View wrapScroll(Activity a, View v) {
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.addView(v);
        return sv;
    }

    private static TextView label(Activity a, String s, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(13);
        t.setPadding(0, dp(a, 12), 0, dp(a, 2));
        return t;
    }

    private static android.graphics.drawable.Drawable tint(Activity a, int res, int color) {
        android.graphics.drawable.Drawable d = androidx.core.content.ContextCompat.getDrawable(a, res);
        if (d == null) return null;
        d = d.mutate();
        d.setTint(color);
        return d;
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static String fmt(double v) {
        return MONEY.format(v);
    }
}
