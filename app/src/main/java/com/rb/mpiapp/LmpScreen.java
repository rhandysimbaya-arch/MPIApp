package com.rb.mpiapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;

/** Native phone screen for DIPC LMPs of one price node. Built in code, no website chrome. */
public class LmpScreen extends FrameLayout {

    public static class Interval {
        public String time = "";
        public double fin = Double.NaN;
        public double rtd = Double.NaN;
        public final List<String[]> extra = new ArrayList<>();
    }

    public interface Actions {
        void refresh();
        void older();
        void changeNode();
        void website();
    }

    private static final int NAVY = 0xFF0F4271;
    private static final int NAVY_DARK = 0xFF071E36;
    private static final int BG = 0xFFF1F4F8;
    private static final int TEXT = 0xFF1B2330;
    private static final int GRAY = 0xFF6B7685;
    private static final int UP = 0xFFC62828;
    private static final int DOWN = 0xFF2E7D32;

    private final DecimalFormat money = new DecimalFormat("#,##0.00");
    private final Actions actions;

    private final LinearLayout content;
    private final LinearLayout statusBox;
    private final View statusWrap;
    private final ProgressBar statusSpin;
    private final TextView statusText;
    private final TextView statusAction;
    private final TextView statusDetails;

    private final TextView tvNode, tvLatestTime, tvLatest, tvRtd, tvChange;
    private final ChartView chart;
    private final TextView tvMin, tvAvg, tvMax, tvCount;
    private final LinearLayout list;
    private final TextView btnOlder;
    private final TextView tvInfo;

    public LmpScreen(Context c, Actions a) {
        super(c);
        actions = a;
        setBackgroundColor(BG);
        setClickable(true); // swallow touches so the website underneath can't be used

        ScrollView sv = new ScrollView(c);
        sv.setFillViewport(true);
        addView(sv, new LayoutParams(-1, -1));
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(14), dp(14), dp(24));
        sv.addView(content, new ViewGroup.LayoutParams(-1, -2));

        // ---- hero card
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

        // ---- chart card
        LinearLayout chartCard = card(c);
        TextView ct = text(c, "Trend (loaded intervals)", 13, TEXT, true);
        chartCard.addView(ct);
        chart = new ChartView(c);
        chartCard.addView(chart, new LinearLayout.LayoutParams(-1, dp(150)));
        content.addView(chartCard, lp(-1, -2, 12));

        // ---- stats
        LinearLayout stats = new LinearLayout(c);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        tvMin = stat(c, stats, "MIN");
        tvAvg = stat(c, stats, "AVERAGE");
        tvMax = stat(c, stats, "MAX");
        content.addView(stats, lp(-1, -2, 12));

        // ---- list
        LinearLayout listHead = row(c);
        listHead.setPadding(dp(4), dp(18), dp(4), dp(6));
        TextView lh = text(c, "Intervals", 16, TEXT, true);
        listHead.addView(lh, new LinearLayout.LayoutParams(0, -2, 1));
        tvCount = text(c, "", 12, GRAY, false);
        listHead.addView(tvCount);
        content.addView(listHead);

        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(round(Color.WHITE, 16));
        list.setElevation(dp(1));
        content.addView(list, lp(-1, -2, 0));

        btnOlder = text(c, "Load older intervals", 14, NAVY, true);
        btnOlder.setGravity(Gravity.CENTER);
        btnOlder.setPadding(0, dp(14), 0, dp(14));
        btnOlder.setBackground(round(0xFFE3EAF3, 14));
        btnOlder.setOnClickListener(v -> actions.older());
        content.addView(btnOlder, lp(-1, -2, 12));

        TextView web = text(c, "Open website view", 13, GRAY, false);
        web.setGravity(Gravity.CENTER);
        web.setPadding(0, dp(14), 0, dp(4));
        web.setOnClickListener(v -> actions.website());
        content.addView(web);

