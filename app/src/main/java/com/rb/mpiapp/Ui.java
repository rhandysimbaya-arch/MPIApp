package com.rb.mpiapp;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Menu;

import androidx.core.content.ContextCompat;

/** Small shared UI helpers. */
final class Ui {

    static final int NAVY = 0xFF0F4271;

    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** A copy of a drawable in one colour. */
    static Drawable tinted(Context c, int res, int color) {
        Drawable d = ContextCompat.getDrawable(c, res);
        if (d == null) return null;
        d = d.mutate();
        d.setTint(color);
        return d;
    }

    /** Overflow and popup menus hide icons by default; turn them on. */
    static void showMenuIcons(Menu m) {
        try {
            java.lang.reflect.Method mt = m.getClass().getDeclaredMethod("setOptionalIconsVisible", boolean.class);
            mt.setAccessible(true);
            mt.invoke(m, true);
        } catch (Exception ignored) {
        }
    }
}
