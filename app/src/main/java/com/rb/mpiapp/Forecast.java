package com.rb.mpiapp;

import java.util.ArrayList;
import java.util.List;

/**
 * Short-term price projection from recent intervals. Prices here jump in sudden spikes, so this
 * uses robust statistics: a smoothed level that follows the latest prices, a damped trend from the
 * median of the last few changes, and a range from the median absolute change. It is a simple
 * statistical estimate, not an official market forecast, and it cannot predict new spikes.
 */
public final class Forecast {

    public static final class Point {
        public final double value, low, high;

        Point(double value, double low, double high) {
            this.value = value;
            this.low = low;
            this.high = high;
        }
    }

    private static final double ALPHA = 0.85; // level follows new prices quickly
    private static final double PHI = 0.6;    // trend fades out over the next intervals
    private static final double Z80 = 1.2816; // 80% range
    private static final double MAD_TO_SD = 1.4826;

    private Forecast() {
    }

    private static double median(List<Double> v) {
        List<Double> s = new ArrayList<>(v);
        java.util.Collections.sort(s);
        int n = s.size();
        if (n == 0) return 0;
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    /** @param history oldest first; NaN values are skipped. Empty when fewer than 3 values. */
    public static List<Point> project(List<Double> history, int steps) {
        List<Double> y = new ArrayList<>();
        for (Double v : history) if (v != null && !Double.isNaN(v)) y.add(v);
        List<Point> out = new ArrayList<>();
        if (y.size() < 3 || steps <= 0) return out;

        double level = y.get(0);
        for (int i = 1; i < y.size(); i++) level = ALPHA * y.get(i) + (1 - ALPHA) * level;

        List<Double> diffs = new ArrayList<>();
        for (int i = 1; i < y.size(); i++) diffs.add(y.get(i) - y.get(i - 1));
        List<Double> recent = diffs.subList(Math.max(0, diffs.size() - 3), diffs.size());
        double trend = median(recent);

        double md = median(diffs);
        List<Double> dev = new ArrayList<>();
        for (double d : diffs) dev.add(Math.abs(d - md));
        double sd = MAD_TO_SD * median(dev);
        double floor = Math.abs(level) * 0.02;          // at least 2% of the price
        sd = Math.max(sd, floor);

        double damp = 0;
        for (int h = 1; h <= steps; h++) {
            damp += Math.pow(PHI, h);
            double v = level + damp * trend;
            double band = Z80 * sd * Math.sqrt(h);
            out.add(new Point(v, v - band, v + band));
        }
        return out;
    }
}
