package com.rb.mpiapp;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.security.KeyChain;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The app's one screen. It only ties the parts together:
 * <ul>
 * <li>Login: {@link SignInFlow} decides, {@link LoginPanel} shows the login card.</li>
 * <li>Website: {@link SiteWeb} (the MPI site, its windows, certificates).</li>
 * <li>Navigation: {@link LmpFetcher} walks the site's menus and filters to read DIPC LMPs.</li>
 * <li>Data: {@link LmpParser}, {@link LmpSettings}, {@link PriceAlerts}.</li>
 * <li>Screens: {@link LmpScreen}, {@link CardsPanel}, {@link NodePicker}; alarms in {@link AlarmPlayer}.</li>
 * </ul>
 */
public class MainActivity extends AppCompatActivity implements SignInFlow.Host {

    private enum Screen { WEB, CARDS, LMP }

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private String mpiJs = "";

    private Toolbar toolbar;
    private WebView web;
    private FrameLayout webHost;
    private ProgressBar progress;

    private SiteWeb site;
    private SignInFlow signIn;
    private LoginPanel panel;
    private LmpScreen lmpScreen;
    private CardsPanel cards;
    private Screen screen = Screen.WEB;
    private final List<LmpScreen.Interval> lmpRows = new ArrayList<>();

    // ------------------------------------------------------------------ event log

    private final ArrayList<String> events = new ArrayList<>();

