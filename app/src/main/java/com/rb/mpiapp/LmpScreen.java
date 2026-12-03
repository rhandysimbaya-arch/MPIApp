package com.rb.mpiapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Native phone screen for DIPC LMPs of one price node: summary, per-interval chart and full table. */
public class LmpScreen extends FrameLayout {

    public static class Interval {
        public String time = "";
        public double fin = Double.NaN;
        public double rtd = Double.NaN;
        /** Every column the site shows (except interval and node), in site order. */
        public final LinkedHashMap<String, String> cols = new LinkedHashMap<>();
        public final List<String[]> extra = new ArrayList<>();

        String clock() {
            int sp = time.lastIndexOf(' ');
            return sp > 0 ? time.substring(sp + 1) : time;
        }

        String date() {
            int sp = time.lastIndexOf(' ');
            return sp > 0 ? time.substring(0, sp) : "";
        }
    }

    public interface Actions {
        void refresh();
        void older();
        void changeNode();
        void website();
    }

    static final int NAVY = 0xFF0F4271;
    private static final int NAVY_DARK = 0xFF071E36;
    private static final int BG = 0xFFF1F4F8;
    private static final int TEXT = 0xFF1B2330;
    private static final int GRAY = 0xFF6B7685;
    private static final int UP = 0xFFC62828;
    private static final int DOWN = 0xFF2E7D32;
    private static final int FLAG = 0xFFE65100;
    private static final int[] PALETTE = {NAVY, 0xFF00897B, 0xFFE65100, 0xFF8E24AA, 0xFF1E88E5, 0xFFC0CA33};

    private final DecimalFormat money = new DecimalFormat("#,##0.00");
    private final Actions actions;

    private final View statusWrap;
    private final ProgressBar statusSpin;
    private final TextView statusText, statusAction, statusDetails;

    private final TextView tvNode, tvLatestTime, tvLatest, tvRtd, tvChange, tvInfo;
    private final TextView tvMin, tvAvg, tvMax, tvCount;
    private LinearLayout chips;
    private final ChartView chart;
    private final LinearLayout table;
    private final TextView btnOlder;

    private List<Interval> rows = new ArrayList<>();
    private TextView chartTitle, segLine, segBars;
    private LinearLayout projCard, projList;
    private final List<String> projTimes = new ArrayList<>();
    private List<Forecast.Point> proj = new ArrayList<>();
    private static final int PROJ_STEPS = 3;
    private final java.util.Map<String, List<Forecast.Point>> projCols = new java.util.HashMap<>();
    private static final java.text.SimpleDateFormat TF = new java.text.SimpleDateFormat("MM/dd/yyyy HH:mm", java.util.Locale.US);
    private boolean barMode = false;
    private final List<String> numericCols = new ArrayList<>();
    private final Set<String> shown = new LinkedHashSet<>();
    private int selected = -1; // index into rows (newest first)

    public LmpScreen(Context c, Actions a) {
        super(c);
        actions = a;
        barMode = c.getSharedPreferences("lmpui", Context.MODE_PRIVATE).getBoolean("bars", false);
        setBackgroundColor(BG);
        setClickable(true);

        ScrollView sv = new ScrollView(c);
        sv.setFillViewport(true);
        addView(sv, new LayoutParams(-1, -1));
        LinearLayout content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(12), dp(12), dp(24));
        sv.addView(content, new ViewGroup.LayoutParams(-1, -2));

