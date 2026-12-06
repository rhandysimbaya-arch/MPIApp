package com.rb.mpiapp;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Saved Final LMP per interval and price node (last 8 weeks) on this phone, for the forecast. */
final class LmpHistory {

    private static final long KEEP_MS = Forecast.HIST_DAYS * 24 * 3600000L; // 8 weeks

    private LmpHistory() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("lmp_history", Context.MODE_PRIVATE);
    }

    /** Price nodes that have saved history. */
    static List<String> nodes(Context c) {
        List<String> out = new java.util.ArrayList<>();
        SharedPreferences.Editor ed = null;
        for (String k : prefs(c).getAll().keySet()) {
            if (!k.contains("|")) out.add(k);
            else { // old HAP projection data
                if (ed == null) ed = prefs(c).edit();
                ed.remove(k);
            }
        }
        if (ed != null) ed.apply();
        return out;
    }

    /** "MM/dd/yyyy HH:mm" -> Final LMP for the node. */
    static Map<String, Double> get(Context c, String node) {
        Map<String, Double> out = new HashMap<>();
        try {
            JSONObject o = new JSONObject(prefs(c).getString(node, "{}"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                out.put(k, o.getDouble(k));
            }
        } catch (Exception ignored) {
            // unreadable history: start again
        }
        return out;
    }

    /** Saves the rows' Final LMP (a value already saved is replaced); drops intervals older than 14 days. */
    static void add(Context c, String node, List<LmpScreen.Interval> rows) {
        Map<String, Double> h = get(c, node);
        boolean changed = false;
        for (LmpScreen.Interval r : rows) {
            long t = Forecast.parseKey(r.time);
            if (t < 0 || Double.isNaN(r.fin) || Double.isInfinite(r.fin)) continue;
            Double old = h.put(Forecast.key(t), r.fin);
            if (old == null || old != r.fin) changed = true;
        }
        long cut = System.currentTimeMillis() - KEEP_MS;
        for (Iterator<String> it = h.keySet().iterator(); it.hasNext(); ) {
            if (Forecast.parseKey(it.next()) < cut) {
                it.remove();
                changed = true;
            }
        }
        if (!changed) return;
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, Double> e : h.entrySet()) o.put(e.getKey(), e.getValue());
            prefs(c).edit().putString(node, o.toString()).apply();
        } catch (Exception ignored) {
            // best effort
        }
    }
}
