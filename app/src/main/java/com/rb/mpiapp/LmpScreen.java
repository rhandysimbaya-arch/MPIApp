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
    private final LinearLayout chips;
    private final ChartView chart;
    private final LinearLayout table;
    private final TextView btnOlder;

    private List<Interval> rows = new ArrayList<>();
    private final List<String> numericCols = new ArrayList<>();
    private final Set<String> shown = new LinkedHashSet<>();
    private int selected = -1; // index into rows (newest first)

    public LmpScreen(Context c, Actions a) {
        super(c);
        actions = a;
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
        chartCard.addView(text(c, "LMP per interval", 15, TEXT, true));
        TextView hint = text(c, "Tap a bar or a table row to see that interval. Tap a series to show or hide it.", 11, GRAY, false);
        hint.setPadding(0, dp(2), 0, dp(8));
        chartCard.addView(hint);
        HorizontalScrollView chipScroll = new HorizontalScrollView(c);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(c);
        chipScroll.addView(chips);
        chartCard.addView(chipScroll);
        HorizontalScrollView chartScroll = new HorizontalScrollView(c);
        chartScroll.setHorizontalScrollBarEnabled(false);
        chart = new ChartView(c);
        chartScroll.addView(chart, new FrameLayout.LayoutParams(-2, dp(260)));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, dp(260));
        cp.topMargin = dp(8);
        chartCard.addView(chartScroll, cp);
        content.addView(chartCard, lp(-1, -2, 12));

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
        buildChips();
        int w = Math.max(getResources().getDisplayMetrics().widthPixels - dp(52), dp(48) + rows.size() * dp(40));
        chart.setLayoutParams(new FrameLayout.LayoutParams(w, dp(260)));
        chart.setData(rows, numericCols, shown, selected);
        buildTable();
    }

    // ------------------------------------------------------------------ sections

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

    private void buildChips() {
        chips.removeAllViews();
        for (int i = 0; i < numericCols.size(); i++) {
            final String k = numericCols.get(i);
            final int col = PALETTE[i % PALETTE.length];
            boolean on = shown.contains(k);
            TextView chip = text(getContext(), "● " + k, 12, on ? Color.WHITE : col, true);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(16));
            if (on) {
                bg.setColor(col);
            } else {
                bg.setColor(Color.WHITE);
                bg.setStroke(dp(1), col);
            }
            chip.setBackground(bg);
            chip.setOnClickListener(v -> {
                if (shown.contains(k)) {
                    if (shown.size() > 1) shown.remove(k);
                } else {
                    shown.add(k);
                }
                buildChips();
                chart.setData(rows, numericCols, shown, selected);
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.rightMargin = dp(6);
            chips.addView(chip, p);
        }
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
        chart.setData(rows, numericCols, shown, selected);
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

    /** Per-interval chart: the first visible series as bars, the others as lines. Oldest on the left. */
    class ChartView extends View {
        private List<Interval> data = new ArrayList<>();
        private List<String> series = new ArrayList<>();
        private List<String> on = new ArrayList<>();
        private int sel = -1;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final DecimalFormat axis = new DecimalFormat("#,##0");
        private final DecimalFormat k1 = new DecimalFormat("0.0");

        ChartView(Context c) {
            super(c);
        }

        void setData(List<Interval> newestFirst, List<String> all, Set<String> visible, int selNewestFirst) {
            data = new ArrayList<>(newestFirst);
            java.util.Collections.reverse(data);
            series = new ArrayList<>(all);
            on = new ArrayList<>();
            for (String s : all) if (visible.contains(s)) on.add(s);
            sel = selNewestFirst < 0 ? -1 : data.size() - 1 - selNewestFirst;
            invalidate();
        }

        private int colorOf(String s) {
            int i = series.indexOf(s);
            return PALETTE[(i < 0 ? 0 : i) % PALETTE.length];
        }

        private String compact(double v) {
            return Math.abs(v) >= 1000 ? k1.format(v / 1000) + "k" : axis.format(v);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (data.isEmpty()) return false;
            if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
            if (e.getAction() == MotionEvent.ACTION_UP) {
                float left = dp(46), right = getWidth() - dp(8);
                float slot = (right - left) / data.size();
                int i = (int) ((e.getX() - left) / slot);
                if (i >= 0 && i < data.size()) select(data.size() - 1 - i);
                performClick();
                return true;
            }
            return super.onTouchEvent(e);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private float yOf(double v, double mn, double mx, float top, float bottom) {
            return (float) (bottom - (v - mn) / (mx - mn) * (bottom - top));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float left = dp(46), right = w - dp(8), top = dp(30), bottom = h - dp(28);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.DEFAULT);
            if (data.isEmpty() || on.isEmpty()) {
                p.setColor(GRAY);
                p.setTextSize(dp(12));
                c.drawText("No data", left, h / 2, p);
                return;
            }
            double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
            for (Interval it : data)
                for (String s : on) {
                    double v = num(it.cols.get(s));
                    if (Double.isNaN(v)) continue;
                    mn = Math.min(mn, v);
                    mx = Math.max(mx, v);
                }
            if (mn == Double.MAX_VALUE) return;
            mn = Math.min(mn, 0);
            if (mx - mn < 1e-9) mx = mn + 1;
            mx += (mx - mn) * 0.08;

            // grid + y axis
            p.setTextSize(dp(10));
            p.setStrokeWidth(dp(1));
            for (int i = 0; i <= 4; i++) {
                double v = mn + (mx - mn) * i / 4.0;
                float y = yOf(v, mn, mx, top, bottom);
                p.setColor(0xFFE8ECF1);
                c.drawLine(left, y, right, y, p);
                p.setColor(GRAY);
                p.setTextAlign(Paint.Align.RIGHT);
                c.drawText(compact(v), left - dp(6), y + dp(4), p);
            }
            float zeroY = yOf(0, mn, mx, top, bottom);
            if (mn < 0) {
                p.setColor(0xFF9AA5B1);
                c.drawLine(left, zeroY, right, zeroY, p);
            }

            int n = data.size();
            float slot = (right - left) / n;

            if (sel >= 0 && sel < n) {
                p.setColor(0x220F4271);
                c.drawRect(left + slot * sel, top - dp(14), left + slot * (sel + 1), bottom, p);
            }

            // bars
            String barS = on.get(0);
            int barC = colorOf(barS);
            float bw = Math.min(slot * 0.62f, dp(30));
            p.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < n; i++) {
                double v = num(data.get(i).cols.get(barS));
                if (Double.isNaN(v)) continue;
                float cx = left + slot * (i + 0.5f);
                float y = yOf(v, mn, mx, top, bottom);
                p.setColor(i == sel ? NAVY_DARK : (barC & 0x00FFFFFF) | 0xCC000000);
                c.drawRoundRect(new RectF(cx - bw / 2, Math.min(y, zeroY), cx + bw / 2, Math.max(y, zeroY)), dp(3), dp(3), p);
                if (slot >= dp(30)) {
                    p.setColor(TEXT);
                    p.setTextSize(dp(9));
                    c.drawText(compact(v), cx, Math.min(y, zeroY) - dp(4), p);
                }
            }

            // lines
            for (int sIdx = 1; sIdx < on.size(); sIdx++) {
                String s = on.get(sIdx);
                p.setColor(colorOf(s));
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setPathEffect(sIdx % 2 == 0 ? new DashPathEffect(new float[]{dp(6), dp(4)}, 0) : null);
                Path path = new Path();
                boolean started = false;
                for (int i = 0; i < n; i++) {
                    double v = num(data.get(i).cols.get(s));
                    if (Double.isNaN(v)) continue;
                    float x = left + slot * (i + 0.5f), y = yOf(v, mn, mx, top, bottom);
                    if (!started) {
                        path.moveTo(x, y);
                        started = true;
                    } else {
                        path.lineTo(x, y);
                    }
                }
                c.drawPath(path, p);
                p.setPathEffect(null);
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < n; i++) {
                    double v = num(data.get(i).cols.get(s));
                    if (Double.isNaN(v)) continue;
                    c.drawCircle(left + slot * (i + 0.5f), yOf(v, mn, mx, top, bottom), dp(i == sel ? 5 : 3), p);
                }
            }

            // x labels
            p.setTextSize(dp(10));
            p.setTextAlign(Paint.Align.CENTER);
            int every = slot >= dp(34) ? 1 : (int) Math.ceil(dp(34) / slot);
            for (int i = 0; i < n; i++) {
                if (i % every != 0 && i != n - 1 && i != sel) continue;
                p.setColor(i == sel ? NAVY : GRAY);
                c.drawText(data.get(i).clock(), left + slot * (i + 0.5f), h - dp(10), p);
            }

            // tooltip
            if (sel >= 0 && sel < n) {
                Interval it = data.get(sel);
                List<String> lines = new ArrayList<>();
                lines.add(it.time);
                for (String s : on) lines.add(s + ": " + money.format(num(it.cols.get(s))));
                p.setTextSize(dp(11));
                p.setTextAlign(Paint.Align.LEFT);
                float tw = 0;
                for (String l : lines) tw = Math.max(tw, p.measureText(l));
                float bwid = tw + dp(16), bh = lines.size() * dp(15) + dp(10);
                float cx = left + slot * (sel + 0.5f);
                float bx = Math.max(left, Math.min(cx - bwid / 2, right - bwid));
                RectF box = new RectF(bx, dp(2), bx + bwid, dp(2) + bh);
                p.setColor(0xF2FFFFFF);
                c.drawRoundRect(box, dp(8), dp(8), p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1));
                p.setColor(0xFFCFD8E3);
                c.drawRoundRect(box, dp(8), dp(8), p);
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < lines.size(); i++) {
                    p.setColor(i == 0 ? TEXT : colorOf(on.get(i - 1)));
                    p.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    c.drawText(lines.get(i), bx + dp(8), box.top + dp(16) + i * dp(15), p);
                }
                p.setTypeface(Typeface.DEFAULT);
            }
        }
    }
}
