package com.rb.mpiapp;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Final LMP forecast for the next 5 intervals (port of desktop/src/forecast.js - keep in step).
 * 1. Recent trend: damped Holt smoothing over today's last ~2 hours.
 * 2. History: how the price usually moved from this time of day over the next 25 minutes on
 *    earlier days (up to 8 weeks, saved on this phone, see LmpHistory). Days are weighted:
 *    same weekday x3, same day type (Mon-Fri / Sat-Sun) x1, other x0.3, times 0.97^days ago.
 * 3. Blend: history counts more as more (effective) days are known (none below 2, half at 5+).
 * The likely range comes from the trend's typical one-step miss and the spread of past moves.
 */
final class Forecast {

    static final long STEP = 5 * 60000L;
    private static final long DAY = 24 * 3600000L;
    private static final int AHEAD = 5;
    static final int HIST_DAYS = 56;

    /** How much an earlier day says about today: same weekday, same day type, recency. */
    private static double dayWeight(long T, int d) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(T);
        int a = c.get(Calendar.DAY_OF_WEEK);
        c.setTimeInMillis(T - d * DAY);
        int b = c.get(Calendar.DAY_OF_WEEK);
        boolean wa = a == Calendar.SATURDAY || a == Calendar.SUNDAY, wb = b == Calendar.SATURDAY || b == Calendar.SUNDAY;
        double like = a == b ? 3 : wa == wb ? 1 : 0.3;
        return like * Math.pow(0.97, d);
    }

    static final class Point {
        final String time;
        final double v, lo, hi;

        Point(String time, double v, double lo, double hi) {
            this.time = time;
            this.v = v;
            this.lo = lo;
            this.hi = hi;
        }
    }

    private Forecast() {
    }

    private static SimpleDateFormat fmt() {
        return new SimpleDateFormat("MM/dd/yyyy HH:mm", Locale.US);
    }

    /** ms -> "MM/dd/yyyy HH:mm" (the site's Interval End format, local time). */
    static String key(long ms) {
        return fmt().format(new Date(ms));
    }

    /** "M/d/yyyy H:mm" -> ms, or -1. */
    static long parseKey(String s) {
        if (s == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})/(\\d{1,2})/(\\d{4})\\s+(\\d{1,2}):(\\d{2})").matcher(s);
        if (!m.find()) return -1;
        try {
            return fmt().parse(m.group(1) + "/" + m.group(2) + "/" + m.group(3) + " " + m.group(4) + ":" + m.group(5)).getTime();
        } catch (ParseException e) {
            return -1;
        }
    }

    /** Null when there isn't enough data (fewer than 6 intervals in the last 2 hours). */
    static List<Point> forecast(Map<String, Double> hist) {
        List<long[]> idx = new ArrayList<>(); // {time, index into vals}
        List<Double> vals = new ArrayList<>();
        for (Map.Entry<String, Double> e : hist.entrySet()) {
            long t = parseKey(e.getKey());
            Double v = e.getValue();
            if (t < 0 || v == null || v.isNaN() || v.isInfinite()) continue;
            idx.add(new long[]{t, vals.size()});
            vals.add(v);
        }
        if (idx.isEmpty()) return null;
        Collections.sort(idx, (x, y) -> Long.compare(x[0], y[0]));
        long T = idx.get(idx.size() - 1)[0];
        List<Double> recent = new ArrayList<>();
        for (long[] p : idx) if (p[0] > T - 2 * 3600000L) recent.add(vals.get((int) p[1]));
        if (recent.size() < 6) return null;

        double a = 0.7, b = 0.15, phi = 0.8;
        double lvl = recent.get(0), tr = 0; // no assumed direction at the start
        List<Double> absErr = new ArrayList<>();
        for (int i = 1; i < recent.size(); i++) {
            double y = recent.get(i), f = lvl + phi * tr;
            absErr.add(Math.abs(y - f));
            double prev = lvl;
            lvl = a * y + (1 - a) * f;
            tr = b * (lvl - prev) + (1 - b) * phi * tr;
        }
        // typical one-step miss; the median keeps one price spike from blowing up the range
        Collections.sort(absErr);
        double sigma = 1.4826 * absErr.get(absErr.size() / 2);
        if (!(sigma > 0)) sigma = Math.max(1, Math.abs(lvl) * 0.01);

        double last = recent.get(recent.size() - 1);
        List<Point> out = new ArrayList<>();
        double damp = 0;
        for (int k = 1; k <= AHEAD; k++) {
            damp += Math.pow(phi, k);
            double holt = lvl + damp * tr;
            double sw = 0, sw2 = 0, sm = 0;
            List<double[]> moves = new ArrayList<>();
            for (int d = 1; d <= HIST_DAYS; d++) {
                Double v0 = hist.get(key(T - d * DAY)), vk = hist.get(key(T + k * STEP - d * DAY));
                if (v0 == null || vk == null || v0.isNaN() || vk.isNaN()) continue;
                double wd = dayWeight(T, d);
                moves.add(new double[]{vk - v0, wd});
                sw += wd;
                sw2 += wd * wd;
                sm += wd * (vk - v0);
            }
            double nEff = sw2 > 0 ? sw * sw / sw2 : 0; // effective number of days
            double w = nEff >= 2 ? Math.min(0.5, 0.1 * nEff) : 0;
            double mv = sw > 0 ? sm / sw : 0;
            double v = w > 0 ? (1 - w) * holt + w * (last + mv) : holt;
            double spread = 0;
            if (w > 0) {
                for (double[] m : moves) spread += m[1] * (m[0] - mv) * (m[0] - mv);
                spread = Math.sqrt(spread / sw);
            }
            double s = Math.sqrt((1 - w) * sigma * sigma * k + w * spread * spread);
            out.add(new Point(key(T + k * STEP), v, v - 1.28 * s, v + 1.28 * s)); // ~80% range
        }
        return out;
    }

    /** The live Interval End rule: minute <= 30 -> HH:30, otherwise the next hour :00. */
    static String intervalEndFor(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        int m = c.get(Calendar.MINUTE);
        if (m == 0) return key(c.getTimeInMillis());
        if (m <= 30) {
            c.set(Calendar.MINUTE, 30);
        } else {
            c.set(Calendar.MINUTE, 0);
            c.add(Calendar.HOUR_OF_DAY, 1);
        }
        return key(c.getTimeInMillis());
    }

    /**
     * Interval End values worth reading to fill history, most useful first (same as forecast.js):
     * 1. for the forecast: today's last 2 hours, then the next 30 minutes' window on each of the last 7 days;
     * 2. then every other missing interval: today since 00:05, then each earlier day (newest first, 13 days).
     */
    static List<String> backfillTargets(Map<String, Double> hist, long now) {
        long latest = (now / STEP) * STEP;
        List<Long> missing = new ArrayList<>();
        for (long t = latest - 2 * 3600000L + STEP; t <= latest; t += STEP) want(hist, latest, t, missing);
        for (int d = 1; d <= 7; d++)
            for (long t = latest - d * DAY; t <= latest - d * DAY + AHEAD * STEP; t += STEP) want(hist, latest, t, missing);
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long midnight = c.getTimeInMillis();
        for (int d = 0; d <= 13; d++) {
            long start = midnight - d * DAY; // a day's intervals end 00:05 ... 24:00
            for (long t = start + STEP; t <= start + DAY; t += STEP) want(hist, latest, t, missing);
        }
        List<String> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (long t : missing) {
            String ie = intervalEndFor(t);
            if (seen.add(ie)) out.add(ie);
        }
        return out;
    }

    private static void want(Map<String, Double> hist, long latest, long t, List<Long> missing) {
        if (t <= latest && !hist.containsKey(key(t))) missing.add(t);
    }
}