        // ---- hero
        LinearLayout hero = new LinearLayout(c);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(18), dp(16), dp(18), dp(18));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF2B6CA8, NAVY, NAVY_DARK});
        g.setCornerRadius(dp(18));
        hero.setBackground(g);
        hero.setElevation(dp(3));
        content.addView(hero, lp(-1, -2, 0));

        LinearLayout top = row(c);
        TextView lbl = text(c, "DIPC LMP  •  PRICE NODE", 11, 0xCCFFFFFF, true);
        lbl.setLetterSpacing(0.08f);
        top.addView(lbl, new LinearLayout.LayoutParams(0, -2, 1));
        TextView change = text(c, "Change", 12, Color.WHITE, true);
        change.setPadding(dp(10), dp(4), dp(10), dp(4));
        change.setBackground(round(0x33FFFFFF, 12));
        change.setOnClickListener(v -> actions.changeNode());
        top.addView(change);
        hero.addView(top);
        tvNode = text(c, "", 24, Color.WHITE, true);
        tvNode.setPadding(0, dp(4), 0, 0);
        hero.addView(tvNode);
        tvLatestTime = text(c, "", 12, 0xCCFFFFFF, false);
        hero.addView(tvLatestTime);
        TextView finLbl = text(c, "FINAL LMP (PHP/MWh)", 11, 0xCCFFFFFF, true);
        finLbl.setPadding(0, dp(14), 0, 0);
        hero.addView(finLbl);
        LinearLayout big = row(c);
        big.setGravity(Gravity.BOTTOM);
        tvLatest = text(c, "—", 38, Color.WHITE, true);
        big.addView(tvLatest);
        tvChange = text(c, "", 13, Color.WHITE, true);
        tvChange.setPadding(dp(10), 0, 0, dp(8));
        big.addView(tvChange);
        hero.addView(big);
        tvRtd = text(c, "", 13, 0xE6FFFFFF, false);
        hero.addView(tvRtd);

        tvInfo = text(c, "", 12, GRAY, false);
        tvInfo.setGravity(Gravity.CENTER);
        tvInfo.setPadding(dp(4), dp(10), dp(4), 0);
        content.addView(tvInfo);

        // ---- stats
        LinearLayout stats = new LinearLayout(c);
        tvMin = stat(c, stats, "MIN FINAL");
        tvAvg = stat(c, stats, "AVERAGE");
        tvMax = stat(c, stats, "MAX FINAL");
        content.addView(stats, lp(-1, -2, 12));

        // ---- chart card
        LinearLayout chartCard = card(c);
        chartTitle = text(c, "Final LMP per interval", 15, TEXT, true);
        chartCard.addView(chartTitle);
        TextView hint = text(c, "PHP/MWh. Tap the graph or a table row to see an interval.", 11, GRAY, false);
        hint.setPadding(0, dp(2), 0, dp(8));
        chartCard.addView(hint);

        // switch: Final LMP line  |  All LMPs bars
        LinearLayout seg = new LinearLayout(c);
        seg.setBackground(round(0xFFE3EAF3, 18));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        segLine = segBtn(c, "Final LMP \u2022 Line");
        segBars = segBtn(c, "All LMPs \u2022 Bars");
        seg.addView(segLine, new LinearLayout.LayoutParams(0, -2, 1));
        seg.addView(segBars, new LinearLayout.LayoutParams(0, -2, 1));
        segLine.setOnClickListener(v -> setMode(false));
        segBars.setOnClickListener(v -> setMode(true));
        chartCard.addView(seg, new LinearLayout.LayoutParams(-1, -2));
        chips = new LinearLayout(c);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(8), 0, 0);
        HorizontalScrollView legendScroll = new HorizontalScrollView(c);
        legendScroll.setHorizontalScrollBarEnabled(false);
        legendScroll.addView(chips);
        chartCard.addView(legendScroll);
        chart = new ChartView(c);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, dp(250));
        cp.topMargin = dp(6);
        chartCard.addView(chart, cp);
        content.addView(chartCard, lp(-1, -2, 12));

        // ---- projection
        projCard = card(c);
        LinearLayout ph = row(c);
        ph.addView(text(c, "Projection \u2022 next 30 min", 15, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView est = text(c, "ESTIMATE", 10, Color.WHITE, true);
        est.setPadding(dp(8), dp(3), dp(8), dp(3));
        est.setBackground(round(0xFF8E24AA, 10));
        ph.addView(est);
        projCard.addView(ph);
        projList = new LinearLayout(c);
        projList.setOrientation(LinearLayout.VERTICAL);
        projList.setPadding(0, dp(8), 0, dp(4));
        projCard.addView(projList);
        TextView note = text(c, "Statistical trend estimate from the recent Final LMP intervals (80% range). "
                + "Not an IEMOP forecast; it cannot anticipate sudden price spikes.", 11, GRAY, false);
        projCard.addView(note);
        // forecast is shown on the graph only
        projCard.setVisibility(GONE);

        // ---- table
        LinearLayout tableHead = row(c);
        tableHead.setPadding(dp(4), dp(18), dp(4), dp(2));
        tableHead.addView(text(c, "Interval table", 16, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        tvCount = text(c, "", 12, GRAY, false);
        tableHead.addView(tvCount);
        content.addView(tableHead);
        TextView swipe = text(c, "Swipe sideways to see all columns", 11, GRAY, false);
        swipe.setPadding(dp(4), 0, 0, dp(6));
        content.addView(swipe);
        HorizontalScrollView tableScroll = new HorizontalScrollView(c);
        tableScroll.setBackground(round(Color.WHITE, 14));
        tableScroll.setElevation(dp(1));
        tableScroll.setClipToOutline(true);
        table = new LinearLayout(c);
        table.setOrientation(LinearLayout.VERTICAL);
        tableScroll.addView(table);
        content.addView(tableScroll, lp(-1, -2, 0));

        btnOlder = text(c, "Load older intervals", 14, NAVY, true);
        btnOlder.setGravity(Gravity.CENTER);
        btnOlder.setPadding(0, dp(14), 0, dp(14));
        btnOlder.setBackground(round(0xFFE3EAF3, 14));
        btnOlder.setOnClickListener(v -> actions.older());
        btnOlder.setVisibility(GONE);
        content.addView(btnOlder, lp(-1, -2, 12));

        // ---- status overlay
        LinearLayout statusBox = new LinearLayout(c);
        statusBox.setOrientation(LinearLayout.VERTICAL);
        statusBox.setGravity(Gravity.CENTER);
        statusBox.setPadding(dp(24), dp(40), dp(24), dp(24));
        statusSpin = new ProgressBar(c);
        statusBox.addView(statusSpin);
        statusText = text(c, "", 15, TEXT, false);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, dp(14), 0, 0);
        statusBox.addView(statusText);
        statusAction = text(c, "", 14, Color.WHITE, true);
        statusAction.setPadding(dp(22), dp(10), dp(22), dp(10));
        statusAction.setBackground(round(NAVY, 22));
        LinearLayout.LayoutParams sap = new LinearLayout.LayoutParams(-2, -2);
        sap.topMargin = dp(18);
        statusBox.addView(statusAction, sap);
        TextView statusWeb = text(c, "Open website view", 13, GRAY, false);
        statusWeb.setPadding(0, dp(16), 0, 0);
        statusWeb.setOnClickListener(v -> actions.website());
        statusBox.addView(statusWeb);
        statusDetails = text(c, "", 10, GRAY, false);
        statusDetails.setTypeface(Typeface.MONOSPACE);
        statusDetails.setTextIsSelectable(true);
        statusDetails.setPadding(0, dp(16), 0, 0);
        statusDetails.setVisibility(GONE);
        statusBox.addView(statusDetails, new LinearLayout.LayoutParams(-1, -2));
        ScrollView statusScroll = new ScrollView(c);
        statusScroll.setFillViewport(true);
        statusScroll.setBackgroundColor(BG);
        statusScroll.setClickable(true);
        statusScroll.addView(statusBox, new ViewGroup.LayoutParams(-1, -2));
        statusWrap = statusScroll;
        addView(statusScroll, new LayoutParams(-1, -1));
        applyMode();
    }

    // ------------------------------------------------------------------ public state

    public void showLoading(String msg) {
        statusWrap.setVisibility(VISIBLE);
        statusSpin.setVisibility(VISIBLE);
        statusText.setText(msg);
        statusAction.setVisibility(GONE);
        statusDetails.setVisibility(GONE);
    }

    public void showError(String msg) {
        showError(msg, null);
    }

    public void showError(String msg, String details) {
        statusWrap.setVisibility(VISIBLE);
        statusSpin.setVisibility(GONE);
        statusText.setText(msg);
        statusAction.setText("Try again");
        statusAction.setVisibility(VISIBLE);
        statusAction.setOnClickListener(v -> actions.refresh());
        statusDetails.setText(details == null ? "" : "Details for support:\n" + details);
        statusDetails.setVisibility(details == null || details.isEmpty() ? GONE : VISIBLE);
    }

    public void setInfo(String s) {
        tvInfo.setText(s);
    }

    public void setOlderBusy(boolean busy) {
        btnOlder.setEnabled(!busy);
        btnOlder.setText(busy ? "Loading..." : "Load older intervals");
    }

    public void setData(String node, List<Interval> data, boolean canOlder) {
        statusWrap.setVisibility(GONE);
        setOlderBusy(false);
        btnOlder.setVisibility(canOlder ? VISIBLE : GONE);
        tvNode.setText(node);
        rows = new ArrayList<>(data);
        if (selected >= rows.size()) selected = -1;

        numericCols.clear();
        if (!rows.isEmpty()) {
            for (String k : rows.get(0).cols.keySet()) {
                int ok = 0;
                for (Interval it : rows) if (!Double.isNaN(num(it.cols.get(k)))) ok++;
                if (ok > 0 && ok * 2 >= rows.size()) numericCols.add(k);
            }
        }
        shown.retainAll(numericCols);
        if (shown.isEmpty()) {
            for (String k : numericCols) {
                String l = k.toLowerCase();
                if (l.contains("final") || l.startsWith("ap ")) shown.add(k);
            }
            if (shown.isEmpty() && !numericCols.isEmpty()) shown.add(numericCols.get(0));
        }

        fillHero();
        fillStats();
        computeProjection(node);
        chart.setData(rows, selected);
        applyMode();
        buildTable();
    }

    /** Remembers Final LMP per interval across refreshes and projects the next intervals. */
    private void computeProjection(String node) {
        android.content.SharedPreferences sp = getContext().getSharedPreferences("lmphist", Context.MODE_PRIVATE);
        java.util.TreeMap<Long, Double> hist = new java.util.TreeMap<>();
        try {
            org.json.JSONObject o = new org.json.JSONObject(sp.getString(node, "{}"));
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                hist.put(Long.parseLong(k), o.getDouble(k));
            }
        } catch (Exception ignored) {
        }
        for (Interval r : rows) {
            try {
                java.util.Date d = TF.parse(r.time);
                if (d != null && !Double.isNaN(r.fin)) hist.put(d.getTime(), r.fin);
            } catch (Exception ignored) {
            }
        }
        while (hist.size() > 288) hist.pollFirstEntry();
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            for (java.util.Map.Entry<Long, Double> e : hist.entrySet()) o.put(String.valueOf(e.getKey()), e.getValue());
            sp.edit().putString(node, o.toString()).apply();
        } catch (Exception ignored) {
        }

        proj = new ArrayList<>();
        projTimes.clear();
        if (hist.isEmpty()) {
            showProjection();
            return;
        }
        // use the latest run of intervals that are no more than 15 minutes apart
        List<Long> keys = new ArrayList<>(hist.keySet());
        int start = keys.size() - 1;
        while (start > 0 && keys.get(start) - keys.get(start - 1) <= 15 * 60000L && keys.size() - start < 24) start--;
        List<Double> series = new ArrayList<>();
        for (int i = start; i < keys.size(); i++) series.add(hist.get(keys.get(i)));
        proj = Forecast.project(series, PROJ_STEPS);
        projCols.clear();
        for (String k : numericCols) {
            List<Double> col = new ArrayList<>();
            for (int i = rows.size() - 1; i >= 0; i--) col.add(num(rows.get(i).cols.get(k)));
            projCols.put(k, Forecast.project(col, PROJ_STEPS));
        }
        long last = keys.get(keys.size() - 1);
        java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US);
        for (int h = 1; h <= proj.size(); h++) projTimes.add(hm.format(new java.util.Date(last + h * 5 * 60000L)));
        showProjection();
    }

    private void showProjection() {
        projList.removeAllViews();
        projCard.setVisibility(GONE);
        double latest = rows.isEmpty() ? Double.NaN : rows.get(0).fin;
        for (int i = 0; i < proj.size(); i++) {
            Forecast.Point fp = proj.get(i);
            LinearLayout r = row(getContext());
            r.setPadding(0, dp(6), 0, dp(6));
            r.addView(text(getContext(), projTimes.get(i), 14, TEXT, true), new LinearLayout.LayoutParams(dp(64), -2));
            String arrow = "";
            int col = 0xFF8E24AA;
            if (!Double.isNaN(latest)) {
                if (fp.value > latest + 0.005) arrow = "\u25B2 ";
                else if (fp.value < latest - 0.005) arrow = "\u25BC ";
            }
            r.addView(text(getContext(), arrow + money.format(fp.value), 15, col, true), new LinearLayout.LayoutParams(0, -2, 1));
            TextView range = text(getContext(), money.format(fp.low) + " \u2013 " + money.format(fp.high), 12, GRAY, false);
            range.setGravity(Gravity.END);
            r.addView(range);
            projList.addView(r);
        }
    }

    private TextView segBtn(Context c, String label) {
        TextView t = text(c, label, 13, GRAY, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(8), dp(8), dp(8));
        return t;
    }

    private void setMode(boolean bars) {
        barMode = bars;
        getContext().getSharedPreferences("lmpui", Context.MODE_PRIVATE).edit().putBoolean("bars", bars).apply();
        applyMode();
    }

    private void applyMode() {
        segLine.setBackground(barMode ? null : round(NAVY, 15));
        segLine.setTextColor(barMode ? GRAY : Color.WHITE);
        segBars.setBackground(barMode ? round(NAVY, 15) : null);
        segBars.setTextColor(barMode ? Color.WHITE : GRAY);
        chartTitle.setText(barMode ? "LMPs per interval  \u2022  dashed = forecast" : "Final LMP per interval  \u2022  dashed = forecast");
        chips.removeAllViews();
        if (barMode) {
            for (int i = 0; i < numericCols.size(); i++) {
                TextView l = text(getContext(), "\u25A0 " + numericCols.get(i), 12, PALETTE[i % PALETTE.length], true);
                l.setPadding(0, 0, dp(12), 0);
                chips.addView(l);
            }
        }
        chips.setVisibility(barMode ? VISIBLE : GONE);
        chart.setMode(barMode, numericCols);
    }

    private void fillHero() {
        if (rows.isEmpty()) {
            tvLatest.setText("—");
            tvLatestTime.setText("No intervals found");
            tvRtd.setText("");
            tvChange.setText("");
            return;
        }
        Interval last = rows.get(0);
        tvLatest.setText(fmt(last.fin));
        tvLatestTime.setText("Interval ending " + last.time);
        tvRtd.setText(Double.isNaN(last.rtd) ? "" : "RTD LMP  " + fmt(last.rtd));
        if (rows.size() > 1 && !Double.isNaN(rows.get(1).fin) && !Double.isNaN(last.fin)) {
            double d = last.fin - rows.get(1).fin;
            tvChange.setText((d > 0 ? "▲ " : d < 0 ? "▼ " : "● ") + money.format(Math.abs(d)));
        } else {
            tvChange.setText("");
        }
    }

    private void fillStats() {
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, sum = 0;
        int n = 0;
        for (Interval it : rows) {
            if (Double.isNaN(it.fin)) continue;
            min = Math.min(min, it.fin);
            max = Math.max(max, it.fin);
            sum += it.fin;
            n++;
        }
        tvMin.setText(n == 0 ? "—" : money.format(min));
        tvMax.setText(n == 0 ? "—" : money.format(max));
        tvAvg.setText(n == 0 ? "—" : money.format(sum / n));
        tvCount.setText(rows.size() + " intervals");
    }

    private static final int W_TIME = 70, W_NUM = 96, W_FLAG = 66;

    private boolean isFlag(String col) {
        return col.toLowerCase().contains("flag");
    }

    private void buildTable() {
        table.removeAllViews();
        if (rows.isEmpty()) return;
        List<String> cols = new ArrayList<>(rows.get(0).cols.keySet());

        LinearLayout head = new LinearLayout(getContext());
        head.setBackgroundColor(NAVY);
        head.addView(cell("Interval", W_TIME, Color.WHITE, true, Gravity.START));
        for (String k : cols) head.addView(cell(k, isFlag(k) ? W_FLAG : W_NUM, Color.WHITE, true, isFlag(k) ? Gravity.CENTER : Gravity.END));
        table.addView(head);

        String lastDate = null;
        for (int i = 0; i < rows.size(); i++) {
            final int idx = i;
            Interval it = rows.get(i);
            if (!it.date().equals(lastDate)) {
                lastDate = it.date();
                TextView d = text(getContext(), lastDate, 11, GRAY, true);
                d.setPadding(dp(10), dp(6), 0, dp(4));
                d.setBackgroundColor(0xFFE8EEF5);
                table.addView(d, new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout r = new LinearLayout(getContext());
            r.setBackgroundColor(i == selected ? 0xFFDCE8F7 : (i % 2 == 0 ? Color.WHITE : 0xFFF7F9FC));
            r.addView(cell(it.clock(), W_TIME, TEXT, true, Gravity.START));
            Interval prev = i + 1 < rows.size() ? rows.get(i + 1) : null;
            for (String k : cols) {
                String v = it.cols.get(k);
                if (v == null) v = "";
                boolean fin = k.toLowerCase().contains("final");
                if (isFlag(k)) {
                    boolean yes = v.equalsIgnoreCase("y") || v.equalsIgnoreCase("yes");
                    r.addView(cell(v, W_FLAG, yes ? FLAG : GRAY, yes, Gravity.CENTER));
                } else {
                    double n = num(v);
                    String sv = Double.isNaN(n) ? v : money.format(n);
                    int color = fin ? NAVY : TEXT;
                    if (fin && prev != null && !Double.isNaN(n)) {
                        double pv = num(prev.cols.get(k));
                        if (!Double.isNaN(pv) && n > pv) {
                            sv = "▲ " + sv;
                            color = UP;
                        } else if (!Double.isNaN(pv) && n < pv) {
                            sv = "▼ " + sv;
                            color = DOWN;
                        }
                    }
                    r.addView(cell(sv, W_NUM, color, fin, Gravity.END));
                }
            }
            r.setOnClickListener(v -> select(idx));
            table.addView(r);
        }
    }

    private void select(int idx) {
        selected = selected == idx ? -1 : idx;
        chart.setData(rows, selected);
        buildTable();
    }

    private TextView cell(String s, int wDp, int color, boolean bold, int gravity) {
        TextView t = text(getContext(), s, 13, color, bold);
        t.setGravity(gravity | Gravity.CENTER_VERTICAL);
        t.setPadding(dp(10), dp(10), dp(10), dp(10));
        t.setSingleLine(true);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp), -2));
        return t;
    }

    // ------------------------------------------------------------------ helpers

    private TextView stat(Context c, LinearLayout parent, String label) {
        LinearLayout box = card(c);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(8), dp(12), dp(8), dp(12));
        TextView l = text(c, label, 10, GRAY, true);
        l.setLetterSpacing(0.06f);
        box.addView(l);
        TextView v = text(c, "—", 15, TEXT, true);
        v.setPadding(0, dp(4), 0, 0);
        box.addView(v);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        if (parent.getChildCount() > 0) p.leftMargin = dp(8);
        parent.addView(box, p);
        return v;
    }

    private LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(14), dp(12), dp(14), dp(12));
        l.setBackground(round(Color.WHITE, 16));
        l.setElevation(dp(1));
        return l;
    }

    private LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int color, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(r));
        return d;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        return p;
    }

    private String fmt(double v) {
        return Double.isNaN(v) ? "—" : money.format(v);
    }

    static double num(String v) {
        if (v == null) return Double.NaN;
        String t = v.replace(",", "").replace("'", "").trim();
        if (t.isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(t);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ chart

    /** Line graph of Final LMP, one point per interval, oldest on the left. */
    class ChartView extends View {
        private final List<Interval> data = new ArrayList<>();
        private int sel = -1;
        private boolean bars = false;
        private final List<String> cols = new ArrayList<>();

        void setMode(boolean b, List<String> numeric) {
            bars = b;
            cols.clear();
            cols.addAll(numeric);
            invalidate();
        }
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final DecimalFormat axis = new DecimalFormat("#,##0");
        private final DecimalFormat k1 = new DecimalFormat("0.0");

        ChartView(Context c) {
            super(c);
        }

        void setData(List<Interval> newestFirst, int selNewestFirst) {
            data.clear();
            data.addAll(newestFirst);
            java.util.Collections.reverse(data);
            sel = selNewestFirst < 0 ? -1 : data.size() - 1 - selNewestFirst;
            invalidate();
        }

        private String compact(double v) {
            return Math.abs(v) >= 1000 ? k1.format(v / 1000) + "k" : axis.format(v);
        }

        private float left() {
            return dp(44);
        }

        private float right() {
            return getWidth() - dp(14);
        }

        private float xOf(int i) {
            int n = data.size();
            if (bars) return left() + (right() - left()) * (i + 0.5f) / Math.max(1, n + projTimes.size());
            int total = n + proj.size();
            return total <= 1 ? (left() + right()) / 2 : left() + (right() - left()) * i / (total - 1f);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (data.isEmpty()) return false;
            if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
            if (e.getAction() == MotionEvent.ACTION_UP) {
                int best = -1;
                float bd = Float.MAX_VALUE;
                for (int i = 0; i < data.size(); i++) {
                    float d = Math.abs(e.getX() - xOf(i));
                    if (d < bd) {
                        bd = d;
                        best = i;
                    }
                }
                if (best >= 0) select(data.size() - 1 - best);
                performClick();
                return true;
            }
            return super.onTouchEvent(e);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        /** Grouped bars: one group per interval, one bar per LMP column. */
        private void drawBars(Canvas c) {
            float w = getWidth(), h = getHeight();
            float top = dp(34), bottom = h - dp(26), left = left(), right = right();
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.DEFAULT);
            int n = data.size();
            double mn = 0, mx = -Double.MAX_VALUE;
            for (Interval it : data)
                for (String k : cols) {
                    double v = num(it.cols.get(k));
                    if (Double.isNaN(v)) continue;
                    mn = Math.min(mn, v);
                    mx = Math.max(mx, v);
                }
            for (String k : cols) {
                List<Forecast.Point> fl = projCols.get(k);
                if (fl != null) for (Forecast.Point fp : fl) {
                    mn = Math.min(mn, fp.value);
                    mx = Math.max(mx, fp.value);
                }
            }
            if (n == 0 || mx == -Double.MAX_VALUE) {
                p.setColor(GRAY);
                p.setTextSize(dp(12));
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText("No data yet", w / 2, h / 2, p);
                return;
            }
            if (mx - mn < 1e-9) mx = mn + 1;
            mx += (mx - mn) * 0.08;
            final double MN = mn, MX = mx;

            p.setTextSize(dp(10));
            p.setStrokeWidth(dp(1));
            for (int i = 0; i <= 4; i++) {
                double v = MN + (MX - MN) * i / 4.0;
                float y = (float) (bottom - (v - MN) / (MX - MN) * (bottom - top));
                p.setColor(0xFFE8ECF1);
                c.drawLine(left, y, right, y, p);
                p.setColor(GRAY);
                p.setTextAlign(Paint.Align.RIGHT);
                c.drawText(compact(v), left - dp(6), y + dp(4), p);
            }
            float zeroY = (float) (bottom - (0 - MN) / (MX - MN) * (bottom - top));
            if (MN < 0) {
                p.setColor(0xFF9AA5B1);
                c.drawLine(left, zeroY, right, zeroY, p);
            }

            int fsteps = projTimes.size();
            float slot = (right - left) / (n + fsteps);
            if (sel >= 0 && sel < n) {
                p.setColor(0x220F4271);
                c.drawRect(left + slot * sel, top - dp(8), left + slot * (sel + 1), bottom, p);
            }
            float group = slot * 0.82f, bw = group / cols.size();
            for (int i = 0; i < n; i++) {
                float gx = left + slot * i + (slot - group) / 2;
                for (int k = 0; k < cols.size(); k++) {
                    double v = num(data.get(i).cols.get(cols.get(k)));
                    if (Double.isNaN(v)) continue;
                    float y = (float) (bottom - (v - MN) / (MX - MN) * (bottom - top));
                    int col = PALETTE[k % PALETTE.length];
                    p.setColor(sel < 0 || i == sel ? col : (col & 0x00FFFFFF) | 0x66000000);
                    c.drawRect(gx + bw * k + bw * 0.08f, Math.min(y, zeroY), gx + bw * (k + 1) - bw * 0.08f, Math.max(y, zeroY), p);
                }
            }

            // forecast bars: dashed outlines, light fill
            if (fsteps > 0) {
                float gap = left + slot * n;
                p.setColor(0x558E24AA);
                p.setStrokeWidth(dp(1));
                c.drawLine(gap, top - dp(6), gap, bottom, p);
                DashPathEffect dash = new DashPathEffect(new float[]{dp(4), dp(3)}, 0);
                for (int f = 0; f < fsteps; f++) {
                    float gx = left + slot * (n + f) + (slot - group) / 2;
                    for (int k = 0; k < cols.size(); k++) {
                        List<Forecast.Point> fl = projCols.get(cols.get(k));
                        if (fl == null || f >= fl.size()) continue;
                        double v = fl.get(f).value;
                        float y = (float) (bottom - (v - MN) / (MX - MN) * (bottom - top));
                        int col = PALETTE[k % PALETTE.length];
                        RectF r = new RectF(gx + bw * k + bw * 0.08f, Math.min(y, zeroY), gx + bw * (k + 1) - bw * 0.08f, Math.max(y, zeroY));
                        p.setStyle(Paint.Style.FILL);
                        p.setColor((col & 0x00FFFFFF) | 0x22000000);
                        c.drawRect(r, p);
                        p.setStyle(Paint.Style.STROKE);
                        p.setStrokeWidth(dp(1.5f));
                        p.setPathEffect(dash);
                        p.setColor(col);
                        c.drawRect(r, p);
                        p.setPathEffect(null);
                        p.setStyle(Paint.Style.FILL);
                    }
                    p.setTextSize(dp(10));
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setColor(0xFF8E24AA);
                    c.drawText(projTimes.get(f), left + slot * (n + f + 0.5f), h - dp(8), p);
                }
            }

            p.setTextSize(dp(10));
            p.setTextAlign(Paint.Align.CENTER);
            int every = slot >= dp(30) ? 1 : (int) Math.ceil(dp(30) / slot);
            for (int i = 0; i < n; i++) {
                if (i % every != 0 && i != n - 1 && i != sel) continue;
                p.setColor(i == sel ? NAVY : GRAY);
                c.drawText(data.get(i).clock(), left + slot * (i + 0.5f), h - dp(8), p);
            }

            if (sel >= 0 && sel < n) {
                Interval it = data.get(sel);
                List<String> lines = new ArrayList<>();
                lines.add(it.time);
                for (String k : cols) lines.add(k + "  " + money.format(num(it.cols.get(k))));
                p.setTextSize(dp(11));
                p.setTextAlign(Paint.Align.LEFT);
                float tw = 0;
                for (String l : lines) tw = Math.max(tw, p.measureText(l));
                float bwid = tw + dp(16), bh = lines.size() * dp(15) + dp(10);
                float cx = left + slot * (sel + 0.5f);
                float bx = cx + dp(10) + bwid < right ? cx + dp(10) : Math.max(left, cx - dp(10) - bwid);
                RectF box = new RectF(bx, top, bx + bwid, top + bh);
                p.setColor(0xF2FFFFFF);
                c.drawRoundRect(box, dp(8), dp(8), p);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(0xFFCFD8E3);
                c.drawRoundRect(box, dp(8), dp(8), p);
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < lines.size(); i++) {
                    p.setColor(i == 0 ? TEXT : PALETTE[(i - 1) % PALETTE.length]);
                    p.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    c.drawText(lines.get(i), bx + dp(8), box.top + dp(16) + i * dp(15), p);
                }
                p.setTypeface(Typeface.DEFAULT);
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            if (bars && !cols.isEmpty()) {
                drawBars(c);
                return;
            }
            float w = getWidth(), h = getHeight();
            float top = dp(34), bottom = h - dp(26), left = left(), right = right();
            p.setShader(null);
            p.setPathEffect(null);
            p.setTypeface(Typeface.DEFAULT);
            p.setStyle(Paint.Style.FILL);
            int n = data.size();
            double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
            for (Interval it : data) {
                if (Double.isNaN(it.fin)) continue;
                mn = Math.min(mn, it.fin);
                mx = Math.max(mx, it.fin);
            }
            for (Forecast.Point fp : proj) {
                mn = Math.min(mn, fp.low);
                mx = Math.max(mx, fp.high);
            }
            if (n == 0 || mn == Double.MAX_VALUE) {
                p.setColor(GRAY);
                p.setTextSize(dp(12));
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText("No data yet", w / 2, h / 2, p);
                return;
            }
            double span = mx - mn;
            if (span < 1e-9) span = Math.max(1, Math.abs(mx) * 0.1);
            mn -= span * 0.12;
            mx += span * 0.12;
            final double MN = mn, MX = mx;

            // grid + y axis
            p.setTextSize(dp(10));
            p.setStrokeWidth(dp(1));
            for (int i = 0; i <= 4; i++) {
                double v = MN + (MX - MN) * i / 4.0;
                float y = (float) (bottom - (v - MN) / (MX - MN) * (bottom - top));
                p.setColor(0xFFE8ECF1);
                c.drawLine(left, y, right, y, p);
                p.setColor(GRAY);
                p.setTextAlign(Paint.Align.RIGHT);
                c.drawText(compact(v), left - dp(6), y + dp(4), p);
            }

            float[] xs = new float[n], ys = new float[n];
            for (int i = 0; i < n; i++) {
                xs[i] = xOf(i);
                double v = data.get(i).fin;
                ys[i] = Double.isNaN(v) ? Float.NaN : (float) (bottom - (v - MN) / (MX - MN) * (bottom - top));
            }

            // selected guide
            if (sel >= 0 && sel < n) {
                p.setColor(0x330F4271);
                p.setStrokeWidth(dp(2));
                c.drawLine(xs[sel], top - dp(8), xs[sel], bottom, p);
            }

            // area + line
            Path line = new Path(), area = new Path();
            boolean started = false;
            float firstX = 0, lastX = 0;
            for (int i = 0; i < n; i++) {
                if (Float.isNaN(ys[i])) continue;
                if (!started) {
                    line.moveTo(xs[i], ys[i]);
                    area.moveTo(xs[i], bottom);
                    area.lineTo(xs[i], ys[i]);
                    firstX = xs[i];
                    started = true;
                } else {
                    line.lineTo(xs[i], ys[i]);
                    area.lineTo(xs[i], ys[i]);
                }
                lastX = xs[i];
            }
            if (started) {
                area.lineTo(lastX, bottom);
                area.close();
                p.setShader(new android.graphics.LinearGradient(0, top, 0, bottom, 0x440F4271, 0x000F4271, android.graphics.Shader.TileMode.CLAMP));
                c.drawPath(area, p);
                p.setShader(null);
                p.setColor(NAVY);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2.5f));
                p.setStrokeJoin(Paint.Join.ROUND);
                c.drawPath(line, p);
                p.setStyle(Paint.Style.FILL);
            }

            // projection: shaded 80% range + dashed line from the last actual point
            if (!proj.isEmpty() && n > 0 && !Float.isNaN(ys[n - 1])) {
                Path band = new Path(), pl = new Path();
                band.moveTo(xs[n - 1], ys[n - 1]);
                pl.moveTo(xs[n - 1], ys[n - 1]);
                for (int k = 0; k < proj.size(); k++) {
                    float x = xOf(n + k);
                    band.lineTo(x, (float) (bottom - (proj.get(k).high - MN) / (MX - MN) * (bottom - top)));
                    pl.lineTo(x, (float) (bottom - (proj.get(k).value - MN) / (MX - MN) * (bottom - top)));
                }
                for (int k = proj.size() - 1; k >= 0; k--) {
                    band.lineTo(xOf(n + k), (float) (bottom - (proj.get(k).low - MN) / (MX - MN) * (bottom - top)));
                }
                band.close();
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x228E24AA);
                c.drawPath(band, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setColor(0xFF8E24AA);
                p.setPathEffect(new DashPathEffect(new float[]{dp(6), dp(4)}, 0));
                c.drawPath(pl, p);
                p.setPathEffect(null);
                p.setStyle(Paint.Style.FILL);
                p.setTextAlign(Paint.Align.CENTER);
                float pslot = (right - left) / Math.max(1, n + proj.size() - 1f);
                int pevery = pslot >= dp(30) ? 1 : (int) Math.ceil(dp(30) / pslot);
                for (int k = 0; k < proj.size(); k++) {
                    float x = xOf(n + k);
                    float y = (float) (bottom - (proj.get(k).value - MN) / (MX - MN) * (bottom - top));
                    p.setColor(Color.WHITE);
                    c.drawCircle(x, y, dp(4), p);
                    p.setColor(0xFF8E24AA);
                    c.drawCircle(x, y, dp(2.5f), p);
                    if ((n + k) % pevery == 0 || k == proj.size() - 1) {
                        p.setTextSize(dp(10));
                        c.drawText(k < projTimes.size() ? projTimes.get(k) : "", x, h - dp(8), p);
                    }
                }
                // divider between actual and projected
                p.setColor(0x558E24AA);
                p.setStrokeWidth(dp(1));
                c.drawLine(xs[n - 1], top - dp(6), xs[n - 1], bottom, p);
            }

            // points, value labels, time labels
            int tot = n + proj.size();
            boolean roomy = tot <= 1 || (right - left) / (tot - 1f) >= dp(30);
            int every = roomy ? 1 : (int) Math.ceil(dp(30) / ((right - left) / Math.max(1, tot - 1f)));
            for (int i = 0; i < n; i++) {
                if (Float.isNaN(ys[i])) continue;
                boolean isSel = i == sel;
                p.setColor(Color.WHITE);
                c.drawCircle(xs[i], ys[i], dp(isSel ? 7 : 5), p);
                p.setColor(isSel ? NAVY_DARK : NAVY);
                c.drawCircle(xs[i], ys[i], dp(isSel ? 5 : 3.5f), p);
                if (i % every == 0 || i == n - 1 || isSel) {
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(dp(9));
                    p.setColor(TEXT);
                    c.drawText(compact(data.get(i).fin), xs[i], ys[i] - dp(9), p);
                    p.setTextSize(dp(10));
                    p.setColor(isSel ? NAVY : GRAY);
                    c.drawText(data.get(i).clock(), xs[i], h - dp(8), p);
                }
            }

            // tooltip for the selected interval
            if (sel >= 0 && sel < n) {
                Interval it = data.get(sel);
                String l1 = it.time, l2 = "Final LMP " + money.format(it.fin);
                p.setTextSize(dp(11));
                p.setTextAlign(Paint.Align.LEFT);
                float tw = Math.max(p.measureText(l1), p.measureText(l2));
                float bw = tw + dp(16), bh = dp(38);
                float bx = Math.max(left, Math.min(xs[sel] - bw / 2, right - bw));
                RectF box = new RectF(bx, dp(0), bx + bw, bh);
                p.setColor(NAVY);
                c.drawRoundRect(box, dp(8), dp(8), p);
                p.setColor(0xCCFFFFFF);
                c.drawText(l1, bx + dp(8), dp(15), p);
                p.setColor(Color.WHITE);
                p.setTypeface(Typeface.DEFAULT_BOLD);
                c.drawText(l2, bx + dp(8), dp(31), p);
                p.setTypeface(Typeface.DEFAULT);
            }
        }
    }
}