    private synchronized void ev(String msg) {
        events.add(new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()) + " " + msg);
        while (events.size() > 25) events.remove(0);
    }

    private synchronized String evText() {
        StringBuilder sb = new StringBuilder();
        for (String e : events) sb.append(e).append("\n");
        return sb.toString();
    }

    // ------------------------------------------------------------------ pickers

    private final ActivityResultLauncher<Intent> certPicker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), res -> {
                if (res.getResultCode() != RESULT_OK || res.getData() == null
                        || res.getData().getData() == null) return;
                try (InputStream in = getContentResolver().openInputStream(res.getData().getData());
                     ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[4096];
                    int r;
                    while (in != null && (r = in.read(buf)) > 0) bo.write(buf, 0, r);
                    Intent i = KeyChain.createInstallIntent();
                    i.putExtra(KeyChain.EXTRA_PKCS12, bo.toByteArray());
                    i.putExtra(KeyChain.EXTRA_NAME, "MPI certificate");
                    startActivity(i);
                } catch (Exception e) {
                    toast("Couldn't open that certificate file");
                }
            });

    private ValueCallback<Uri[]> filePathCb;
    private final ActivityResultLauncher<Intent> chooser = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), res -> {
                if (filePathCb == null) return;
                Uri[] r = null;
                if (res.getData() != null) {
                    r = WebChromeClient.FileChooserParams.parseResult(res.getResultCode(), res.getData());
                }
                filePathCb.onReceiveValue(r);
                filePathCb = null;
            });

    // ------------------------------------------------------------------ lifecycle

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("mpi", MODE_PRIVATE);
        mpiJs = loadAsset("mpi.js");

        toolbar = findViewById(R.id.toolbar);
        web = findViewById(R.id.web);
        webHost = findViewById(R.id.webHost);
        progress = findViewById(R.id.progress);
        applyKeepOn();

        lmpScreen = new LmpScreen(this, new LmpScreen.Actions() {
            public void refresh() { openLmp(); }
            public void older() { }
            public void changeNode() { NodePicker.show(MainActivity.this, MainActivity.this::openLmp); }
            public void website() { show(Screen.WEB); }
        });
        lmpScreen.setVisibility(View.GONE);
        webHost.addView(lmpScreen, new FrameLayout.LayoutParams(-1, -1));

        setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(tinted(R.drawable.ic_arrow_back, Color.WHITE));
        toolbar.setNavigationOnClickListener(v -> goBack());
        Drawable mark = androidx.core.content.ContextCompat.getDrawable(this, R.drawable.iemop_mark_white);
        if (mark instanceof android.graphics.drawable.BitmapDrawable) {
            android.graphics.Bitmap bm = ((android.graphics.drawable.BitmapDrawable) mark).getBitmap();
            int px = dp(28);
            toolbar.setLogo(new android.graphics.drawable.BitmapDrawable(getResources(),
                    android.graphics.Bitmap.createScaledBitmap(bm, px, px, true)));
        }

        site = new SiteWeb(this, siteHost, h, prefs, web, webHost);
        cards = new CardsPanel(this, this);
        panel = new LoginPanel(this, prefs.getString("user", ""), loginActions);
        signIn = new SignInFlow(this);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (panel.visible()) {
                    confirmClose();
                } else if (screen == Screen.LMP) {
                    moveTaskToBack(true);
                } else if (screen == Screen.CARDS || (signIn.ready() && prefs.getBoolean("autoLmp", true) && !webMode())) {
                    show(screen == Screen.CARDS ? Screen.WEB : Screen.LMP);
                } else if (cur().canGoBack()) {
                    cur().goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        });

        show(Screen.WEB);
        signIn.start();
    }

    /** Back on the sign-in page: close the app for real (signed out of MPI) or stay. */
    private void confirmClose() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Close MPI UIP?")
                .setMessage("Closing signs out of MPI and stops the app completely, so no session is left open "
                        + "to clash with your next sign-in.")
                .setPositiveButton("Close app", (d, w) -> closeApp())
                .setNegativeButton("Stay", null)
                .show();
    }

    private void closeApp() {
        ev("closing the app (signing out of MPI)");
        h.removeCallbacksAndMessages(null); // stops the minute ticker and history reads
        if (fetcher != null) fetcher.cancel();
        signIn.stop();
        AlarmPlayer.stop(this);
        Toast.makeText(this, "Signing out of MPI...", Toast.LENGTH_SHORT).show();
        js("__mpi.logoff()", o -> h.postDelayed(() -> {
            android.webkit.CookieManager.getInstance().removeAllCookies(null);
            android.webkit.CookieManager.getInstance().flush();
            finishAndRemoveTask();
        }, 1500));
        h.postDelayed(this::finishAndRemoveTask, 5000); // in case the page never answers
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (signIn != null) signIn.stop();
        if (site != null) site.destroy();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ login (see SignInFlow / LoginPanel)

    private final LoginPanel.Actions loginActions = new LoginPanel.Actions() {
        public void login(String user, String pass) {
            prefs.edit().putString("user", user).apply();
            if (!panel.remember()) SavedLogin.clear(MainActivity.this);
            else if (!pass.isEmpty()) SavedLogin.save(MainActivity.this, pass);
            signIn.login(user, pass);
        }

        public void webLogin() {
            signIn.useWebLogin();
        }

        public void test() {
            Diagnostics.run(MainActivity.this, site, evText());
        }

        public void installCertificate() {
            toast("Choose your certificate file (.p12 or .pfx)");
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            certPicker.launch(i);
        }

        public boolean keepScreenOn() {
            return prefs.getBoolean("keepOn", false);
        }

        public void toggleKeepScreenOn() {
            setKeepOn(!prefs.getBoolean("keepOn", false));
        }

        public void reloadTapped() {
            signIn.reloadTapped();
        }
    };

    @Override
    public SiteWeb site() {
        return site;
    }

    @Override
    public LoginPanel panel() {
        return panel;
    }

    @Override
    public void onSignedIn(boolean first) {
        if (first) {
            backfillTried.clear();
            backfillFails = 0;
            dayFails.clear();
        }
        if (first && prefs.getBoolean("autoLmp", true)) {
            ev("auto-opening DIPC LMPs");
            show(homeScreen());
            lmpScreen.showLoading("Signed in. Opening DIPC LMPs...");
            // give the site's main page a moment to build its menus
            h.postDelayed(() -> { if (signIn.ready()) openLmp(); }, 2000);
        }
        if (screen != Screen.LMP) show(Screen.WEB);
    }

    @Override
    public void onSignedOut() {
        lmpFlow = false;
        lmpRows.clear();
        if (fetcher != null) fetcher.cancel();
    }

    @Override
    public String savedPassword() {
        return SavedLogin.load(this);
    }

    @Override
    public void forgetPassword() {
        SavedLogin.clear(this);
    }

    @Override
    public void showWebsite() {
        show(Screen.WEB);
    }

    // ------------------------------------------------------------------ website (see SiteWeb)

    private final SiteWeb.Host siteHost = new SiteWeb.Host() {
        public void log(String msg) {
            ev(msg);
        }

        public void toast(String msg) {
            MainActivity.this.toast(msg);
        }

        public String pageScript() {
            return mpiJs;
        }

        public void onLoading(boolean loading, int p) {
            progress.setProgress(p);
            progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        }

        public void onPageFinished(WebView v) {
            signIn.onPageFinished(v);
        }

        public void onWindowsChanged(boolean opened) {
            show(screen);
            if (opened) signIn.onWindowOpened();
        }

        public void onTitle(String title) {
            if (screen == Screen.WEB && getSupportActionBar() != null) {
                getSupportActionBar().setTitle(title.isEmpty() ? "MPI UIP" : title);
            }
        }

        public boolean openFileChooser(Intent i, ValueCallback<Uri[]> cb) {
            if (filePathCb != null) filePathCb.onReceiveValue(null);
            filePathCb = cb;
            try {
                chooser.launch(i);
                return true;
            } catch (Exception e) {
                filePathCb = null;
                return false;
            }
        }

        public void onCertificateChosen() {
            signIn.restartClock();
        }
    };

    /** The window the user is looking at: the newest pop-up, or the main view. */
    private WebView cur() {
        return site.cur();
    }

    // ------------------------------------------------------------------ toolbar

    @Override
    public boolean onCreateOptionsMenu(Menu m) {
        MenuItem cards = m.add(0, 1, 0, "Card view");
        cards.setIcon(tinted(R.drawable.ic_view_agenda, Color.WHITE));
        cards.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);

        MenuItem ref = m.add(0, 3, 2, "Refresh");
        ref.setIcon(tinted(R.drawable.ic_refresh, Color.WHITE));
        ref.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);

        MenuItem out = m.add(0, 5, 3, "Logout");
        out.setIcon(tinted(R.drawable.ic_logout, Color.WHITE));
        out.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);

        int navy = 0xFF0F4271;
        m.add(0, 16, 2, "Price alert").setIcon(tinted(R.drawable.ic_bell, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 17, 2, "Price history").setIcon(tinted(R.drawable.ic_list, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 18, 2, "Forecast model").setIcon(tinted(R.drawable.ic_chart, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 19, 9, "Event log").setIcon(tinted(R.drawable.ic_list, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 14, 3, "Switch to website view").setIcon(tinted(R.drawable.ic_swap, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 10, 4, "DIPC LMPs").setIcon(tinted(R.drawable.ic_chart, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 12, 5, "Change price node").setIcon(tinted(R.drawable.ic_place, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        MenuItem auto = m.add(0, 13, 6, "Open LMPs after sign-in");
        auto.setIcon(tinted(R.drawable.ic_auto, navy));
        auto.setCheckable(true);
        auto.setChecked(prefs.getBoolean("autoLmp", true));
        auto.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        MenuItem keep = m.add(0, 15, 6, "Keep screen on");
        keep.setIcon(tinted(R.drawable.ic_screen_on, navy));
        keep.setCheckable(true);
        keep.setChecked(prefs.getBoolean("keepOn", false));
        keep.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 4, 8, "Website home (Status)").setIcon(tinted(R.drawable.ic_home, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 11, 9, "Show site menu items").setIcon(tinted(R.drawable.ic_list, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 6, 10, "Choose certificate again").setIcon(tinted(R.drawable.ic_key, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        Ui.showMenuIcons(m);
        return true;
    }

    private void setKeepOn(boolean on) {
        prefs.edit().putBoolean("keepOn", on).apply();
        applyKeepOn();
        toast(on ? "Screen will stay on while the app is open" : "Screen can turn off normally");
    }

    private void applyKeepOn() {
        if (prefs.getBoolean("keepOn", false)) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu m) {
        MenuItem cards = m.findItem(1);
        MenuItem webi = m.findItem(2);
        if (cards != null) cards.setVisible(screen == Screen.WEB);
        if (webi != null) webi.setVisible(screen != Screen.WEB && !webMode());
        MenuItem mode = m.findItem(14);
        if (mode != null) mode.setTitle(webMode() ? "Switch to Android view" : "Switch to website view");
        return super.onPrepareOptionsMenu(m);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1:
                openCards();
                return true;
            case 2:
                show(Screen.WEB);
                return true;
            case 3:
                if (screen == Screen.LMP || lmpFlow) openLmp();
                else if (lastPath != null) goPath(lastPath);
                else if (!site.hasPopups()) cur().reload();
                else toast("Open a page from the menu first");
                return true;
            case 4:
                show(Screen.WEB);
                if (!site.hasPopups()) web.loadUrl(SignInFlow.BASE);
                else goPath(new String[]{"Status"});
                return true;
            case 7:
                goPath(new String[]{"Market Result"});
                return true;
            case 8:
                goPath(new String[]{"Market Result", "DIPC Output Displays"});
                return true;
            case 10:
                openLmp();
                return true;
            case 16:
                PriceAlerts.showSettings(this, null);
                return true;
            case 17:
                HistoryDialog.show(this);
                return true;
            case 18:
                fcModelDialog();
                return true;
            case 19:
                eventLogDialog();
                return true;
            case 15:
                setKeepOn(!prefs.getBoolean("keepOn", false));
                item.setChecked(prefs.getBoolean("keepOn", false));
                return true;
            case 14:
                boolean toWeb = !webMode();
                prefs.edit().putString("viewMode", toWeb ? "web" : "android").apply();
                toast(toWeb ? "Website view on \u2014 LMPs still update every minute" : "Android view on");
                if (signIn.ready()) {
                    if (toWeb) show(Screen.WEB);
                    else if (lmpRows.isEmpty() && !fetcher().busy()) openLmp();
                    else show(Screen.LMP);
                }
                invalidateOptionsMenu();
                return true;
            case 13:
                boolean on = !prefs.getBoolean("autoLmp", true);
                prefs.edit().putBoolean("autoLmp", on).apply();
                item.setChecked(on);
                toast(on ? "LMPs will open automatically after sign-in" : "Auto-open turned off");
                return true;
            case 12:
                NodePicker.show(this, () -> { if (signIn.ready()) openLmp(); });
                return true;
            case 11:
                js("__mpi.menus()", o -> {
                    JSONArray a = o == null ? null : o.optJSONArray("items");
                    StringBuilder b = new StringBuilder();
                    for (int i = 0; a != null && i < a.length(); i++) b.append("• ").append(a.optString(i)).append('\n');
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Site menu items")
                            .setMessage(b.length() == 0 ? "No menu items visible." : b.toString())
                            .setPositiveButton("OK", null).show();
                });
                return true;
            case 5:
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Logout")
                        .setMessage("Sign out of MPI UIP?")
                        .setPositiveButton("Logout", (d, w) -> signIn.signOut(true))
                        .setNegativeButton("Cancel", null).show();
                return true;
            case 6:
                prefs.edit().remove("certAlias").apply();
                toast("You'll be asked for your certificate again");
                web.loadUrl(SignInFlow.BASE);
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    // ------------------------------------------------------------------ LMP data (steps live in LmpFetcher)

    private LmpFetcher fetcher;
    private boolean lmpFlow = false;
    private long lmpUpdatedAt = 0;
    private String[] lastPath;

    private boolean webMode() {
        return LmpSettings.webMode(this);
    }

    private Screen homeScreen() {
        return webMode() ? Screen.WEB : Screen.LMP;
    }

    private String priceNode() {
        return LmpSettings.priceNode(this);
    }

    private LmpFetcher fetcher() {
        if (fetcher == null) {
            fetcher = new LmpFetcher(this, this, new LmpFetcher.Listener() {
                public void progress(String msg) {
                    lmpScreen.showLoading(msg);
                }

                public void rows(String node, List<LmpScreen.Interval> rows) {
                    onLmpRows(node, rows);
                }

                public void failed(String msg, boolean silent) {
                    lmpFail(msg, silent);
                }
            });
        }
        return fetcher;
    }

    /** Opens DIPC LMPs (visible run) and keeps it refreshing on every whole minute. */
    private void openLmp() {
        lmpFlow = true;
        lastPath = LmpFetcher.LMP_PATH;
        show(homeScreen());
        lmpScreen.showLoading("Opening DIPC LMPs...");
        fetcher().open();
        h.removeCallbacks(lmpTicker);
        h.postDelayed(lmpTicker, LmpSettings.msToNextMinute());
    }

    /** Every whole minute while LMPs are showing: move Interval End forward and re-read. */
    private final Runnable lmpTicker = new Runnable() {
        @Override
        public void run() {
            h.removeCallbacks(this);
            boolean showing = screen == Screen.LMP || (webMode() && screen == Screen.WEB);
            if (fetcher().backfilling()) { // live data always comes first; that read is tried again later
                fetcher().cancel();
                if (backfillCurrent != null) backfillTried.remove(backfillCurrent);
            }
            if (fetcher().busy() && fetcher().busyMs() > 180000) {
                ev("LMP update stuck for 3 minutes - starting over");
                fetcher().cancel();
            }
            if (signIn.ready() && lmpFlow && showing && !fetcher().busy()) {
                if (!lmpRows.isEmpty()) {
                    ev("auto refresh");
                    lmpScreen.setInfo("Updating\u2026  Interval End " + LmpSettings.targetIntervalEnd());
                    fetcher().refresh();
                } else {
                    ev("retrying DIPC LMPs after the last failure");
                    fetcher().open(); // the first load failed: keep trying every minute
                }
            }
            h.postDelayed(this, LmpSettings.msToNextMinute());
        }
    };

    private void onLmpRows(String node, List<LmpScreen.Interval> fresh) {
        lmpRows.clear();
        lmpRows.addAll(fresh);
        LmpHistory.add(this, node, fresh);
        showForecast(node);
        lmpScreen.setData(node, lmpRows, false);
        lmpUpdatedAt = System.currentTimeMillis();
        lmpInfo();
        PriceAlerts.check(this, node, lmpRows);
        h.postDelayed(this::backfillNext, 1500);
    }

    // ------------------------------------------------------------------ history backfill
    // After each live read, fill missing history for the forecast from past Interval Ends, one
    // read at a time, while there is time left before the next minute's refresh.
    private final java.util.Set<String> backfillTried = new java.util.HashSet<>();
    private int backfillFails = 0;
    private String backfillCurrent = null;
    // a day whose reads keep returning nothing (e.g. older than MPI keeps) is skipped
    private final java.util.Map<String, Integer> dayFails = new java.util.HashMap<>();

    /** The day an Interval End belongs to (00:00 ends the day before). */
    private static String dayOf(String ie) {
        return Forecast.key(Forecast.parseKey(ie) - 60000).substring(0, 10);
    }

    // ------------------------------------------------------------------ forecast model
    // HAP / DAP / WAP: IEMOP's Market Projections, read again after this long (they change slowly).
    private static long projEvery(String model) {
        return "HAP".equals(model) ? 15 * 60000L : "DAP".equals(model) ? 60 * 60000L : 6 * 3600000L;
    }

    private String projModel = null, projNode = null;
    private long projAt = 0, projFailedAt = 0;
    private java.util.Map<String, Double> projMap = null;

    /** The chosen model's forecast on the chart; falls back to the built-in model. */
    private void showForecast(String node) {
        String model = LmpSettings.fcModel(this);
        java.util.Map<String, Double> hist = LmpHistory.get(this, node);
        if (!"builtin".equals(model)) {
            boolean fresh = model.equals(projModel) && node.equals(projNode) && projMap != null
                    && System.currentTimeMillis() - projAt < 3 * projEvery(model);
            List<Forecast.Point> f = fresh ? Projection.fromProjection(hist, projMap, LmpHistory.get(this, model + "|" + node)) : null;
            if (f != null) {
                lmpScreen.setForecast(f, model + " forecast");
                return;
            }
            lmpScreen.setForecast(Forecast.forecast(hist), "built-in forecast (" + model + " not available yet)");
            return;
        }
        lmpScreen.setForecast(Forecast.forecast(hist), "forecast");
    }

    /** Reads the chosen projection when it is due; true when it runs (it uses this minute's spare time). */
    private boolean projectionDue() {
        final String model = LmpSettings.fcModel(this), node = priceNode();
        if ("builtin".equals(model)) return false;
        boolean due = !(model.equals(projModel) && node.equals(projNode) && System.currentTimeMillis() - projAt < projEvery(model));
        if (!due || System.currentTimeMillis() - projFailedAt < 10 * 60000L) return false; // after a failure wait 10 minutes
        ev("projection: reading " + model + " for " + node);
        fetcher().readProjection(model, rows -> {
            if (rows == null || rows.isEmpty()) {
                projFailedAt = System.currentTimeMillis();
                ev("projection: " + model + " not available - using the built-in forecast");
                return;
            }
            java.util.Map<String, Double> map = new java.util.HashMap<>();
            for (LmpScreen.Interval r : rows) {
                long t = Forecast.parseKey(r.time);
                if (t >= 0 && !Double.isNaN(r.fin)) map.put(Forecast.key(t), r.fin);
            }
            projModel = model;
            projNode = node;
            projAt = System.currentTimeMillis();
            projMap = map;
            LmpHistory.add(this, model + "|" + node, rows); // its track record, for the bias
            ev("projection: saved " + map.size() + " " + model + " intervals");
            if (!lmpRows.isEmpty() && node.equals(priceNode())) {
                showForecast(node);
                lmpScreen.setData(node, lmpRows, false);
            }
        });
        return true;
    }

    /** ⋮ → Event log: what the app did, newest last (for troubleshooting; can be copied). */
    private void eventLogDialog() {
        final String text = evText();
        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText(text.isEmpty() ? "(nothing yet)" : text);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(11);
        tv.setTextIsSelectable(true);
        int p = (int) (16 * getResources().getDisplayMetrics().density);
        tv.setPadding(p, p / 2, p, 0);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        sv.post(() -> sv.fullScroll(android.view.View.FOCUS_DOWN)); // newest at the bottom
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Event log")
                .setView(sv)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("MPI UIP event log", text));
                    Toast.makeText(this, "Event log copied", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void fcModelDialog() {
        final String[] values = LmpSettings.FC_MODELS;
        final String[] names = {"Built-in (weekday-aware)", "HAP \u2014 Hour-Ahead Projection"};
        int cur = java.util.Arrays.asList(values).indexOf(LmpSettings.fcModel(this));
        final int[] pick = {Math.max(0, cur)};
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Forecast model")
                .setSingleChoiceItems(names, pick[0], (d, w) -> pick[0] = w)
                .setPositiveButton("Save", (d, w) -> {
                    LmpSettings.setFcModel(this, values[pick[0]]);
                    projFailedAt = 0;
                    Toast.makeText(this, "Forecast model: " + names[pick[0]], Toast.LENGTH_SHORT).show();
                    if (!lmpRows.isEmpty()) {
                        showForecast(priceNode());
                        lmpScreen.setData(priceNode(), lmpRows, false);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void backfillNext() {
        if (!signIn.ready() || !lmpFlow || fetcher().busy() || backfillFails >= 10) return;
        if (screen != Screen.LMP) return; // not while the user is looking at the website
        if (LmpSettings.msToNextMinute() < 20000) return; // not enough time before the live refresh
        if (projectionDue()) return; // the projection read uses this minute's spare time
        final String node = priceNode();
        String ie = null;
        for (String x : Forecast.backfillTargets(LmpHistory.get(this, node), System.currentTimeMillis())) {
            Integer df = dayFails.get(node + "|" + dayOf(x));
            if (!backfillTried.contains(node + "|" + x) && (df == null || df < 3)) {
                ie = x;
                break;
            }
        }
        if (ie == null) return;
        final String target = ie;
        backfillTried.add(node + "|" + target);
        backfillCurrent = node + "|" + target;
        ev("history: reading Interval End " + target);
        fetcher().backfill(target, rows -> {
            backfillCurrent = null;
            String dk = node + "|" + dayOf(target);
            long end = Forecast.parseKey(target);
            boolean ok = false;
            if (rows != null) {
                for (LmpScreen.Interval r : rows) {
                    long t = Forecast.parseKey(r.time);
                    if (t <= end && t > end - 35 * 60000L) ok = true;
                }
            }
            if (!ok) {
                backfillFails++;
                int f = (dayFails.containsKey(dk) ? dayFails.get(dk) : 0) + 1;
                dayFails.put(dk, f);
                ev("history: no data for " + target + (backfillFails >= 10 ? " - stopping history reads for now"
                        : f >= 3 ? " - skipping " + dayOf(target) + " for now" : ""));
                h.postDelayed(this::backfillNext, 500);
                return;
            }
            backfillFails = 0;
            dayFails.put(dk, 0);
            LmpHistory.add(this, node, rows);
            ev("history: saved " + rows.size() + " intervals for " + target);
            if (!lmpRows.isEmpty() && node.equals(priceNode())) {
                showForecast(node);
                lmpScreen.setData(node, lmpRows, false);
            }
            h.postDelayed(this::backfillNext, 500);
        });
    }

    private void lmpInfo() {
        String t = new java.text.SimpleDateFormat("h:mm a", Locale.US).format(new java.util.Date(lmpUpdatedAt - lmpUpdatedAt % 60000));
        lmpScreen.setInfo("Interval End " + fetcher().target() + "  \u2022  Updated " + t + "  \u2022  auto every minute");
    }

    private long lastLostAt = 0;

    /** A failed background refresh keeps the old data; a failed visible run shows the error with support details. */
    private void lmpFail(String msg, boolean silent) {
        // First check whether MPI ended the session (e.g. the same account signed in on another
        // device): then the only fix is signing in again, so go there instead of showing an error.
        js("__mpi.sessionLost()", o -> {
            if (o != null && o.optBoolean("netError")) {
                ev("network problem on the MPI page - will retry");
                showLmpFail(msg, true);
            } else if (o != null && o.optBoolean("lost") && signIn.ready()
                    && System.currentTimeMillis() - lastLostAt > 10 * 60000) {
                // at most once per 10 minutes, so a page that never shows the menu can't cause a sign-in loop
                lastLostAt = System.currentTimeMillis();
                ev("MPI session ended (" + o.optString("why") + ") - back to sign-in");
                lmpRows.clear();
                Toast.makeText(this, "Your MPI session ended (maybe MPI was signed in on another device). "
                        + (SavedLogin.on(this) ? "Signing back in automatically..." : "Please sign in again."), Toast.LENGTH_LONG).show();
                signIn.signOut(false); // MPI ended it: sign back in automatically if the password is saved
            } else {
                showLmpFail(msg, silent);
            }
        });
    }

    private void showLmpFail(String msg, boolean silent) {
        if (silent && !lmpRows.isEmpty()) {
            ev("auto refresh failed: " + msg);
            lmpScreen.setInfo("Update failed \u2014 showing data from "
                    + new java.text.SimpleDateFormat("h:mm a", Locale.US).format(new java.util.Date(lmpUpdatedAt))
                    + ". Retrying next minute.");
            return;
        }
        StringBuilder log = new StringBuilder();
        for (String line : evText().split("\n")) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("filter") || l.contains("funnel") || l.contains("dropdown") || l.contains("price") || l.contains("menu")
                    || l.contains("interval") || l.contains("dipc") || l.contains("refresh")) {
                log.append(line).append('\n');
            }
        }
        js("__mpi.diag(" + JSONObject.quote(priceNode()) + ")", o -> {
            String page = o == null ? "(no page info)" : o.optString("text", "");
            lmpScreen.showError(msg, log + "\n" + page);
        });
    }

    /** Website menu navigation for other pages (Market Result, Status...). */
    private void goPath(String[] path) {
        if (!signIn.ready()) {
            toast("Sign in first");
            return;
        }
        lmpFlow = false;
        lastPath = path;
        show(Screen.WEB);
        toast("Opening " + path[path.length - 1] + "...");
        fetcher().navigate(path, (ok, missing) -> {
            if (!ok) toast("Couldn't find \"" + missing + "\" on the page. Use \u22ee > Show site menu items and send me a screenshot.");
        });
    }

    // ------------------------------------------------------------------ SiteBridge (used by LmpFetcher)

    @Override
    public void tap(float cssX, float cssY) {
        WebView w = cur();
        @SuppressWarnings("deprecation") float s = w.getScale(); // CSS px -> view px
        float x = cssX * s, y = cssY * s;
        long t = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
        android.view.MotionEvent up = android.view.MotionEvent.obtain(t, t + 80, android.view.MotionEvent.ACTION_UP, x, y, 0);
        w.dispatchTouchEvent(down);
        h.postDelayed(() -> {
            w.dispatchTouchEvent(up);
            down.recycle();
            up.recycle();
        }, 80);
    }

    @Override
    public void inject() {
        cur().evaluateJavascript(mpiJs, null);
    }

    @Override
    public android.os.Handler handler() {
        return h;
    }

    @Override
    public void log(String msg) {
        ev(msg);
    }

    private void show(Screen s) {
        screen = s;
        cards.setVisible(s == Screen.CARDS);
        lmpScreen.setVisibility(s == Screen.LMP ? View.VISIBLE : View.GONE);
        if (s == Screen.LMP) lmpScreen.bringToFront();
        toolbar.setNavigationIcon(s == Screen.LMP ? null : tinted(R.drawable.ic_arrow_back, Color.WHITE));
        if (getSupportActionBar() != null && s == Screen.LMP) {
            getSupportActionBar().setTitle("DIPC LMPs");
            getSupportActionBar().setSubtitle(priceNode());
        } else if (getSupportActionBar() != null) {
            if (s == Screen.WEB) {
                getSupportActionBar().setTitle(site.pageTitle.isEmpty() ? "MPI UIP" : site.pageTitle);
                getSupportActionBar().setSubtitle("Website view");
            } else {
                getSupportActionBar().setTitle(site.pageTitle.isEmpty() ? "MPI UIP" : site.pageTitle);
                getSupportActionBar().setSubtitle("Card view");
            }
        }
        invalidateOptionsMenu();
    }

    private void openCards() {
        cards.open(priceNode(), () -> show(Screen.CARDS));
    }

    // ------------------------------------------------------------------ helpers

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private Drawable tinted(int res, int color) {
        Drawable d = ContextCompat.getDrawable(this, res);
        if (d == null) return null;
        d = DrawableCompat.wrap(d.mutate());
        DrawableCompat.setTint(d, color);
        return d;
    }

    @Override
    public void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private String loadAsset(String name) {
        try (InputStream in = getAssets().open(name);
             ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            return bo.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    private void goBack() {
        if (screen == Screen.CARDS) show(Screen.WEB);
        else if (cur().canGoBack()) cur().goBack();
    }

    /** Runs a JS expression from mpi.js and hands back the parsed JSON (or null). */
    @Override
    public void js(String expr, SiteBridge.Cb cb) {
        String code = "(function(){try{return " + expr
                + "}catch(e){return JSON.stringify({jsError:String(e)})}})()";
        cur().evaluateJavascript(code, raw -> {
            JSONObject o = null;
            try {
                Object v = new JSONTokener(raw == null ? "null" : raw).nextValue();
                if (v instanceof String) o = new JSONObject((String) v);
            } catch (Exception ignored) {
            }
            if (cb != null) cb.on(o);
        });
    }
}
