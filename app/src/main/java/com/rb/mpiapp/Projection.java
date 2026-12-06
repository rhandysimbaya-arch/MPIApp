package com.rb.mpiapp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/**
 * Forecast from IEMOP's own Market Projections (HAP / DAP / WAP) for the next 5 intervals
 * (port of desktop/src/projection.js - keep the two in step). Each 5-minute interval takes the
 * projection interval that contains it (5-minute or hourly projections). The projection's usual
 * miss, learned from saved past projections vs the actual Final LMP, is added as a bias and its
 * spread sizes the band.
 */
final class Projection {

    private static final int AHEAD = 5;
    private static final long HOUR = 3600000L;

    private Projection() {
    }

    private static long[] sortedTimes(Map<String, Double> m) {
        long[] t = new long[m.size()];
        int n = 0;
        for (String k : m.keySet()) {
            long x = Forecast.parseKey(k);
            if (x >= 0) t[n++] = x;
        }
        t = Arrays.copyOf(t, n);
        Arrays.sort(t);
        return t;
    }

    /** The projection interval containing t: the first projection time >= t, at most an hour later; -1 if none. */
    private static long containing(long[] times, long t) {
        int lo = 0, hi = times.length;
        while (lo < hi) {
            int m = (lo + hi) >>> 1;
            if (times[m] < t) lo = m + 1;
            else hi = m;
        }
        return lo < times.length && times[lo] - t < HOUR ? times[lo] : -1;
    }

    /**
     * Run Time values to try on the Market Projections page (its box starts at today 00:00).
     * HAP covers the hour after its run in 5-minute steps, so the newest run is wanted;
     * DAP / WAP are hourly and today's 00:00 run covers the whole day.
     */
    static List<String> runTimes(String model, long now) {
        List<String> out = new ArrayList<>();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        if (!"HAP".equals(model)) {
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            out.add(Forecast.key(c.getTimeInMillis()));
            return out;
        }
        long five = (now / Forecast.STEP) * Forecast.STEP;
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        for (String k : new String[]{Forecast.key(five - Forecast.STEP), Forecast.key(c.getTimeInMillis()), Forecast.key(c.getTimeInMillis() - HOUR)})
            if (!out.contains(k)) out.add(k);
        return out;
    }

    /** Does a projection read reach far enough ahead (25 minutes after now)? */
    static boolean coversAhead(List<LmpScreen.Interval> rows, long now) {
        if (rows == null) return false;
        for (LmpScreen.Interval r : rows) if (Forecast.parseKey(r.time) >= now + AHEAD * Forecast.STEP) return true;
        return false;
    }

    private static int hourOf(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        return c.get(Calendar.HOUR_OF_DAY);
    }

    /** Null when the projection doesn't cover the next 5 intervals. */
    static List<Forecast.Point> fromProjection(Map<String, Double> actual, Map<String, Double> proj, Map<String, Double> projHist) {
        long[] at = sortedTimes(actual);
        if (at.length == 0) return null;
        long T = at[at.length - 1];
        long[] pt = sortedTimes(proj);
        long[] tt = new long[AHEAD];
        double[] pv = new double[AHEAD];
        for (int k = 1; k <= AHEAD; k++) {
            long p = containing(pt, T + k * Forecast.STEP);
            if (p < 0) return null;
            tt[k - 1] = T + k * Forecast.STEP;
            pv[k - 1] = proj.get(Forecast.key(p));
        }
        // past misses: actual minus the projection interval that contained it (last 14 days)
        long[] ht = sortedTimes(projHist);
        List<double[]> misses = new ArrayList<>(); // {hour, miss}
        for (long t : at) {
            if (t > T || t < T - 14 * 24 * HOUR) continue;
            long p = containing(ht, t);
            if (p >= 0) misses.add(new double[]{hourOf(t), actual.get(Forecast.key(t)) - projHist.get(Forecast.key(p))});
        }
        List<Forecast.Point> out = new ArrayList<>();
        for (int k = 0; k < AHEAD; k++) {
            int hour = hourOf(tt[k]);
            List<Double> errs = new ArrayList<>();
            for (double[] m : misses) if ((int) m[0] == hour) errs.add(m[1]);
            if (errs.size() < 5) {
                errs.clear();
                for (double[] m : misses) errs.add(m[1]);
            }
            double bias = 0, spread = Math.max(1, Math.abs(pv[k]) * 0.05);
            if (errs.size() >= 5) {
                double s = 0;
                for (double e : errs) s += e;
                bias = s / errs.size();
                double s2 = 0;
                for (double e : errs) s2 += (e - bias) * (e - bias);
                spread = Math.sqrt(s2 / errs.size());
            }
            double v = pv[k] + bias;
            out.add(new Forecast.Point(Forecast.key(tt[k]), v, v - 1.28 * spread, v + 1.28 * spread));
        }
        return out;
    }
}
