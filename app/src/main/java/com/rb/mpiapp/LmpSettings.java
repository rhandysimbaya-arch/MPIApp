package com.rb.mpiapp;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Saved choices for the LMP screen and the Interval End / refresh timing rules. */
final class LmpSettings {

    static final String DEFAULT_NODE = "14SRL_T1L1";
    static final String[] BUILT_IN_NODES = {"14SRL_T1L1", "14TACSUR_L02"};

    private LmpSettings() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("mpi", Context.MODE_PRIVATE);
    }

    static String priceNode(Context c) {
        return prefs(c).getString("priceNode", DEFAULT_NODE);
    }

    static void setPriceNode(Context c, String node) {
        String v = node == null ? "" : node.trim().toUpperCase(Locale.ROOT);
        if (v.isEmpty()) v = DEFAULT_NODE;
        if (!Arrays.asList(BUILT_IN_NODES).contains(v)) {
            List<String> custom = customNodes(c);
            if (!custom.contains(v)) custom.add(v);
            prefs(c).edit().putString("customNodes", android.text.TextUtils.join(",", custom)).apply();
        }
        prefs(c).edit().putString("priceNode", v).apply();
    }

    private static List<String> customNodes(Context c) {
        List<String> out = new ArrayList<>();
        for (String n : prefs(c).getString("customNodes", "").split(",")) if (!n.trim().isEmpty()) out.add(n.trim());
        return out;
    }

    /** Built-in nodes first (default on top), then any the user typed before. */
    static List<String> nodeList(Context c) {
        List<String> out = new ArrayList<>(Arrays.asList(BUILT_IN_NODES));
        for (String n : customNodes(c)) if (!out.contains(n)) out.add(n);
        return out;
    }

    /** Show the website itself instead of the Android LMP screen. */
    /** Forecast model: "builtin" (weekday-aware) or IEMOP's Hour-Ahead Projection "HAP". */
    static final String[] FC_MODELS = {"builtin"}; // HAP/DAP/WAP code is kept but off: reading projections moved the site off DIPC LMPs

    static String fcModel(Context c) {
        String m = prefs(c).getString("fcModel", "builtin");
        return java.util.Arrays.asList(FC_MODELS).contains(m) ? m : "builtin";
    }

    static void setFcModel(Context c, String m) {
        prefs(c).edit().putString("fcModel", m).apply();
    }

    static boolean webMode(Context c) {
        return "web".equals(prefs(c).getString("viewMode", "android"));
    }

    /** :30 of this hour when the minute is 30 or less, otherwise the next hour at :00. */
    static String targetIntervalEnd() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.get(Calendar.MINUTE) <= 30) {
            c.set(Calendar.MINUTE, 30);
        } else {
            c.set(Calendar.MINUTE, 0);
            c.add(Calendar.HOUR_OF_DAY, 1);
        }
        return new java.text.SimpleDateFormat("MM/dd/yyyy HH:mm", Locale.US).format(c.getTime());
    }

    /** Time until the next whole minute (hh:mm:00), plus a moment so the clock has ticked over. */
    static long msToNextMinute() {
        long now = System.currentTimeMillis();
        return 60000 - (now % 60000) + 300;
    }
}
