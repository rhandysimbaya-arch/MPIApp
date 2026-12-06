package com.rb.mpiapp;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.appcompat.widget.PopupMenu;

/**
 * The login card: readiness bar, username/password, Login button and the gear menu.
 * It only shows things; SignInFlow decides what to show.
 */
final class LoginPanel {

    interface Actions {
        void login(String user, String pass);

        void webLogin();

        void test();

        void installCertificate();

        boolean keepScreenOn();

        void toggleKeepScreenOn();

        /** The user tapped the red "tap here to reload" hint. */
        void reloadTapped();
    }

    private final Activity a;
    private final Actions actions;
    private final View overlay, form, spinner, btnLogin;
    private final TextView tvChecking, tvError, tvReady, tvReadyPct, tvReadyHint;
    private final EditText inUser, inPass;
    private final CheckBox cbRemember;
    private final ProgressBar readyBar;
    private boolean ready = false;
    private boolean hintTappable = false;

    LoginPanel(Activity a, String savedUser, Actions actions) {
        this.a = a;
        this.actions = actions;
        overlay = a.findViewById(R.id.loginOverlay);
        form = a.findViewById(R.id.loginForm);
        spinner = a.findViewById(R.id.loginSpinner);
        tvChecking = a.findViewById(R.id.tvChecking);
        tvError = a.findViewById(R.id.tvLoginError);
        inUser = a.findViewById(R.id.inUser);
        inPass = a.findViewById(R.id.inPass);
        btnLogin = a.findViewById(R.id.btnLogin);
        readyBar = a.findViewById(R.id.readyBar);
        tvReady = a.findViewById(R.id.tvReady);
        tvReadyPct = a.findViewById(R.id.tvReadyPct);
        tvReadyHint = a.findViewById(R.id.tvReadyHint);
        cbRemember = a.findViewById(R.id.cbRemember);
        cbRemember.setChecked(SavedLogin.on(a));
        // the keyboard opens only when a field is tapped - not when the form becomes ready or is
        // filled in automatically (remembered password / autofill)
        for (EditText e : new EditText[]{inUser, inPass}) {
            e.setShowSoftInputOnFocus(false);
            e.setOnTouchListener((v, ev) -> {
                if (ev.getAction() == android.view.MotionEvent.ACTION_UP && v.isEnabled()) {
                    v.requestFocus();
                    v.post(() -> {
                        android.view.inputmethod.InputMethodManager im =
                                (android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                        if (im != null) im.showSoftInput(v, 0);
                    });
                }
                return false;
            });
        }

        inUser.setText(savedUser);
        btnLogin.setOnClickListener(v -> {
            String u = inUser.getText() == null ? "" : inUser.getText().toString().trim();
            String p = inPass.getText() == null ? "" : inPass.getText().toString();
            actions.login(u, p);
        });
        tvReadyHint.setOnClickListener(v -> {
            if (hintTappable && !ready) actions.reloadTapped();
        });
        a.findViewById(R.id.tvWebLogin).setOnClickListener(v -> actions.webLogin());
        a.findViewById(R.id.tvTest).setOnClickListener(v -> actions.test());
        a.findViewById(R.id.tvCert).setOnClickListener(v -> actions.installCertificate());
        a.findViewById(R.id.btnGear).setOnClickListener(this::showGearMenu);
    }

    private void showGearMenu(View anchor) {
        Context th = new ContextThemeWrapper(a, R.style.ThemeOverlay_Mpi_Popup);
        PopupMenu pm = new PopupMenu(th, anchor, Gravity.END);
        pm.getMenu().add(0, 1, 0, "Use website login instead").setIcon(Ui.tinted(a, R.drawable.ic_web, Ui.NAVY));
        pm.getMenu().add(0, 2, 1, "Test connection").setIcon(Ui.tinted(a, R.drawable.ic_wifi, Ui.NAVY));
        pm.getMenu().add(0, 3, 2, "Install my digital certificate").setIcon(Ui.tinted(a, R.drawable.ic_key, Ui.NAVY));
        pm.getMenu().add(0, 4, 3, "Keep screen on").setIcon(Ui.tinted(a, R.drawable.ic_screen_on, Ui.NAVY))
                .setCheckable(true).setChecked(actions.keepScreenOn());
        Ui.showMenuIcons(pm.getMenu());
        try {
            pm.getClass().getMethod("setForceShowIcon", boolean.class).invoke(pm, true);
        } catch (Exception ignored) {
        }
        pm.setOnMenuItemClickListener(it -> {
            switch (it.getItemId()) {
                case 1:
                    actions.webLogin();
                    break;
                case 2:
                    actions.test();
                    break;
                case 3:
                    actions.installCertificate();
                    break;
                default:
                    actions.toggleKeepScreenOn();
                    break;
            }
            return true;
        });
        pm.show();
    }

    // ------------------------------------------------------------------ what is shown

    boolean visible() {
        return overlay.getVisibility() == View.VISIBLE;
    }

    /** The login form (fields stay locked until setReadiness(true, ...)). */
    void showForm() {
        overlay.setVisibility(View.VISIBLE);
        spinner.setVisibility(View.GONE);
        tvChecking.setVisibility(View.GONE);
        form.setVisibility(View.VISIBLE);
        tvError.setVisibility(View.GONE); // no red notes under the password field
    }

    /** A spinner with a message instead of the form (e.g. "Signing out..."). */
    void showChecking(String text) {
        overlay.setVisibility(View.VISIBLE);
        spinner.setVisibility(View.VISIBLE);
        tvChecking.setText(text);
        tvChecking.setVisibility(View.VISIBLE);
        form.setVisibility(View.GONE);
    }

    void hide() {
        overlay.setVisibility(View.GONE);
    }

    /** True once the site's own sign-in form is there and the fields are unlocked. */
    boolean ready() {
        return ready;
    }

    /**
     * The readiness bar. Fields and the Login button unlock only when ready. A hint that
     * says "tap here" is shown in red and can be tapped to reload.
     */
    void setReadiness(boolean isReady, int pct, String title, String hint) {
        ready = isReady;
        pct = Math.max(0, Math.min(100, pct));
        readyBar.setProgress(pct);
        int col = isReady ? Color.parseColor("#2E7D32") : Ui.NAVY;
        readyBar.setProgressTintList(ColorStateList.valueOf(col));
        tvReady.setText(title);
        tvReady.setTextColor(isReady ? col : Color.parseColor("#212121"));
        tvReadyPct.setText(isReady ? "✓ Ready" : pct + "%");
        tvReadyPct.setTextColor(isReady ? col : Color.parseColor("#757575"));
        hintTappable = !isReady && hint.toLowerCase(java.util.Locale.ROOT).contains("tap here");
        tvReadyHint.setText(hint);
        tvReadyHint.setTextColor(hintTappable ? Color.parseColor("#C62828") : Color.parseColor("#757575"));
        inUser.setEnabled(isReady);
        inPass.setEnabled(isReady);
        cbRemember.setEnabled(isReady);
        btnLogin.setEnabled(isReady);
        btnLogin.setAlpha(isReady ? 1f : 0.45f);
        inUser.setAlpha(isReady ? 1f : 0.6f);
        inPass.setAlpha(isReady ? 1f : 0.6f);
    }

    boolean remember() {
        return cbRemember.isChecked();
    }

    void setRemember(boolean on) {
        cbRemember.setChecked(on);
    }

    String user() {
        return inUser.getText() == null ? "" : inUser.getText().toString().trim();
    }

    void clearPassword() {
        inPass.setText("");
    }

    void hideKeyboard() {
        View v = a.getCurrentFocus();
        InputMethodManager im = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (v != null && im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }
}
