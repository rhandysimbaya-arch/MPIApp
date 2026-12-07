package com.rb.mpiapp;

import android.os.Handler;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import org.json.JSONObject;

/**
 * Everything about getting signed in to MPI and staying signed in:
 * waiting for the site's sign-in form, signing in, the site's "another session is open"
 * page, reloading a stuck page, noticing when the session ends, and signing out.
 */
final class SignInFlow {

    static final String BASE = "https://mpiuip.iemop.ph/mpi/logon.do";

    enum Phase { CHECK, NEED_LOGIN, LOGGING_IN, WEB_LOGIN, READY }

    interface Host extends SiteBridge {
        SiteWeb site();

        LoginPanel panel();

        void toast(String msg);

        /** Signed in: the site's main page is open. first = this is a new sign-in. */
        void onSignedIn(boolean first);

        /** Signed out, or the session ended. */
        void onSignedOut();

        /** The user chose to sign in on the website itself. */
        void showWebsite();

        boolean hasWindowFocus();

        /** The remembered password, or null (see SavedLogin). */
        String savedPassword();

        void forgetPassword();
    }

    private final Host host;
    private final Handler h;

    private Phase phase = Phase.CHECK;
    private long phaseStart = System.currentTimeMillis();
    private int signPct = 0, readyAnim = 0;
    private int autoReloads = 0, instTries = 0, instResets = 0;
    private long lastInstAction = 0;
    // automatic sign-in with the remembered password: once per session, never after the user logs out
    private boolean autoTried = false, autoLogin = false, userSignedOut = false;
    // stall watchdog for the sign-in page
    private int lastProg = -1, stallTicks = 0, stallRetries = 0;

    SignInFlow(Host host) {
        this.host = host;
        this.h = host.handler();
    }

    Phase phase() {
        return phase;
    }

    boolean ready() {
        return phase == Phase.READY;
    }

    private WebView web() {
        return host.site().main();
    }

    private WebView cur() {
        return host.site().cur();
    }

    private long secs() {
        return (System.currentTimeMillis() - phaseStart) / 1000;
    }

    // ------------------------------------------------------------------ start / stop

    void start() {
        phase = Phase.CHECK;
        phaseStart = System.currentTimeMillis();
        web().loadUrl(BASE);
        h.postDelayed(watchdog, 4000);
        schedulePoll(1200);
    }

    void stop() {
        h.removeCallbacks(watchdog);
        h.removeCallbacks(pollTask);
    }