        // ---- status overlay (loading / error)
        statusBox = new LinearLayout(c);
        statusBox.setOrientation(LinearLayout.VERTICAL);
        statusBox.setGravity(Gravity.CENTER);
        statusBox.setBackgroundColor(BG);
        statusBox.setPadding(dp(24), dp(40), dp(24), dp(24));
        statusBox.setClickable(true);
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
        statusScroll.addView(statusBox, new ViewGroup.LayoutParams(-1, -2));
        statusScroll.setBackgroundColor(BG);
        statusWrap = statusScroll;
        addView(statusScroll, new LayoutParams(-1, -1));
    }

    // ------------------------------------------------------------------ state

    public void showLoading(String msg) {
        statusWrap.setVisibility(VISIBLE);
        statusDetails.setVisibility(GONE);
        statusSpin.setVisibility(VISIBLE);
        statusText.setText(msg);
        statusAction.setVisibility(GONE);
    }

    public void showError(String msg) {
        showError(msg, null);
    }

    public void showError(String msg, String details) {
        statusWrap.setVisibility(VISIBLE);
        statusDetails.setText(details == null ? "" : "Details for support:\n" + details);
        statusDetails.setVisibility(details == null || details.isEmpty() ? GONE : VISIBLE);
        statusSpin.setVisibility(GONE);
        statusText.setText(msg);
        statusAction.setText("Try again");
        statusAction.setVisibility(VISIBLE);
        statusAction.setOnClickListener(v -> actions.refresh());
    }

    public void setInfo(String s) {
        tvInfo.setText(s);
    }

    public void setOlderBusy(boolean busy) {
        btnOlder.setEnabled(!busy);
        btnOlder.setText(busy ? "Loading..." : "Load older intervals");
    }

    public void setData(String node, List<Interval> rows, boolean canOlder) {
        statusWrap.setVisibility(GONE);
        setOlderBusy(false);
        btnOlder.setVisibility(canOlder ? VISIBLE : GONE);
        tvNode.setText(node);
        list.removeAllViews();
        if (rows.isEmpty()) {
            tvLatest.setText("—");
            tvLatestTime.setText("No intervals found");
            return;
        }
        Interval last = rows.get(0); // newest first
        tvLatest.setText(fmt(last.fin));
        tvLatestTime.setText("Interval ending " + last.time);
        tvRtd.setText(Double.isNaN(last.rtd) ? "" : "RTD LMP  " + fmt(last.rtd));
        if (rows.size() > 1 && !Double.isNaN(rows.get(1).fin) && !Double.isNaN(last.fin)) {
            double d = last.fin - rows.get(1).fin;
            tvChange.setText((d > 0 ? "▲ " : d < 0 ? "▼ " : "● ") + money.format(Math.abs(d)));
        } else {
            tvChange.setText("");
        }

        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, sum = 0;
        int n = 0;
        List<Double> series = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) {
            double v = rows.get(i).fin;
            if (Double.isNaN(v)) continue;
            series.add(v);
            min = Math.min(min, v);
            max = Math.max(max, v);
            sum += v;
            n++;
        }
        tvMin.setText(n == 0 ? "—" : money.format(min));
        tvMax.setText(n == 0 ? "—" : money.format(max));
        tvAvg.setText(n == 0 ? "—" : money.format(sum / n));
        chart.setData(series);
        tvCount.setText(rows.size() + " intervals");

        for (int i = 0; i < rows.size(); i++) {
            Interval it = rows.get(i);
            Interval prev = i + 1 < rows.size() ? rows.get(i + 1) : null;
            list.addView(rowView(it, prev, i == rows.size() - 1));
        }
    }

    // ------------------------------------------------------------------ pieces

    private View rowView(Interval it, Interval prev, boolean lastRow) {
        Context c = getContext();
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));

        String date = it.time, clock = it.time;
        int sp = it.time.lastIndexOf(' ');
        if (sp > 0) {
            date = it.time.substring(0, sp);
            clock = it.time.substring(sp + 1);
        }
        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(c, clock, 17, TEXT, true));
        left.addView(text(c, date, 12, GRAY, false));
        r.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        LinearLayout priceRow = new LinearLayout(c);
        priceRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        if (prev != null && !Double.isNaN(prev.fin) && !Double.isNaN(it.fin) && it.fin != prev.fin) {
            boolean up = it.fin > prev.fin;
            TextView arrow = text(c, up ? "▲" : "▼", 11, up ? UP : DOWN, true);
            arrow.setPadding(0, 0, dp(6), 0);
            priceRow.addView(arrow);
        }
        priceRow.addView(text(c, fmt(it.fin), 17, NAVY, true));
        right.addView(priceRow);
        StringBuilder sub = new StringBuilder();
        if (!Double.isNaN(it.rtd)) sub.append("RTD ").append(fmt(it.rtd));
        for (String[] kv : it.extra) {
            if (sub.length() > 0) sub.append("  •  ");
            sub.append(kv[0]).append(' ').append(kv[1]);
        }
        TextView st = text(c, sub.toString(), 12, GRAY, false);
        st.setGravity(Gravity.END);
        st.setMaxLines(2);
        st.setEllipsize(TextUtils.TruncateAt.END);
        right.addView(st);
        r.addView(right, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(r);
        if (!lastRow) {
            View div = new View(c);
            div.setBackgroundColor(0xFFE8ECF1);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, 1);
            dl.leftMargin = dp(16);
            dl.rightMargin = dp(16);
            wrap.addView(div, dl);
        }
        return wrap;
    }

    private TextView stat(Context c, LinearLayout parent, String label) {
        LinearLayout box = card(c);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(8), dp(12), dp(8), dp(12));
        TextView l = text(c, label, 10, GRAY, true);
        l.setLetterSpacing(0.08f);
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

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Small line chart, oldest on the left. */
    static class ChartView extends View {
        private final List<Double> data = new ArrayList<>();
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final DecimalFormat f = new DecimalFormat("#,##0");

        ChartView(Context c) {
            super(c);
            float d = getResources().getDisplayMetrics().density;
            line.setColor(NAVY);
            line.setStrokeWidth(2.5f * d);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            grid.setColor(0xFFE8ECF1);
            grid.setStrokeWidth(d);
            dot.setColor(NAVY);
            label.setColor(GRAY);
            label.setTextSize(10 * d);
        }

        void setData(List<Double> v) {
            data.clear();
            data.addAll(v);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float w = getWidth(), h = getHeight();
            float top = 14 * d, bottom = h - 8 * d, left = 4 * d, right = w - 4 * d;
            for (int i = 0; i < 3; i++) {
                float y = top + (bottom - top) * i / 2f;
                c.drawLine(left, y, right, y, grid);
            }
            if (data.size() < 2) {
                c.drawText(data.isEmpty() ? "No data" : "Need more intervals for a trend", left, h / 2, label);
                return;
            }
            double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
            for (double v : data) {
                mn = Math.min(mn, v);
                mx = Math.max(mx, v);
            }
            if (mx - mn < 1e-9) {
                mx += 1;
                mn -= 1;
            }
            Path p = new Path(), area = new Path();
            for (int i = 0; i < data.size(); i++) {
                float x = left + (right - left) * i / (data.size() - 1f);
                float y = (float) (bottom - (data.get(i) - mn) / (mx - mn) * (bottom - top));
                if (i == 0) {
                    p.moveTo(x, y);
                    area.moveTo(x, bottom);
                }
                p.lineTo(x, y);
                area.lineTo(x, y);
                if (i == data.size() - 1) {
                    area.lineTo(x, bottom);
                    area.close();
                    fill.setShader(new LinearGradient(0, top, 0, bottom, 0x550F4271, 0x000F4271, Shader.TileMode.CLAMP));
                    c.drawPath(area, fill);
                    c.drawPath(p, line);
                    c.drawCircle(x, y, 4 * d, dot);
                }
            }
            c.drawText(f.format(mx), left + 2 * d, top - 3 * d, label);
            c.drawText(f.format(mn), left + 2 * d, bottom - 3 * d, label);
        }
    }
}
