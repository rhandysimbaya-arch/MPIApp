package com.rb.mpiapp;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/** Clock-alarm style screen for a price alert. Dismissing it stops the sound. */
public class AlarmActivity extends Activity {

    private static WeakReference<AlarmActivity> open;
    private TextView tvTitle, tvText, tvClock;

    static void closeIfOpen() {
        AlarmActivity a = open == null ? null : open.get();
        if (a != null && !a.isFinishing()) a.finish();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        open = new WeakReference<>(this);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setFinishOnTouchOutside(false); // only Dismiss stops the alarm

        // a rounded card (the window itself floats, see Theme.Mpi.AlarmPopup)
        FrameLayout root = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF2B6CA8, 0xFF0F4271, 0xFF071E36});
        bg.setCornerRadius(dp(24));
        root.setBackground(bg);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(22), dp(22), dp(22), dp(18));
        root.addView(col, new FrameLayout.LayoutParams(-1, -2));

        tvClock = text("", 34, Color.WHITE, false);
        tvClock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        col.addView(tvClock);
        TextView app = text("MPI UIP • DIPC LMP", 13, 0xCCFFFFFF, true);
        app.setLetterSpacing(0.1f);
        col.addView(app);

        // pulsing bell
        FrameLayout bellWrap = new FrameLayout(this);
        LinearLayout.LayoutParams bwp = new LinearLayout.LayoutParams(dp(96), dp(96));
        bwp.topMargin = dp(16);
        col.addView(bellWrap, bwp);
        ImageView ring = new ImageView(this);
        GradientDrawable rc = new GradientDrawable();
        rc.setShape(GradientDrawable.OVAL);
        rc.setColor(0x33FFFFFF);
        ring.setBackground(rc);
        bellWrap.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        ImageView bell = new ImageView(this);
        bell.setImageResource(R.drawable.ic_bell);
        bell.setColorFilter(Color.WHITE);
        GradientDrawable bc = new GradientDrawable();
        bc.setShape(GradientDrawable.OVAL);
        bc.setColor(0xFFC62828);
        bell.setBackground(bc);
        bell.setPadding(dp(16), dp(16), dp(16), dp(16));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(66), dp(66));
        blp.gravity = Gravity.CENTER;
        bellWrap.addView(bell, blp);
        pulse(ring);
        shake(bell);

        tvTitle = text("", 20, Color.WHITE, true);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, dp(14), 0, dp(6));
        col.addView(tvTitle);
        tvText = text("", 14, 0xE6FFFFFF, false);
        tvText.setGravity(Gravity.CENTER);
        tvText.setLineSpacing(dp(4), 1f);
        col.addView(tvText);

        TextView dismiss = text("Dismiss", 17, 0xFF0F4271, true);
        dismiss.setGravity(Gravity.CENTER);
        GradientDrawable db = new GradientDrawable();
        db.setColor(Color.WHITE);
        db.setCornerRadius(dp(26));
        dismiss.setBackground(db);
        dismiss.setElevation(dp(6));
        dismiss.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, dp(52));
        dlp.topMargin = dp(20);
        col.addView(dismiss, dlp);

        TextView openApp = text("Dismiss and open the app", 14, 0xCCFFFFFF, false);
        openApp.setGravity(Gravity.CENTER);
        openApp.setPadding(0, dp(12), 0, 0);
        openApp.setOnClickListener(v -> {
            dismiss();
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        });
        col.addView(openApp);

        setContentView(root);
        int w = Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32));
        getWindow().setLayout(w, WindowManager.LayoutParams.WRAP_CONTENT);
        fill(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        fill(i);
    }

    private void fill(Intent i) {
        String t = i.getStringExtra(AlarmPlayer.EXTRA_TITLE);
        String x = i.getStringExtra(AlarmPlayer.EXTRA_TEXT);
        tvTitle.setText(t == null ? "Price alert" : t);
        tvText.setText(x == null ? "" : x);
        tvClock.setText(new java.text.SimpleDateFormat("h:mm", java.util.Locale.US).format(new java.util.Date()));
    }

    private void dismiss() {
        AlarmPlayer.stop(this);
        finish();
    }

    @Override
    public void onBackPressed() {
        dismiss();
    }

    @Override
    protected void onDestroy() {
        if (open != null && open.get() == this) open = null;
        super.onDestroy();
    }

    private void pulse(ImageView v) {
        ObjectAnimator sx = ObjectAnimator.ofFloat(v, "scaleX", 0.75f, 1.08f);
        ObjectAnimator sy = ObjectAnimator.ofFloat(v, "scaleY", 0.75f, 1.08f);
        for (ObjectAnimator a : new ObjectAnimator[]{sx, sy}) {
            a.setDuration(900);
            a.setRepeatCount(ValueAnimator.INFINITE);
            a.setRepeatMode(ValueAnimator.REVERSE);
            a.start();
        }
    }

    private void shake(ImageView v) {
        ObjectAnimator r = ObjectAnimator.ofFloat(v, "rotation", -14f, 14f);
        r.setDuration(180);
        r.setRepeatCount(ValueAnimator.INFINITE);
        r.setRepeatMode(ValueAnimator.REVERSE);
        r.start();
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