    /** The certificate picker closed: give the page fresh time before calling it stuck. */
    void restartClock() {
        phaseStart = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ user actions

    void login(String user, String pass) {
        userSignedOut = false;
        loginNow(user, pass, false);
    }

    private void loginNow(String user, String pass, boolean auto) {
        autoLogin = auto;
        LoginPanel p = host.panel();
        if (!p.ready()) {
            host.toast("Please wait — the site isn't ready for sign-in yet");
            return;
        }
        if (user.isEmpty() || pass.isEmpty()) {
            showForm("Enter your username and password.");
            return;
        }
        p.hideKeyboard();
        phase = Phase.LOGGING_IN;
        signPct = 5;
        phaseStart = System.currentTimeMillis();
        showSigningIn();
        host.inject();
        host.js("__mpi.login(" + JSONObject.quote(user) + "," + JSONObject.quote(pass) + ")", o -> {
            if (o == null || !o.optBoolean("ok")) {
                SiteWeb s = host.site();
                showForm(s.loadError.isEmpty()
                        ? "The sign-in page isn't ready yet. Tap Login to retry."
                        : s.loadError + " Use website login to pick your certificate.");
                String cu = cur().getUrl();
                if (!s.hasPopups() && (cu == null || cu.equals("about:blank"))) web().loadUrl(BASE);
                return;
            }
            phaseStart = System.currentTimeMillis();
            schedulePoll(1000);
        });
    }

    void useWebLogin() {
        phase = Phase.WEB_LOGIN;
        phaseStart = System.currentTimeMillis();
        host.panel().hide();
        host.showWebsite();
        schedulePoll(1000);
    }

    void reloadTapped() {
        boolean waitingOnSession = lastInstAction > System.currentTimeMillis();
        lastInstAction = 0;
        reloadSignIn("user tapped reload", waitingOnSession);
    }

    /** byUser: the Logout button (then no automatic sign-in until the user signs in again). */
    void signOut(boolean byUser) {
        userSignedOut = byUser;
        autoTried = false;
        host.onSignedOut(); // stop LMP work right away
        host.panel().showChecking("Signing out...");
        host.js("__mpi.logoff()", o -> {
            host.log("site logoff " + (o != null && o.optBoolean("ok") ? "clicked" : "not found"));
            h.postDelayed(this::finishSignOut, 2000);
        });
    }

    private void finishSignOut() {
        host.onSignedOut();
        host.panel().showChecking("Signing out...");
        phase = Phase.CHECK;
        phaseStart = System.currentTimeMillis();
        host.site().closeAllPopups();
        web().loadUrl("about:blank");
        WebStorage.getInstance().deleteAllData();
        // load the sign-in page only once the old session's cookies are really gone (removal is
        // asynchronous; loading too early let MPI open the old session again)
        CookieManager.getInstance().removeAllCookies(done -> {
            CookieManager.getInstance().flush();
            h.postDelayed(() -> web().loadUrl(BASE), 300);
            schedulePoll(1800);
        });
    }

    private long logOffAgainAt = 0;

    /** After Logout the site still showed its main page: log off there and clear again (at most every 20 s). */
    private void logOffAgain() {
        if (System.currentTimeMillis() - logOffAgainAt < 20000) return;
        logOffAgainAt = System.currentTimeMillis();
        host.log("still signed in on the site after Logout - logging off again");
        host.js("__mpi.logoff()", o -> h.postDelayed(this::finishSignOut, 2000));
    }

    // ------------------------------------------------------------------ page events

    /** A site window opened: check right away whether it is the signed-in main page. */
    void onWindowOpened() {
        if (phase != Phase.READY) schedulePoll(1000);
    }

    /** After each page load: the "another session" page, or a session that ended. */
    void onPageFinished(WebView v) {
        h.postDelayed(() -> checkInstance(v), 700);
        if (phase == Phase.READY) h.postDelayed(this::checkSession, 900);
    }

    /** The site refuses to start when it thinks an old session is still open. Clear it. */
    private void checkInstance(WebView v) {
        if (v != cur()) return;
        host.js("__mpi.state()", o -> {
            if (o == null || !o.optBoolean("inst")) return;
            long now = System.currentTimeMillis();
            if (now - lastInstAction < 3000) return;
            lastInstAction = now;
            handleInstance();
        });
    }

    /** If the session expires, bring the login screen back. */
    private void checkSession() {
        if (phase != Phase.READY) return;
        host.js("__mpi.state()", o -> {
            if (phase == Phase.READY && o != null && o.optBoolean("login")) {
                showForm("Your session ended. Please sign in again.");
            }
        });
    }

    // ------------------------------------------------------------------ polling

    private final Runnable pollTask = this::poll;

    /** One polling loop only: re-posting replaces any pending check. */
    private void schedulePoll(long ms) {
        h.removeCallbacks(pollTask);
        h.postDelayed(pollTask, ms);
    }

    private void poll() {
        if (phase == Phase.READY) return;
        // The site may never report "finished" (a slow resource), so load our script every time.
        host.inject();
        host.js("__mpi.state()", o -> {
            boolean app = o != null && o.optBoolean("app");
            boolean login = o != null && o.optBoolean("login");
            String err = o == null ? "" : o.optString("err", "");
            long elapsed = System.currentTimeMillis() - phaseStart;
            if (app && userSignedOut && phase != Phase.LOGGING_IN && phase != Phase.WEB_LOGIN) {
                logOffAgain(); // the user logged out: an MPI main page still showing is not a sign-in
            } else if (phase == Phase.CHECK) {
                if (app) {
                    signedIn();
                } else {
                    if (elapsed > 2500 || login) {
                        String le = host.site().loadError;
                        showForm(le.isEmpty() ? null : le + " Tap Test connection for details.");
                    }
                    updateReadiness(o);
                }
            } else if (phase == Phase.LOGGING_IN) {
                // The site posts the form by reloading the sign-in page, so a reload is expected.
                // Only call it a failure when the sign-in form is back, fully loaded, with an error.
                boolean settled = login && cur().getProgress() >= 100;
                if (app) {
                    signedIn();
                } else if (settled && !err.isEmpty() && elapsed > 4000) {
                    host.panel().clearPassword();
                    if (autoLogin) {
                        host.forgetPassword(); // MPI refused it (changed password?): don't keep retrying
                        host.panel().setRemember(false);
                        err = "Automatic sign-in failed: " + err + " Please sign in again.";
                    }
                    showForm(err);
                } else if (elapsed > 45000) {
                    host.panel().clearPassword();
                    showForm("Sign-in did not complete. Please sign in again.");
                    reloadSignIn("sign-in took too long", false);
                } else {
                    showSigningIn();
                }
            } else if (phase == Phase.WEB_LOGIN || phase == Phase.NEED_LOGIN) {
                if (phase == Phase.NEED_LOGIN) updateReadiness(o);
                // Keep watching even while the login screen is up: the site may sign in by
                // certificate on its own and open the main page in a new window.
                if (app) {
                    host.log("main page detected - showing it");
                    signedIn();
                }
            }
            if (phase != Phase.READY) schedulePoll(1500);
        });
    }

    private void signedIn() {
        autoTried = false; // a later session loss may sign in automatically again
        userSignedOut = false;
        boolean first = phase != Phase.READY;
        phase = Phase.READY;
        host.panel().clearPassword();
        host.panel().hide();
        host.onSignedIn(first);
    }

    // ------------------------------------------------------------------ login card states

    /** Back to the login form (locked until the site is ready). */
    private void showForm(String msg) {
        if (phase == Phase.READY) host.onSignedOut();
        boolean wasLoggingIn = phase == Phase.LOGGING_IN;
        if (phase != Phase.NEED_LOGIN) {
            readyAnim = 0;
            host.panel().setReadiness(false, Math.min(cur().getProgress(), 85), "Connecting to MPI...",
                    "Please wait. Sign-in unlocks when the site is ready.");
        }
        phase = Phase.NEED_LOGIN;
        schedulePoll(300);
        host.panel().showForm();
        if (msg != null && !msg.isEmpty()) {
            host.log("login note: " + msg);
            if (wasLoggingIn) host.toast(msg); // only real sign-in problems are shown
        }
    }

    /** While signing in, the bar only moves forward. */
    private void showSigningIn() {
        int prog = cur().getProgress();
        signPct = Math.min(95, Math.max(signPct + 2, Math.max(signPct, prog * 95 / 100)));
        host.panel().setReadiness(false, signPct, "Signing in...",
                secs() > 20 ? "Still signing in. The MPI site is slow to respond."
                        : "Verifying your username and password with MPI. The page may reload — that's normal.");
    }

    /** Works out how far along the site is and updates the bar; repairs a stuck page. */
    private void updateReadiness(JSONObject o) {
        LoginPanel p = host.panel();
        boolean login = o != null && o.optBoolean("login");
        boolean inst = o != null && o.optBoolean("inst");
        int prog = cur().getProgress();
        long secs = secs();
        if (login) {
            if (!p.ready()) host.log("sign-in form ready");
            p.setReadiness(true, 100, "Ready — you can sign in now",
                    "Enter your MPI username and password, then tap Login.");
            autoReloads = 0;
            instTries = 0;
            instResets = 0;
            String saved = (autoTried || userSignedOut || phase != Phase.NEED_LOGIN) ? null : host.savedPassword();
            String u = p.user();
            if (saved != null && !u.isEmpty()) {
                autoTried = true;
                host.log("signing in automatically (remembered password)");
                loginNow(u, saved, true);
            }
        } else if (inst && lastInstAction > System.currentTimeMillis()) {
            // gave up for now: ask the user to close the other session
            p.setReadiness(false, 90, "The site still sees another MPI session",
                    "Sign out of MPI on your computer or other device, then tap here to try again.");
        } else if (inst) {
            p.setReadiness(false, 60 + Math.min(30, instTries * 10), "Clearing your previous session...",
                    "The site still had an old session open. This takes a few seconds.");
            long now = System.currentTimeMillis();
            if (now - lastInstAction > 6000) {
                lastInstAction = now;
                handleInstance();
            }
        } else if (prog < 100) {
            readyAnim = Math.min(readyAnim + 1, 80);
            p.setReadiness(false, Math.max(prog * 90 / 100, readyAnim), "Loading the sign-in page...",
                    secs > 25 ? "The site is slow to respond (page at " + prog + "%). Tap here to reload it."
                            : "Checking the security certificate and loading the sign-in page.");
        } else {
            p.setReadiness(false, 92, "Waiting for the sign-in form...",
                    secs > 25 ? "The page loaded but the sign-in form hasn't appeared. Tap here to reload it."
                            : "Almost there. Sign-in unlocks in a moment.");
        }
        // Self-repair: reload twice, then start completely fresh once. After that, leave it to the user.
        // Never while the security warning or the certificate picker is open.
        SiteWeb s = host.site();
        if (!login && !inst && secs > 35 && phase == Phase.NEED_LOGIN && autoReloads < 3
                && !s.sslDialogOpen && !s.sslChecking && !s.certPicking && host.hasWindowFocus()) {
            autoReloads++;
            reloadSignIn("not ready after " + secs + "s (auto " + autoReloads + "/3)", autoReloads == 3);
        }
    }

    // ------------------------------------------------------------------ repairs

    /** "Another session" page: tap the site's Logoff twice, then wipe the old session and start fresh. */
    private void handleInstance() {
        instTries++;
        if (instTries <= 2) {
            host.log("site says another session is open - tapping Logoff (" + instTries + ")");
            host.js("__mpi.logoff()", r -> {
                if (r == null || !r.optBoolean("ok")) {
                    host.log("Logoff link not found");
                    resetSession();
                }
            });
        } else if (instResets < 3) {
            instResets++;
            resetSession();
        } else {
            host.panel().setReadiness(false, 90, "The site still sees another MPI session",
                    "Sign out of MPI on your computer or other device, then tap here to try again.");
            instResets = 0;
            instTries = 0;
            lastInstAction = System.currentTimeMillis() + 60000; // wait for the user
        }
    }

    /** Clears the site's cookies, storage and cache and loads the sign-in page fresh. */
    private void resetSession() {
        host.log("clearing the stuck session and reloading");
        instTries = 0;
        lastInstAction = System.currentTimeMillis();
        phaseStart = System.currentTimeMillis();
        host.site().closeAllPopups();
        web().stopLoading();
        web().clearHistory();
        CookieManager.getInstance().removeAllCookies(ok -> {
            WebStorage.getInstance().deleteAllData();
            web().clearCache(true);
            web().loadUrl("about:blank");
            h.postDelayed(() -> web().loadUrl(BASE), 400);
        });
    }

    /** Restarts the sign-in page. deep = also clear the site's cookies, storage and cache. */
    private void reloadSignIn(String why, boolean deep) {
        host.log("reloading sign-in page: " + why + (deep ? " (clearing old session data)" : ""));
        readyAnim = 0;
        phaseStart = System.currentTimeMillis();
        host.site().closeAllPopups();
        web().stopLoading();
        host.panel().setReadiness(false, 0, "Loading the sign-in page...",
                deep ? "Clearing old session data and starting fresh..." : "The site was stuck. Reloading it for you...");
        if (deep) {
            CookieManager.getInstance().removeAllCookies(ok -> {
                WebStorage.getInstance().deleteAllData();
                web().clearCache(true);
                web().loadUrl("about:blank");
                h.postDelayed(() -> web().loadUrl(BASE), 400);
            });
        } else {
            web().loadUrl(BASE);
        }
    }

    /** Restarts the sign-in page load when its progress stops moving (before sign-in only). */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            try {
                if (host.site().hasPopups() || phase == Phase.READY) {
                    h.postDelayed(this, 4000);
                    return;
                }
                WebView w = cur();
                int p = w.getProgress();
                if (p >= 100) {
                    stallRetries = 0;
                    stallTicks = 0;
                } else if (p == lastProg) {
                    stallTicks++;
                } else {
                    stallTicks = 0;
                }
                lastProg = p;
                if (stallTicks >= 2 && p < 100 && !host.site().committed) {
                    stallTicks = 0;
                    if (stallRetries < 8) {
                        stallRetries++;
                        host.log("stalled at " + p + "% - restarting load (" + stallRetries + ")");
                        w.stopLoading();
                        String u = w.getUrl();
                        if (w == web() && (u == null || u.equals("about:blank") || u.contains("logon"))) {
                            w.loadUrl(BASE);
                        } else {
                            w.reload();
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            h.postDelayed(this, 4000);
        }
    };
}
