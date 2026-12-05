package com.rb.mpiapp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** ⋮ → Price history: saved Final LMP per day and price node, with a chart, a table and CSV export. */
final class HistoryDialog {

    private static final int NAVY = Ui.NAVY;
    private static final DecimalFormat MONEY = new DecimalFormat("#,##0.00");

    private HistoryDialog() {
    }

    static void show(Activity a) {
        // price nodes: the current one first, then any other with saved history
        LinkedHashSet<String> ns = new LinkedHashSet<>();
        ns.add(LmpSettings.priceNode(a));
        ns.addAll(LmpSettings.nodeList(a));
        ns.addAll(LmpHistory.nodes(a));
        final List<String> nodes = new ArrayList<>(ns);
        // days: today and the 13 before it
        final List<String> days = new ArrayList<>();
        for (int d = 0; d < 14; d++) days.add(Forecast.key(System.currentTimeMillis() - d * 24 * 3600000L).substring(0, 10));
        final String[] sel = {nodes.get(0), days.get(0)};

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 20), Ui.dp(a, 4), Ui.dp(a, 20), 0);
        LinearLayout pickers = new LinearLayout(a);
        pickers.setOrientation(LinearLayout.HORIZONTAL);
        box.addView(pickers);

        final TextView count = new TextView(a);
        count.setTextColor(0xFF6B7685);
        count.setTextSize(13);
        count.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 4));
        box.addView(count);
        final LineView chart = new LineView(a);
        box.addView(chart, new LinearLayout.LayoutParams(-1, Ui.dp(a, 170)));

        // export buttons in the content (three dialog buttons would stack and push past the screen)
        LinearLayout exports = new LinearLayout(a);
        exports.setGravity(Gravity.END);
        exports.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
        com.google.android.material.button.MaterialButton exDay = textButton(a, "Export day");
        com.google.android.material.button.MaterialButton ex14 = textButton(a, "Export 14 days");
        exports.addView(ex14);
        exports.addView(exDay);
        box.addView(exports);

        // the whole dialog scrolls as one, so the chart and the table never overlap
        final LinearLayout table = new LinearLayout(a);
        table.setOrientation(LinearLayout.VERTICAL);
        box.addView(table);
        ScrollView sv = new ScrollView(a);
        sv.addView(box);

        Runnable refresh = () -> {
            List<String[]> rows = dayRows(LmpHistory.get(a, sel[0]), sel[1]);
            count.setText(rows.size() + " of 288 intervals saved for " + sel[1]
                    + (rows.isEmpty() ? "\nNothing saved for this day yet." : ""));
            chart.set(rows);
            table.removeAllViews();
            for (int i = rows.size() - 1; i >= 0; i--) { // newest first
                LinearLayout r = new LinearLayout(a);
                r.setPadding(Ui.dp(a, 6), Ui.dp(a, 7), Ui.dp(a, 6), Ui.dp(a, 7));
                if (i % 2 == 0) r.setBackgroundColor(0xFFF4F6F9);
                TextView t = cell(a, rows.get(i)[0].substring(11), Gravity.START);
                TextView v = cell(a, MONEY.format(Double.parseDouble(rows.get(i)[1])), Gravity.END);
                r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                r.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
                table.addView(r);
            }
        };
        pickers.addView(picker(a, "Day", days, sel, 1, refresh), new LinearLayout.LayoutParams(0, -2, 1));
        View gap = new View(a);
        pickers.addView(gap, new LinearLayout.LayoutParams(Ui.dp(a, 10), 1));
        pickers.addView(picker(a, "Price node", nodes, sel, 0, refresh), new LinearLayout.LayoutParams(0, -2, 1));
        refresh.run();

        exDay.setOnClickListener(v -> export(a, sel[0], Collections.singletonList(sel[1])));
        ex14.setOnClickListener(v -> export(a, sel[0], days));
        new MaterialAlertDialogBuilder(a)
                .setTitle("Price history (Final LMP)")
                .setIcon(Ui.tinted(a, R.drawable.ic_chart, NAVY))
                .setView(sv)
                .setPositiveButton("Close", null)
                .show();
    }

    /** {"MM/dd/yyyy HH:mm", value} for one day, oldest first. */
    static List<String[]> dayRows(Map<String, Double> hist, String day) {
        List<String> keys = new ArrayList<>();
        for (String k : hist.keySet()) if (k.startsWith(day)) keys.add(k);
        Collections.sort(keys);
        List<String[]> out = new ArrayList<>();
        for (String k : keys) out.add(new String[]{k, String.valueOf(hist.get(k))});
        return out;
    }

    private static void export(Activity a, String node, List<String> days) {
        Map<String, Double> h = LmpHistory.get(a, node);
        StringBuilder csv = new StringBuilder("Price Node,Interval End,Final LMP\n");
        List<String> ordered = new ArrayList<>(days);
        Collections.sort(ordered); // MM/dd/yyyy within 14 days never crosses more than one year end
        int n = 0;
        for (String d : ordered) {
            for (String[] r : dayRows(h, d)) {
                csv.append(node).append(',').append(r[0]).append(',').append(r[1]).append('\n');
                n++;
            }
        }
        if (n == 0) {
            Toast.makeText(a, "Nothing saved for that yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File dir = new File(a.getCacheDir(), "export");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            String name = "MPI " + node + " Final LMP " + (days.size() == 1 ? days.get(0).replace('/', '-') : "14 days") + ".csv";
            File f = new File(dir, name);
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write(csv.toString().getBytes(StandardCharsets.UTF_8));
            }
            Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".files", f);
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/csv")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, name)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(send, "Export price history"));
        } catch (Exception e) {
            Toast.makeText(a, "Couldn't export: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static TextInputLayout picker(Activity a, String hint, List<String> items, String[] sel, int idx, Runnable changed) {
        TextInputLayout til = new TextInputLayout(a, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint(hint);
        til.setBoxStrokeColor(NAVY);
        til.setHintTextColor(ColorStateList.valueOf(NAVY));
        til.setEndIconMode(TextInputLayout.END_ICON_DROPDOWN_MENU);
        MaterialAutoCompleteTextView in = new MaterialAutoCompleteTextView(til.getContext());
        in.setInputType(0); // choose from the list only
        in.setTextSize(14);
        in.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 14));
        in.setSimpleItems(items.toArray(new String[0]));
        in.setText(sel[idx], false);
        in.setOnItemClickListener((p, v, pos, id) -> {
            sel[idx] = items.get(pos);
            changed.run();
        });
        til.addView(in);
        return til;
    }

    private static com.google.android.material.button.MaterialButton textButton(Context c, String s) {
        com.google.android.material.button.MaterialButton b = new com.google.android.material.button.MaterialButton(
                c, null, com.google.android.material.R.attr.borderlessButtonStyle);
        b.setText(s);
        b.setTextColor(NAVY);
        b.setAllCaps(false);
        return b;
    }

    private static TextView cell(Context c, String s, int gravity) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(14);
        t.setTextColor(0xFF1F2933);
        t.setGravity(gravity);
        return t;
    }

    /** A plain Final LMP line for one day. */
    static final class LineView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private List<String[]> rows = new ArrayList<>();

        LineView(Context c) {
            super(c);
        }

        void set(List<String[]> r) {
            rows = r;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), pad = Ui.dp(getContext(), 10), left = Ui.dp(getContext(), 44);
            if (rows.size() < 2) {
                p.setColor(0xFF9AA5B1);
                p.setTextSize(Ui.dp(getContext(), 13));
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText(rows.isEmpty() ? "No data" : "Only one interval", w / 2, h / 2, p);
                return;
            }
            double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
            for (String[] r : rows) {
                double v = Double.parseDouble(r[1]);
                mn = Math.min(mn, v);
                mx = Math.max(mx, v);
            }
            if (mx - mn < 1e-9) { mx += 1; mn -= 1; }
            float bottom = h - Ui.dp(getContext(), 18);
            p.setTextSize(Ui.dp(getContext(), 10));
            p.setColor(0xFF9AA5B1);
            p.setTextAlign(Paint.Align.RIGHT);
            c.drawText(compact(mx), left - 6, pad + 8, p);
            c.drawText(compact(mn), left - 6, bottom, p);
            Path line = new Path();
            long prevT = -1;
            for (int i = 0; i < rows.size(); i++) {
                long t = Forecast.parseKey(rows.get(i)[0]);
                boolean gap = prevT < 0 || t - prevT > Forecast.STEP; // a missing interval breaks the line
                prevT = t;
                // x by time of day, so gaps show as gaps in spacing
                java.util.Calendar cal = java.util.Calendar.getInstance();
                cal.setTimeInMillis(t);
                float frac = (cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)) / 1440f;
                float x = left + (w - left - pad) * frac;
                float y = (float) (bottom - (Double.parseDouble(rows.get(i)[1]) - mn) / (mx - mn) * (bottom - pad));
                if (gap) {
                    line.moveTo(x, y);
                    line.addCircle(x, y, 1.5f, Path.Direction.CW); // single points stay visible
                } else line.lineTo(x, y);
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(getContext(), 2));
            p.setColor(NAVY);
            c.drawPath(line, p);
            p.setStyle(Paint.Style.FILL);
            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(0xFF9AA5B1);
            String[] lab = {"00:00", "06:00", "12:00", "18:00", "24:00"};
            for (int i = 0; i < 5; i++) {
                p.setTextAlign(i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
                c.drawText(lab[i], left + (w - left - pad) * i / 4f, h - 4, p);
            }
        }

        private static String compact(double v) {
            return Math.abs(v) >= 1000 ? new DecimalFormat("0.0").format(v / 1000) + "k" : new DecimalFormat("0").format(v);
        }
    }
}
