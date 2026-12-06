package com.rb.mpiapp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Turns the rows read from the site's DIPC LMP grid into intervals for one price node. */
final class LmpParser {

    private static final Pattern DT = Pattern.compile("\\d{1,2}/\\d{1,2}/\\d{4}\\s+\\d{1,2}:\\d{2}");

    private LmpParser() {
    }

    /** "6,114.80", "(1.05)" or "₱5,000" to a number; NaN when it isn't one. */
    static double num(String v) {
        if (v == null) return Double.NaN;
        String t = v.replace(",", "").replace("₱", "").replace("'", "").trim();
        if (t.startsWith("(") && t.endsWith(")")) t = "-" + t.substring(1, t.length() - 1);
        if (t.isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(t);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    /** True if any row mentions the node (used to tell when the filtered grid has arrived). */
    static boolean mentions(JSONObject grid, String node) {
        JSONArray rows = grid == null ? null : grid.optJSONArray("rows");
        String n = node.toLowerCase(Locale.ROOT);
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r != null && r.toString().toLowerCase(Locale.ROOT).contains(n)) return true;
        }
        return false;
    }

    /** Intervals for the node, newest first. Every column except interval and node is kept. */
    static List<LmpScreen.Interval> parse(JSONObject o, String node) {
        List<LmpScreen.Interval> out = new ArrayList<>();
        JSONArray rows = o == null ? null : o.optJSONArray("rows");
        if (rows == null) return out;
        JSONArray heads = o.optJSONArray("heads");
        int hn = heads == null ? 0 : heads.length();
        int width = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r != null) width = Math.max(width, r.length());
        }
        String[] hd = new String[width];
        int off = Math.max(0, width - hn);
        for (int j = 0; j < width; j++) hd[j] = (j - off >= 0 && j - off < hn) ? heads.optString(j - off, "").trim() : "";

        // find the columns by header name first
        int tI = -1, nI = -1, fI = -1, rI = -1;
        for (int j = 0; j < width; j++) {
            String h = hd[j].toLowerCase(Locale.ROOT);
            if (tI < 0 && h.contains("interval")) tI = j;
            else if (nI < 0 && h.contains("node")) nI = j;
            else if (fI < 0 && h.contains("final")) fI = j;
            else if (rI < 0 && h.contains("rtd")) rI = j;
        }
        // no "Final" column (Market Projections): the plain LMP column holds the value
        for (int j = 0; j < hd.length && fI < 0; j++) {
            String h = hd[j].toLowerCase(Locale.US);
            if (h.matches(".*\\blmp\\b.*") && !h.matches(".*(rtd|\\bap\\b|sec|psm).*")) fI = j;
        }
        // then fall back to looking at the values themselves
        JSONArray sample = null;
        for (int i = 0; i < rows.length() && sample == null; i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r != null && r.toString().toLowerCase(Locale.ROOT).contains(node.toLowerCase(Locale.ROOT))) sample = r;
        }
        if (sample == null && rows.length() > 0) sample = rows.optJSONArray(0);
        if (sample != null) {
            List<Integer> numeric = new ArrayList<>();
            for (int j = 0; j < sample.length(); j++) {
                String v = sample.optString(j, "");
                if (tI < 0 && DT.matcher(v).find()) tI = j;
                else if (nI < 0 && v.equalsIgnoreCase(node)) nI = j;
                else if (!Double.isNaN(num(v)) && j != tI && j != nI) numeric.add(j);
            }
            if (fI < 0 && !numeric.isEmpty()) fI = numeric.get(0);
            if (rI < 0 && numeric.size() > 1) rI = numeric.get(1);
        }

        for (int i = 0; i < rows.length(); i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r == null) continue;
            if (nI >= 0) {
                if (!r.optString(nI, "").trim().equalsIgnoreCase(node)) continue;
            } else if (!r.toString().toLowerCase(Locale.ROOT).contains(node.toLowerCase(Locale.ROOT))) {
                continue;
            }
            LmpScreen.Interval it = new LmpScreen.Interval();
            it.time = tI >= 0 ? r.optString(tI, "").trim() : "";
            it.fin = fI >= 0 ? num(r.optString(fI, "")) : Double.NaN;
            it.rtd = rI >= 0 ? num(r.optString(rI, "")) : Double.NaN;
            for (int j = 0; j < r.length(); j++) {
                if (j == tI || j == nI) continue;
                String name = hd[j].isEmpty() ? (j == fI ? "Final LMP" : j == rI ? "RTD LMP" : "Col " + (j + 1)) : hd[j];
                it.cols.put(name, r.optString(j, "").trim().replace("'", ""));
            }
            out.add(it);
        }
        // newest first
        if (out.size() > 1) {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM/dd/yyyy HH:mm", Locale.US);
            try {
                java.util.Date a = f.parse(out.get(0).time), b = f.parse(out.get(out.size() - 1).time);
                if (a != null && b != null && a.before(b)) java.util.Collections.reverse(out);
            } catch (Exception ignored) {
            }
        }
        return out;
    }
}
