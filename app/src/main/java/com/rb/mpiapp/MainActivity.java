package com.rb.mpiapp;

import android.app.DownloadManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.security.KeyChain;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ClientCertRequest;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final String BASE = "https://mpiuip.iemop.ph/mpi/logon.do";
    private static final int BLUE = 0xFF0F4271;

    private enum Screen { WEB, CARDS, LMP }

    private enum Phase { CHECK, NEED_LOGIN, LOGGING_IN, WEB_LOGIN, READY }

    private interface JsCb { void on(JSONObject o); }

    private final Handler h = new Handler(Looper.getMainLooper());

    private Toolbar toolbar;
    private WebView web;
    private FrameLayout webHost;
    private LmpScreen lmpScreen;
    private final List<LmpScreen.Interval> lmpRows = new ArrayList<>();
    private final ArrayList<WebView> popups = new ArrayList<>();
    private long lastPopupAt = 0;
    private int popupBurst = 0;
    private ProgressBar progress;
    private LinearLayout cardsPanel, loginForm;
    private TextView tvLoginError, tvChecking, cardInfo;
    private View loginOverlay, loginSpinner;
    private EditText inUser, inPass, cardSearch;
    private ProgressBar readyBar;
    private TextView tvReady, tvReadyPct, tvReadyHint;
    private boolean siteReady = false;
    private View btnLogin;
    private int readyAnim = 0;
    private boolean stuckReload = false;
    private RecyclerView cardList;

    private SharedPreferences prefs;
    private String mpiJs = "";
    private Screen screen = Screen.WEB;
    private Phase phase = Phase.CHECK;
    private long phaseStart = System.currentTimeMillis();
    private String pageTitle = "";
    private String loadError = "";
    private boolean sslAllowed = false;
    private boolean sslDialogOpen = false;
    private boolean certPicking = false;
    private boolean sslChecking = false;
    private final java.util.ArrayList<String> events = new java.util.ArrayList<>();

    private synchronized void ev(String msg) {
        events.add(new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()) + " " + msg);
        while (events.size() > 25) events.remove(0);
    }

    private synchronized String evText() {
        StringBuilder sb = new StringBuilder();
        for (String e : events) sb.append(e).append("\n");
        return sb.toString();
    }
    private final CardAdapter cardAdapter = new CardAdapter();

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

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("mpi", MODE_PRIVATE);
        mpiJs = loadAsset("mpi.js");

        toolbar = findViewById(R.id.toolbar);
        web = findViewById(R.id.web);
        webHost = findViewById(R.id.webHost);
        applyKeepOn();
        lmpScreen = new LmpScreen(this, new LmpScreen.Actions() {
            public void refresh() { openLmp(); }
            public void older() { loadOlder(); }
            public void changeNode() { askNode(MainActivity.this::openLmp); }
            public void website() { show(Screen.WEB); }
        });
        lmpScreen.setVisibility(View.GONE);
        webHost.addView(lmpScreen, new FrameLayout.LayoutParams(-1, -1));
        progress = findViewById(R.id.progress);
        cardsPanel = findViewById(R.id.cardsPanel);
        loginForm = findViewById(R.id.loginForm);
        tvLoginError = findViewById(R.id.tvLoginError);
        tvChecking = findViewById(R.id.tvChecking);
        loginOverlay = findViewById(R.id.loginOverlay);
        loginSpinner = findViewById(R.id.loginSpinner);
        inUser = findViewById(R.id.inUser);
        inPass = findViewById(R.id.inPass);
        cardSearch = findViewById(R.id.cardSearch);
        readyBar = findViewById(R.id.readyBar);
        tvReady = findViewById(R.id.tvReady);
        tvReadyPct = findViewById(R.id.tvReadyPct);
        tvReadyHint = findViewById(R.id.tvReadyHint);
        tvReadyHint.setOnClickListener(v -> {
            if (!stuckReload || siteReady) return;
            boolean waitingOnSession = lastInstAction > System.currentTimeMillis();
            lastInstAction = 0;
            reloadSignIn("user tapped reload", waitingOnSession);
        });
        cardInfo = findViewById(R.id.cardInfo);
        cardList = findViewById(R.id.cardList);

        setSupportActionBar(toolbar);
        toolbar.setNavigationIcon(tinted(R.drawable.ic_arrow_back, Color.WHITE));
        toolbar.setNavigationOnClickListener(v -> goBack());
        android.graphics.drawable.Drawable mark = androidx.core.content.ContextCompat.getDrawable(this, R.drawable.iemop_mark_white);
        if (mark != null) {
            android.graphics.Bitmap bm = ((android.graphics.drawable.BitmapDrawable) mark).getBitmap();
            int px = dp(28);
            toolbar.setLogo(new android.graphics.drawable.BitmapDrawable(getResources(),
                    android.graphics.Bitmap.createScaledBitmap(bm, px, px, true)));
        }

        setupWebView();
        setupCards();
        setupLogin();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (loginOverlay.getVisibility() == View.VISIBLE) {
                    finish();
                } else if (screen == Screen.LMP) {
                    moveTaskToBack(true);
                } else if (screen == Screen.CARDS || (phase == Phase.READY && prefs.getBoolean("autoLmp", true) && !webMode())) {
                    show(screen == Screen.CARDS ? Screen.WEB : Screen.LMP);
                } else if (cur().canGoBack()) {
                    cur().goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        });

        phase = Phase.CHECK;
        phaseStart = System.currentTimeMillis();
        show(Screen.WEB);
        web.loadUrl(BASE);
        h.postDelayed(monitor, 4000);
        schedulePoll(1200);
    }

    @Override
    protected void onDestroy() {
        MonitorService.stop(this);
        h.removeCallbacksAndMessages(null);
        h.removeCallbacks(monitor);
        for (WebView w : popups) w.destroy();
        if (web != null) web.destroy();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ helpers

    private int lastProg = -1, stallTicks = 0, stallRetries = 0, instTries = 0;
    private boolean committed = false;
    private final Runnable monitor = new Runnable() {
        @Override
        public void run() {
            try {
                if (!popups.isEmpty() || phase == Phase.READY) {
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
                if (stallTicks >= 2 && p < 100 && !committed) {
                    stallTicks = 0;
                    if (stallRetries < 8) {
                        stallRetries++;
                        ev("stalled at " + p + "% - restarting load (" + stallRetries + ")");
                        w.stopLoading();
                        String u = w.getUrl();
                        if (w == web && (u == null || u.equals("about:blank") || u.contains("logon"))) {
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

    /** The site refuses to start when it thinks an old session is still open. Clear it. */
    private void checkInstance(final WebView v) {
        if (v != cur()) return;
        js("__mpi.state()", o -> {
            if (o == null || !o.optBoolean("inst")) return;
            long now = System.currentTimeMillis();
            if (now - lastInstAction < 3000) return;
            lastInstAction = now;
            handleInstance();
        });
    }

    private void resetSession() {
        ev("clearing the stuck session and reloading");
        instTries = 0;
        lastInstAction = System.currentTimeMillis();
        phaseStart = System.currentTimeMillis();
        closeAllPopups();
        web.stopLoading();
        web.clearHistory();
        CookieManager.getInstance().removeAllCookies(ok -> {
            WebStorage.getInstance().deleteAllData();
            web.clearCache(true);
            web.loadUrl("about:blank");
            h.postDelayed(() -> web.loadUrl(BASE), 400);
        });
    }

    /** The window the user is looking at: the newest pop-up, or the main view. */
    private WebView cur() {
        return popups.isEmpty() ? web : popups.get(popups.size() - 1);
    }

    private void closePopup(WebView w) {
        if (w != web && popups.remove(w)) {
            ev("window closed");
            webHost.removeView(w);
            w.destroy();
            show(screen);
        }
    }

    private void closeAllPopups() {
        while (!popups.isEmpty()) closePopup(popups.get(popups.size() - 1));
    }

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

    private void toast(String s) {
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

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View v = getCurrentFocus();
        if (imm != null && v != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    private void goBack() {
        if (screen == Screen.CARDS) show(Screen.WEB);
        else if (cur().canGoBack()) cur().goBack();
    }

    /** Runs a JS expression from mpi.js and hands back the parsed JSON (or null). */
    private void js(String expr, JsCb cb) {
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

    // ------------------------------------------------------------------ webview

    private void setupWebView() {
        configure(web);
    }

    /** Applies all settings and handlers to a WebView (the main one or a pop-up window). */
    private void configure(final WebView web) {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                ev("nav " + u);
                String host = u.getHost();
                String scheme = u.getScheme();
                if (host != null && !host.endsWith("iemop.ph")
                        && ("http".equals(scheme) || "https".equals(scheme))) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap f) {
                ev((v == web ? "page started " : "popup page started ") + url);
                if (v == cur()) committed = false;
                loadError = "";
                progress.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageCommitVisible(WebView v, String url) {
                ev("visible " + url);
                v.evaluateJavascript(mpiJs, null);
                if (v == cur()) committed = true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                ev("error " + e.getErrorCode() + " " + e.getDescription() + " main=" + r.isForMainFrame() + " " + r.getUrl());
                if (r.isForMainFrame()) {
                    loadError = "Can't load the site (" + e.getDescription() + ").";
                }
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
                ev("http " + e.getStatusCode() + " main=" + r.isForMainFrame());
                if (r.isForMainFrame() && e.getStatusCode() >= 400) {
                    loadError = "The server replied with HTTP " + e.getStatusCode() + ".";
                }
            }

            // The phone doesn't fully trust the site's security certificate. Ask before going on.
            @Override
            public void onReceivedSslError(WebView v, SslErrorHandler handler, SslError err) {
                String host = Uri.parse(err.getUrl()).getHost();
                ev("SSL error primary=" + err.getPrimaryError() + " untrusted=" + err.hasError(SslError.SSL_UNTRUSTED)
                        + " idmismatch=" + err.hasError(SslError.SSL_IDMISMATCH)
                        + " expired=" + err.hasError(SslError.SSL_EXPIRED) + " allowed=" + sslAllowed);
                boolean ours = host != null && host.endsWith("iemop.ph");
                String why;
                switch (err.getPrimaryError()) {
                    case SslError.SSL_UNTRUSTED:
                        why = "its certificate issuer isn't trusted by this phone";
                        break;
                    case SslError.SSL_EXPIRED:
                        why = "its certificate has expired";
                        break;
                    case SslError.SSL_IDMISMATCH:
                        why = "its certificate is for a different site name";
                        break;
                    case SslError.SSL_NOTYETVALID:
                        why = "its certificate isn't valid yet";
                        break;
                    case SslError.SSL_DATE_INVALID:
                        why = "its certificate date is invalid (check the phone's date and time)";
                        break;
                    default:
                        why = "its certificate could not be verified";
                        break;
                }
                loadError = "Security certificate problem: " + why + ".";
                if (!ours) {
                    handler.cancel();
                    return;
                }
                if (sslAllowed) {
                    handler.proceed();
                    return;
                }
                if (sslDialogOpen) {
                    handler.cancel();
                    return;
                }
                // Many sites don't send their intermediate certificate. Desktop browsers fetch it
                // themselves; do the same here, and only continue if the phone then trusts the chain
                // and nothing else (name, dates) is wrong.
                final String whyF = why;
                final String hostF = host;
                final X509Certificate leaf = TrustHelper.fromSsl(err.getCertificate());
                boolean onlyUntrusted = err.hasError(SslError.SSL_UNTRUSTED)
                        && !err.hasError(SslError.SSL_IDMISMATCH)
                        && !err.hasError(SslError.SSL_EXPIRED)
                        && !err.hasError(SslError.SSL_NOTYETVALID)
                        && !err.hasError(SslError.SSL_DATE_INVALID)
                        && !err.hasError(SslError.SSL_INVALID);
                if (leaf != null && onlyUntrusted && !sslChecking) {
                    sslChecking = true;
                    new Thread(() -> {
                        final boolean ok = TrustHelper.verifyWithAia(leaf);
                        runOnUiThread(() -> {
                            sslChecking = false;
                            if (ok) {
                                sslAllowed = true;
                                handler.proceed();
                                h.postDelayed(() -> web.reload(), 400);
                            } else {
                                askSslContinue(handler, hostF, whyF);
                            }
                        });
                    }).start();
                    return;
                }
                if (sslChecking) {
                    handler.cancel();
                    return;
                }
                askSslContinue(handler, host, why);
            }

            // The site asks for the digital certificate installed on this phone.
            @Override
            public void onReceivedClientCertRequest(WebView v, ClientCertRequest req) {
                String saved = prefs.getString("certAlias", null);
                ev("client certificate requested by " + req.getHost() + " (saved=" + (saved != null) + ")");
                if (saved != null) {
                    useCert(req, saved);
                    return;
                }
                certPicking = true;
                KeyChain.choosePrivateKeyAlias(MainActivity.this, alias -> {
                    certPicking = false;
                    phaseStart = System.currentTimeMillis();
                    ev("certificate chosen: " + (alias == null ? "none" : "yes"));
                    if (alias == null) {
                        loadError = "No digital certificate is installed or selected on this phone."
                                + " Install your .p12/.pfx certificate first.";
                        req.ignore();
                        return;
                    }
                    prefs.edit().putString("certAlias", alias).apply();
                    useCert(req, alias);
                }, req.getKeyTypes(), req.getPrincipals(), req.getHost(), req.getPort(), null);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                ev("page finished " + url);
                v.setTag(0);
                progress.setVisibility(View.GONE);
                v.evaluateJavascript(mpiJs, null);
                CookieManager.getInstance().flush();
                h.postDelayed(() -> checkInstance(v), 700);
                if (phase == Phase.READY) h.postDelayed(MainActivity.this::checkSession, 900);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                if (v != cur()) return;
                progress.setProgress(p);
                progress.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }

            // The site opens its main page in a separate window (as on desktop). Give it its own
            // view on top of this one so the site's own window checks keep working.
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                long now = System.currentTimeMillis();
                popupBurst = (now - lastPopupAt < 2500) ? popupBurst + 1 : 0;
                lastPopupAt = now;
                ev("window.open requested (" + popupBurst + ")");
                if (popupBurst > 4) return false;
                WebView pop = new WebView(MainActivity.this);
                configure(pop);
                webHost.addView(pop, new FrameLayout.LayoutParams(-1, -1));
                if (screen == Screen.LMP) lmpScreen.bringToFront();
                popups.add(pop);
                WebView.WebViewTransport t = (WebView.WebViewTransport) resultMsg.obj;
                t.setWebView(pop);
                resultMsg.sendToTarget();
                show(screen);
                if (phase != Phase.READY) schedulePoll(1000);
                return true;
            }

            @Override
            public void onCloseWindow(WebView w) {
                closePopup(w);
            }

            @Override
            public void onReceivedTitle(WebView v, String t) {
                if (v != cur() || screen == Screen.LMP) return;
                pageTitle = t == null ? "" : t;
                if (screen == Screen.WEB && getSupportActionBar() != null) {
                    getSupportActionBar().setTitle(pageTitle.isEmpty() ? "MPI UIP" : pageTitle);
                }
            }

            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (filePathCb != null) filePathCb.onReceiveValue(null);
                filePathCb = cb;
                try {
                    chooser.launch(p.createIntent());
                } catch (Exception e) {
                    filePathCb = null;
                    return false;
                }
                return true;
            }
        });

        web.setDownloadListener((url, ua, cd, mime, len) -> {
            if (url.startsWith("blob:")) {
                toast("This file can only be saved from the website view.");
                return;
            }
            try {
                DownloadManager.Request rq = new DownloadManager.Request(Uri.parse(url));
                String ck = CookieManager.getInstance().getCookie(url);
                if (ck != null) rq.addRequestHeader("Cookie", ck);
                rq.addRequestHeader("User-Agent", ua);
                rq.setMimeType(mime);
                rq.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                String fn = URLUtil.guessFileName(url, cd, mime);
                rq.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fn);
                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                dm.enqueue(rq);
                toast("Downloading " + fn);
            } catch (Exception e) {
                toast("Download failed");
            }
        });
    }

    private void askSslContinue(final SslErrorHandler handler, String host, String why) {
        if (sslDialogOpen) {
            handler.cancel();
            return;
        }
        sslDialogOpen = true;
        ev("showing security warning");
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Security warning")
                .setMessage(host + " can't be verified: " + why
                        + ".\n\nOnly continue if you are on a trusted network and this is your organization's site.")
                .setCancelable(false)
                .setPositiveButton("Continue", (d, w) -> {
                    ev("user tapped Continue on security warning");
                    sslDialogOpen = false;
                    sslAllowed = true;
                    handler.proceed();
                    h.postDelayed(() -> cur().reload(), 400);
                })
                .setNegativeButton("Cancel", (d, w) -> {
                    sslDialogOpen = false;
                    handler.cancel();
                })
                .show();
    }

    private void useCert(final ClientCertRequest req, final String alias) {
        new Thread(() -> {
            try {
                PrivateKey key = KeyChain.getPrivateKey(this, alias);
                X509Certificate[] chain = KeyChain.getCertificateChain(this, alias);
                ev("certificate key=" + (key != null) + " chain=" + (chain == null ? 0 : chain.length));
                if (key != null && chain != null) {
                    req.proceed(key, chain);
                } else {
                    prefs.edit().remove("certAlias").apply();
                    req.ignore();
                }
            } catch (Exception e) {
                prefs.edit().remove("certAlias").apply();
                req.ignore();
            }
        }).start();
    }

    // ------------------------------------------------------------------ sign-in flow

    private void setupLogin() {
        inUser.setText(prefs.getString("user", ""));
        btnLogin = findViewById(R.id.btnLogin);
        btnLogin.setOnClickListener(v -> doLogin());
        findViewById(R.id.tvWebLogin).setOnClickListener(v -> useWebLogin());
        findViewById(R.id.btnGear).setOnClickListener(v -> {
            android.content.Context th = new androidx.appcompat.view.ContextThemeWrapper(this, R.style.ThemeOverlay_Mpi_Popup);
            androidx.appcompat.widget.PopupMenu pm = new androidx.appcompat.widget.PopupMenu(th, v, android.view.Gravity.END);
            int navy = 0xFF0F4271;
            pm.getMenu().add(0, 1, 0, "Use website login instead").setIcon(tinted(R.drawable.ic_web, navy));
            pm.getMenu().add(0, 2, 1, "Test connection").setIcon(tinted(R.drawable.ic_wifi, navy));
            pm.getMenu().add(0, 3, 2, "Install my digital certificate").setIcon(tinted(R.drawable.ic_key, navy));
            pm.getMenu().add(0, 4, 3, "Keep screen on").setIcon(tinted(R.drawable.ic_screen_on, navy))
                    .setCheckable(true).setChecked(prefs.getBoolean("keepOn", false));
            showMenuIcons(pm.getMenu());
            try {
                pm.getClass().getMethod("setForceShowIcon", boolean.class).invoke(pm, true);
            } catch (Exception ignored) {
            }
            pm.setOnMenuItemClickListener(it -> {
                int id = it.getItemId();
                if (id == 4) {
                    setKeepOn(!prefs.getBoolean("keepOn", false));
                    return true;
                }
                findViewById(id == 1 ? R.id.tvWebLogin : id == 2 ? R.id.tvTest : R.id.tvCert).performClick();
                return true;
            });
            pm.show();
        });
        findViewById(R.id.tvTest).setOnClickListener(v -> runTest());
        findViewById(R.id.tvCert).setOnClickListener(v -> {
            toast("Choose your certificate file (.p12 or .pfx)");
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            certPicker.launch(i);
        });
    }

    private void showLoginForm(String msg) {
        if (phase == Phase.READY) MonitorService.stop(this);
        final boolean wasLoggingIn = phase == Phase.LOGGING_IN;
        if (phase != Phase.NEED_LOGIN) {
            readyAnim = 0;
            setReadiness(false, Math.min(cur().getProgress(), 85), "Connecting to MPI...",
                    "Please wait. Sign-in unlocks when the site is ready.");
        }
        phase = Phase.NEED_LOGIN;
        schedulePoll(300);
        loginOverlay.setVisibility(View.VISIBLE);
        loginSpinner.setVisibility(View.GONE);
        tvChecking.setVisibility(View.GONE);
        loginForm.setVisibility(View.VISIBLE);
        // No red notes under the password field. Real sign-in problems show briefly as a toast.
        tvLoginError.setVisibility(View.GONE);
        if (msg != null && !msg.isEmpty()) {
            ev("login note: " + msg);
            if (wasLoggingIn) toast(msg);
        }
    }

    private void showChecking(String text) {
        loginOverlay.setVisibility(View.VISIBLE);
        loginSpinner.setVisibility(View.VISIBLE);
        tvChecking.setText(text);
        tvChecking.setVisibility(View.VISIBLE);
        loginForm.setVisibility(View.GONE);
    }

    private int signPct = 0;

    /** Login stays on screen, locked, with a bar that only moves forward while the site signs in. */
    private void showSigningIn() {
        int prog = cur().getProgress();
        long secs = (System.currentTimeMillis() - phaseStart) / 1000;
        signPct = Math.min(95, Math.max(signPct + 2, Math.max(signPct, prog * 95 / 100)));
        setReadiness(false, signPct, "Signing in...",
                secs > 20 ? "Still signing in. The MPI site is slow to respond."
                        : "Verifying your username and password with MPI. The page may reload \u2014 that's normal.");
        tvReadyPct.setText(signPct + "%");
    }

    private void doLogin() {
        if (!siteReady) {
            toast("Please wait \u2014 the site isn't ready for sign-in yet");
            return;
        }
        String u = inUser.getText() == null ? "" : inUser.getText().toString().trim();
        String p = inPass.getText() == null ? "" : inPass.getText().toString();
        if (u.isEmpty() || p.isEmpty()) {
            showLoginForm("Enter your username and password.");
            return;
        }
        hideKeyboard();
        prefs.edit().putString("user", u).apply();
        phase = Phase.LOGGING_IN;
        signPct = 5;
        showSigningIn();
        phaseStart = System.currentTimeMillis();
        cur().evaluateJavascript(mpiJs, null);
        js("__mpi.login(" + JSONObject.quote(u) + "," + JSONObject.quote(p) + ")", o -> {
            if (o == null || !o.optBoolean("ok")) {
                showLoginForm(loadError.isEmpty()
                        ? "The sign-in page isn't ready (nothing loaded). Tap Login to retry, or use website login to see what the site shows."
                        : loadError + " Use website login to pick your certificate.");
                String cu = cur().getUrl();
                if (popups.isEmpty() && (cu == null || cu.equals("about:blank"))) web.loadUrl(BASE);
                return;
            }
            phaseStart = System.currentTimeMillis();
            schedulePoll(1000);
        });
    }

    /** Reports exactly what happens when this phone tries to reach the site. */
    private void runTest() {
        toast("Testing connection...");
        final String webInfo = "App page: " + (cur().getUrl() == null ? "(nothing loaded)" : cur().getUrl())
                + "\nWindows open: " + (1 + popups.size())
                + "\nProgress: " + cur().getProgress() + "%"
                + (loadError.isEmpty() ? "" : "\n" + loadError);
        new Thread(() -> {
            String msg = TrustHelper.describe(Uri.parse(BASE).getHost()) + "\n" + webInfo
                    + "\n\nEvents:\n" + evText();
            runOnUiThread(() -> {
                final String dump = "(function(){try{var d=document;var o=[];"
                        + "o.push('title: '+d.title);o.push('url: '+location.href);o.push('window.name: '+window.name);"
                        + "o.push('opener: '+(window.opener?'yes':'no'));"
                        + "o.push('inputs: '+d.querySelectorAll('input').length+' forms: '+d.forms.length+' iframes: '+d.querySelectorAll('iframe,frame').length);"
                        + "var t=(d.body?d.body.innerText:'').replace(/\\s+/g,' ').trim();o.push('text('+t.length+'): '+t.substring(0,500));"
                        + "var h=(d.documentElement?d.documentElement.outerHTML:'').replace(/\\s+/g,' ');o.push('html('+h.length+'): '+h.substring(0,900));"
                        + "return o.join('\\n');}catch(e){return 'dump error '+e;}})()";
                cur().evaluateJavascript(dump, raw -> {
                    String pg = "";
                    try {
                        pg = (String) new org.json.JSONTokener(raw).nextValue();
                    } catch (Exception e) {
                        pg = String.valueOf(raw);
                    }
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(MainActivity.this)
                            .setTitle("Connection test")
                            .setMessage(msg + "\n\nPage content:\n" + pg)
                            .setPositiveButton("OK", null)
                            .show();
                });
            });
        }).start();
    }

    private void useWebLogin() {
        phase = Phase.WEB_LOGIN;
        phaseStart = System.currentTimeMillis();
        loginOverlay.setVisibility(View.GONE);
        show(Screen.WEB);
        schedulePoll(1000);
    }

    /** Login screen readiness: fields unlock only when the site's sign-in form is there. */
    private void setReadiness(boolean ready, int pct, String title, String hint) {
        siteReady = ready;
        if (readyBar == null) return;
        pct = Math.max(0, Math.min(100, pct));
        readyBar.setProgress(pct);
        int col = ready ? Color.parseColor("#2E7D32") : Color.parseColor("#0F4271");
        readyBar.setProgressTintList(android.content.res.ColorStateList.valueOf(col));
        tvReady.setText(title);
        tvReady.setTextColor(ready ? col : Color.parseColor("#212121"));
        tvReadyPct.setText(ready ? "\u2713 Ready" : pct + "%");
        tvReadyPct.setTextColor(ready ? col : Color.parseColor("#757575"));
        tvReadyHint.setText(hint);
        tvReadyHint.setTextColor(!ready && hint.contains("Tap here") ? Color.parseColor("#C62828") : Color.parseColor("#757575"));
        inUser.setEnabled(ready);
        inPass.setEnabled(ready);
        btnLogin.setEnabled(ready);
        btnLogin.setAlpha(ready ? 1f : 0.45f);
        inUser.setAlpha(ready ? 1f : 0.6f);
        inPass.setAlpha(ready ? 1f : 0.6f);
    }

    private int autoReloads = 0;
    private long lastInstAction = 0;
    private int instResets = 0;

    /** "Another instance" page: tap the site's Logoff twice, then wipe the old session and start fresh. */
    private void handleInstance() {
        instTries++;
        if (instTries <= 2) {
            ev("site says another session is open - tapping Logoff (" + instTries + ")");
            js("__mpi.logoff()", r -> {
                if (r == null || !r.optBoolean("ok")) {
                    ev("Logoff link not found");
                    resetSession();
                }
            });
        } else if (instResets < 3) {
            instResets++;
            resetSession();
        } else {
            setReadiness(false, 90, "The site still sees another MPI session",
                    "Sign out of MPI on your computer or other device, then tap here to try again.");
            stuckReload = true;
            instResets = 0;
            instTries = 0;
            lastInstAction = System.currentTimeMillis() + 60000; // wait for the user
        }
    }

    /** Restarts the sign-in page. deep = also clear the site's cookies, storage and cache. */
    private void reloadSignIn(String why, boolean deep) {
        ev("reloading sign-in page: " + why + (deep ? " (clearing old session data)" : ""));
        stuckReload = false;
        readyAnim = 0;
        phaseStart = System.currentTimeMillis();
        closeAllPopups();
        web.stopLoading();
        setReadiness(false, 0, "Loading the sign-in page...",
                deep ? "Clearing old session data and starting fresh..." : "The site was stuck. Reloading it for you...");
        if (deep) {
            CookieManager.getInstance().removeAllCookies(ok -> {
                WebStorage.getInstance().deleteAllData();
                web.clearCache(true);
                web.loadUrl("about:blank");
                h.postDelayed(() -> web.loadUrl(BASE), 400);
            });
        } else {
            web.loadUrl(BASE);
        }
    }

    /** Works out how far along the site is and updates the bar. */
    private void updateReadiness(JSONObject o) {
        boolean login = o != null && o.optBoolean("login");
        boolean inst = o != null && o.optBoolean("inst");
        int prog = cur().getProgress();
        long secs = (System.currentTimeMillis() - phaseStart) / 1000;
        if (login) {
            if (!siteReady) ev("sign-in form ready");
            setReadiness(true, 100, "Ready \u2014 you can sign in now",
                    "Enter your MPI username and password, then tap Login.");
        } else if (inst && lastInstAction > System.currentTimeMillis()) {
            // gave up for now: ask the user to close the other session
            setReadiness(false, 90, "The site still sees another MPI session",
                    "Sign out of MPI on your computer or other device, then tap here to try again.");
        } else if (inst) {
            setReadiness(false, 60 + Math.min(30, instTries * 10), "Clearing your previous session...",
                    "The site still had an old session open. This takes a few seconds.");
            long now = System.currentTimeMillis();
            if (now - lastInstAction > 6000) {
                lastInstAction = now;
                handleInstance();
            }
        } else if (prog < 100) {
            readyAnim = Math.min(readyAnim + 1, 80);
            int shown = Math.max(prog * 90 / 100, readyAnim);
            setReadiness(false, shown, "Loading the sign-in page...",
                    secs > 25 ? "The site is slow to respond (page at " + prog + "%). Tap here to reload it."
                            : "Checking the security certificate and loading the sign-in page.");
        } else {
            setReadiness(false, 92, "Waiting for the sign-in form...",
                    secs > 25 ? "The page loaded but the sign-in form hasn't appeared. Tap here to reload it."
                            : "Almost there. Sign-in unlocks in a moment.");
        }
        stuckReload = (!login && !inst && secs > 25) || (inst && lastInstAction > System.currentTimeMillis());
        if (login) {
            autoReloads = 0;
            instTries = 0;
            instResets = 0;
        }
        // Self-repair: reload twice, then start completely fresh once. After that, leave it to the user.
        // never while the security warning is open or the certificate picker is showing
        if (!login && !inst && secs > 35 && phase == Phase.NEED_LOGIN && autoReloads < 3 && !sslDialogOpen && !sslChecking && !certPicking && hasWindowFocus()) {
            autoReloads++;
            reloadSignIn("not ready after " + secs + "s (auto " + autoReloads + "/3)", autoReloads == 3);
        }
    }

    private final Runnable pollTask = this::pollState;

    /** One polling loop only: re-posting replaces any pending check. */
    private void schedulePoll(long ms) {
        h.removeCallbacks(pollTask);
        h.postDelayed(pollTask, ms);
    }

    private void pollState() {
        if (phase == Phase.READY) return;
        // The site may never report "finished" (a slow resource), so inject our script every time.
        cur().evaluateJavascript(mpiJs, null);
        js("__mpi.state()", o -> {
            boolean app = o != null && o.optBoolean("app");
            boolean login = o != null && o.optBoolean("login");
            String err = o == null ? "" : o.optString("err", "");
            long elapsed = System.currentTimeMillis() - phaseStart;
            if (phase == Phase.CHECK) {
                if (app) enterReady();
                else {
                    if (elapsed > 2500 || login) {
                        showLoginForm(loadError.isEmpty() ? null : loadError + " Tap Test connection for details.");
                    }
                    updateReadiness(o);
                }
            } else if (phase == Phase.LOGGING_IN) {
                // The site posts the form by reloading the sign-in page, so a reload is expected.
                // Only call it a failure when the sign-in form is back, fully loaded, with an error.
                boolean settled = login && cur().getProgress() >= 100;
                if (app) {
                    enterReady();
                } else if (settled && !err.isEmpty() && elapsed > 4000) {
                    inPass.setText("");
                    showLoginForm(err);
                } else if (elapsed > 45000) {
                    inPass.setText("");
                    showLoginForm("Sign-in did not complete. Please sign in again.");
                    reloadSignIn("sign-in took too long", false);
                } else {
                    showSigningIn();
                }
            } else if (phase == Phase.WEB_LOGIN || phase == Phase.NEED_LOGIN) {
                if (phase == Phase.NEED_LOGIN) updateReadiness(o);
                // Keep watching even while our login screen is up: the site may sign in by
                // certificate on its own and open the main page in a new window.
                if (app) {
                    ev("main page detected - showing it");
                    enterReady();
                }
            }
            if (phase != Phase.READY) schedulePoll(1500);
        });
    }

    /** If the session expires, bring our own login screen back. */
    private void checkSession() {
        if (phase != Phase.READY) return;
        js("__mpi.state()", o -> {
            if (phase == Phase.READY && o != null && o.optBoolean("login")) {
                showLoginForm("Your session ended. Please sign in again.");
            }
        });
    }

    private void enterReady() {
        boolean wasReady = phase == Phase.READY;
        phase = Phase.READY;
        syncMonitor();
        if (!wasReady && prefs.getBoolean("autoLmp", true)) {
            ev("auto-opening DIPC LMPs");
            show(homeScreen());
            lmpScreen.showLoading("Signed in. Opening DIPC LMPs...");
            // give the site's main page a moment to build its menus
            h.postDelayed(() -> { if (phase == Phase.READY) openLmp(); }, 2000);
        }
        inPass.setText("");
        loginOverlay.setVisibility(View.GONE);
        if (screen != Screen.LMP) show(Screen.WEB);
    }

    private void signOut() {
        showChecking("Signing out...");
        js("__mpi.logoff()", o -> {
            ev("site logoff " + (o != null && o.optBoolean("ok") ? "clicked" : "not found"));
            h.postDelayed(this::finishSignOut, 2000);
        });
    }

    private void finishSignOut() {
        MonitorService.stop(this);
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        WebStorage.getInstance().deleteAllData();
        showChecking("Signing out...");
        phase = Phase.CHECK;
        phaseStart = System.currentTimeMillis();
        closeAllPopups();
        web.loadUrl("about:blank");
        h.postDelayed(() -> web.loadUrl(BASE), 300);
        schedulePoll(1800);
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
        m.add(0, 2, 7, "Website view").setIcon(tinted(R.drawable.ic_web, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 4, 8, "Website home (Status)").setIcon(tinted(R.drawable.ic_home, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 11, 9, "Show site menu items").setIcon(tinted(R.drawable.ic_list, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        m.add(0, 6, 10, "Choose certificate again").setIcon(tinted(R.drawable.ic_key, navy)).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        showMenuIcons(m);
        return true;
    }

    /** Runs the background monitor only while signed in with an alert switched on. */
    private void syncMonitor() {
        if (phase == Phase.READY && PriceAlerts.anyOn(this)) {
            MonitorService.start(this, PriceAlerts.summary(this, priceNode()));
        } else {
            MonitorService.stop(this);
        }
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

    /** Overflow and popup menus hide icons by default; turn them on. */
    private static void showMenuIcons(Menu m) {
        try {
            java.lang.reflect.Method mt = m.getClass().getDeclaredMethod("setOptionalIconsVisible", boolean.class);
            mt.setAccessible(true);
            mt.invoke(m, true);
        } catch (Exception ignored) {
        }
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
                if (screen == Screen.LMP) openLmp();
                else if (lastPath != null) goPath(lastPath, false);
                else if (popups.isEmpty()) cur().reload();
                else toast("Open a page from the menu first");
                return true;
            case 4:
                show(Screen.WEB);
                if (popups.isEmpty()) web.loadUrl(BASE);
                else goPath(new String[]{"Status"}, false);
                return true;
            case 7:
                goPath(new String[]{"Market Result"}, false);
                return true;
            case 8:
                goPath(new String[]{"Market Result", "DIPC Output Displays"}, false);
                return true;
            case 10:
                openLmp();
                return true;
            case 16:
                PriceAlerts.showSettings(this, this::syncMonitor);
                return true;
            case 15:
                setKeepOn(!prefs.getBoolean("keepOn", false));
                item.setChecked(prefs.getBoolean("keepOn", false));
                return true;
            case 14:
                boolean toWeb = !webMode();
                prefs.edit().putString("viewMode", toWeb ? "web" : "android").apply();
                toast(toWeb ? "Website view on \u2014 LMPs still update every minute" : "Android view on");
                if (phase == Phase.READY) {
                    if (toWeb) show(Screen.WEB);
                    else if (lmpRows.isEmpty() && !lmpBusy) openLmp();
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
                askNode(() -> { if (phase == Phase.READY) openLmp(); });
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
                        .setPositiveButton("Logout", (d, w) -> signOut())
                        .setNegativeButton("Cancel", null).show();
                return true;
            case 6:
                prefs.edit().remove("certAlias").apply();
                toast("You'll be asked for your certificate again");
                web.loadUrl(BASE);
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    // ------------------------------------------------------------------ interval end + auto refresh

    private boolean lmpBusy = false, lmpSilent = false, lmpFlow = false;

    /** User setting: show the site itself instead of the Android LMP screen. */
    private boolean webMode() {
        return "web".equals(prefs.getString("viewMode", "android"));
    }

    private Screen homeScreen() {
        return webMode() ? Screen.WEB : Screen.LMP;
    }
    private String lmpTarget = "";
    private long lmpUpdatedAt = 0;

    /** :30 of this hour when the minute is 30 or less, otherwise the next hour at :00. */
    private static String targetIntervalEnd() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        if (c.get(java.util.Calendar.MINUTE) <= 30) {
            c.set(java.util.Calendar.MINUTE, 30);
        } else {
            c.set(java.util.Calendar.MINUTE, 0);
            c.add(java.util.Calendar.HOUR_OF_DAY, 1);
        }
        return new java.text.SimpleDateFormat("MM/dd/yyyy HH:mm", Locale.US).format(c.getTime());
    }

    /** Make sure the DIPC LMPs display is really open; otherwise walk the menu again, slower. */
    private void verifyLmpPage(int tries, int token) {
        if (token != navToken) return;
        cur().evaluateJavascript(mpiJs, null);
        js("__mpi.isLmpPage()", o -> {
            if (token != navToken) return;
            if (o != null && o.optBoolean("ok")) {
                navAttempt = 0;
                navDelay = 1500;
                applyIntervalEnd(0, token);
            } else if (tries < 4) {
                h.postDelayed(() -> verifyLmpPage(tries + 1, token), 1500);
            } else if (navAttempt < 3) {
                navAttempt++;
                navDelay = 1500 + navAttempt * 1000;
                ev("not on DIPC LMPs (" + (o == null ? "?" : o.toString()) + ") - opening the menu again, attempt " + (navAttempt + 1));
                if (!lmpSilent) lmpScreen.showLoading("Reopening DIPC LMPs (try " + (navAttempt + 1) + ")...");
                goPath(LMP_PATH, true);
            } else {
                navAttempt = 0;
                navDelay = 1500;
                lmpFail("Couldn't open the DIPC LMPs page. The site opened a different display.");
            }
        });
    }

    private void applyIntervalEnd(int tries, int token) {
        if (token != navToken) return;
        final String target = targetIntervalEnd();
        lmpTarget = target;
        if (!lmpSilent) lmpScreen.showLoading("Setting Interval End to " + target + "...");
        cur().evaluateJavascript(mpiJs, null);
        js("__mpi.setIntervalEnd(" + JSONObject.quote(target) + ")", o -> {
            if (token != navToken) return;
            if (o != null && o.optBoolean("ok")) {
                ev("interval end " + o.optString("before") + " -> " + o.optString("now") + (o.optBoolean("applied") ? " (applied)" : " (no Apply button)"));
                // the page reloads its grid after Apply
                h.postDelayed(() -> applyNodeFilter(0, token), 3500);
            } else if (tries < 5) {
                h.postDelayed(() -> applyIntervalEnd(tries + 1, token), 1000);
            } else {
                ev("Interval End box not found (" + (o == null ? "?" : o.optString("why")) + ")");
                applyNodeFilter(0, token);
            }
        });
    }

    /** Every minute while the LMP screen is open: move Interval End forward and re-read. */
    private final Runnable lmpTicker = new Runnable() {
        @Override
        public void run() {
            h.removeCallbacks(this);
            if (phase == Phase.READY && (screen == Screen.LMP || (webMode() && screen == Screen.WEB)) && !lmpBusy && !lmpRows.isEmpty()) {
                ev("auto refresh");
                lmpBusy = true;
                lmpSilent = true;
                lmpScreen.setInfo("Updating\u2026  Interval End " + targetIntervalEnd());
                applyIntervalEnd(0, ++navToken);
            }
            h.postDelayed(this, msToNextMinute());
        }
    };

    /** Time until the next whole minute (hh:mm:00), plus a moment so the clock has ticked over. */
    private static long msToNextMinute() {
        long now = System.currentTimeMillis();
        return 60000 - (now % 60000) + 300;
    }

    private void lmpInfo() {
        String t = new java.text.SimpleDateFormat("h:mm a", Locale.US).format(new java.util.Date(lmpUpdatedAt - lmpUpdatedAt % 60000));
        lmpScreen.setInfo("Interval End " + lmpTarget + "  \u2022  Updated " + t + "  \u2022  auto every minute");
    }

    // ------------------------------------------------------------------ native LMP screen

    private static final String[] LMP_PATH = {"Market Result", "DIPC Output Displays", "DIPC LMPs"};

    private void openLmp() {
        lmpFlow = true;
        show(homeScreen());
        lmpBusy = true;
        lmpSilent = false;
        lmpScreen.showLoading("Opening DIPC LMPs...");
        navAttempt = 0;
        navDelay = 1500;
        js("__mpi.isLmpPage()", o -> {
            if (o != null && o.optBoolean("ok")) {
                ev("already on DIPC LMPs");
                lastPath = LMP_PATH;
                applyIntervalEnd(0, ++navToken);
            } else {
                goPath(LMP_PATH, true);
            }
        });
        h.removeCallbacks(lmpTicker);
        h.postDelayed(lmpTicker, msToNextMinute());
    }

    /** Shows the error with the filter-related events and a description of the page's filter controls. */
    private void lmpFail(String msg) {
        lmpBusy = false;
        if (lmpSilent && !lmpRows.isEmpty()) {
            lmpSilent = false;
            ev("auto refresh failed: " + msg);
            lmpScreen.setInfo("Update failed \u2014 showing data from "
                    + new java.text.SimpleDateFormat("h:mm a", Locale.US).format(new java.util.Date(lmpUpdatedAt))
                    + ". Retrying in 1 min.");
            return;
        }
        lmpSilent = false;
        StringBuilder ev = new StringBuilder();
        for (String line : evText().split("\n")) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("filter") || l.contains("funnel") || l.contains("dropdown") || l.contains("price") || l.contains("menu")
                    || l.contains("interval") || l.contains("dipc") || l.contains("refresh")) {
                ev.append(line).append('\n');
            }
        }
        js("__mpi.diag(" + JSONObject.quote(priceNode()) + ")", o -> {
            String page = o == null ? "(no page info)" : o.optString("text", "");
            lmpScreen.showError(msg, ev + "\n" + page);
        });
    }

    private void askNode(Runnable after) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(4), dp(24), 0);
        TextView sub = new TextView(this);
        sub.setText("Choose the price node to show in DIPC LMPs. You can also type another node.");
        sub.setTextColor(0xFF6B7685);
        sub.setTextSize(14);
        box.addView(sub);

        com.google.android.material.textfield.TextInputLayout til = new com.google.android.material.textfield.TextInputLayout(
                this, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint("Price node");
        til.setBoxStrokeColor(0xFF0F4271);
        til.setHintTextColor(android.content.res.ColorStateList.valueOf(0xFF0F4271));
        til.setEndIconMode(com.google.android.material.textfield.TextInputLayout.END_ICON_DROPDOWN_MENU);
        til.setEndIconTintList(android.content.res.ColorStateList.valueOf(0xFF0F4271));
        final com.google.android.material.textfield.MaterialAutoCompleteTextView in =
                new com.google.android.material.textfield.MaterialAutoCompleteTextView(til.getContext());
        final List<String> nodes = nodeList();
        android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, nodes) {
            @Override
            public android.widget.Filter getFilter() {
                // always show the whole list, not only matches of what is typed
                return new android.widget.Filter() {
                    protected FilterResults performFiltering(CharSequence c) {
                        FilterResults r = new FilterResults();
                        r.values = nodes;
                        r.count = nodes.size();
                        return r;
                    }

                    protected void publishResults(CharSequence c, FilterResults r) {
                        notifyDataSetChanged();
                    }
                };
            }

            @Override
            public View getView(int pos, View cv, android.view.ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                String n = getItem(pos);
                boolean cur = n != null && n.equals(priceNode());
                t.setText(n + (DEFAULT_NODE.equals(n) ? "   (default)" : ""));
                t.setTextColor(0xFF0F4271);
                t.setTypeface(cur ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
                t.setPadding(dp(16), dp(14), dp(16), dp(14));
                return t;
            }
        };
        in.setAdapter(ad);
        in.setText(priceNode(), false);
        in.setSingleLine(true);
        in.setThreshold(0);
        in.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        in.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.AllCaps()});
        in.setDropDownBackgroundDrawable(androidx.core.content.ContextCompat.getDrawable(this, R.drawable.bg_popup));
        in.setOnItemClickListener((parent, view, pos, id) -> in.setText(nodes.get(pos), false));
        in.setOnClickListener(v -> in.showDropDown());
        til.addView(in);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(14);
        box.addView(til, lp);

        androidx.appcompat.app.AlertDialog dlg = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Price node")
                .setIcon(tinted(R.drawable.ic_place, 0xFF0F4271))
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String v = in.getText() == null ? "" : in.getText().toString().trim().toUpperCase(Locale.ROOT);
                    if (v.isEmpty()) v = DEFAULT_NODE;
                    if (!java.util.Arrays.asList(BUILT_IN_NODES).contains(v)) {
                        List<String> custom = new ArrayList<>();
                        for (String n : prefs.getString("customNodes", "").split(",")) if (!n.trim().isEmpty()) custom.add(n.trim());
                        if (!custom.contains(v)) custom.add(v);
                        prefs.edit().putString("customNodes", android.text.TextUtils.join(",", custom)).apply();
                    }
                    prefs.edit().putString("priceNode", v).apply();
                    toast("Price node: " + priceNode());
                    if (after != null) after.run();
                })
                .setNeutralButton("Default", (d, w) -> {
                    prefs.edit().putString("priceNode", DEFAULT_NODE).apply();
                    toast("Price node: " + DEFAULT_NODE);
                    if (after != null) after.run();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dlg.setOnShowListener(d -> in.postDelayed(in::showDropDown, 250));
        dlg.show();
    }

    /** Next page of the site's grid, merged into the list. */
    private void loadOlder() {
        lmpScreen.setOlderBusy(true);
        final int before = lmpRows.size();
        final String firstOld = before == 0 ? "" : lmpRows.get(before - 1).time;
        js("__mpi.page(1)", o -> {
            if (o == null || !"ok".equals(o.optString("r"))) {
                lmpScreen.setOlderBusy(false);
                toast("No older page found");
                return;
            }
            pollOlder(0, firstOld);
        });
    }

    private void pollOlder(int tries, String firstOld) {
        h.postDelayed(() -> js("__mpi.grid(" + JSONObject.quote(pendingFilter != null ? pendingFilter : priceNode()) + ")", o -> {
            List<LmpScreen.Interval> more = parseLmp(o, priceNode());
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (LmpScreen.Interval it : lmpRows) seen.add(it.time);
            int added = 0;
            for (LmpScreen.Interval it : more) if (seen.add(it.time)) {
                lmpRows.add(it);
                added++;
            }
            if (added == 0 && tries < 8) {
                pollOlder(tries + 1, firstOld);
                return;
            }
            lmpScreen.setData(priceNode(), lmpRows, added > 0);
            if (added == 0) toast("No older intervals");
        }), 1000);
    }

    private static final java.util.regex.Pattern DT = java.util.regex.Pattern.compile("\\d{1,2}/\\d{1,2}/\\d{4}\\s+\\d{1,2}:\\d{2}");

    private static double num(String v) {
        if (v == null) return Double.NaN;
        String t = v.replace(",", "").replace("\u20B1", "").trim();
        if (t.startsWith("(") && t.endsWith(")")) t = "-" + t.substring(1, t.length() - 1);
        try {
            return Double.parseDouble(t);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    /** Turns the site's grid rows into intervals for one node, newest first. */
    private List<LmpScreen.Interval> parseLmp(JSONObject o, String node) {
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

        int tI = -1, nI = -1, fI = -1, rI = -1;
        for (int j = 0; j < width; j++) {
            String h = hd[j].toLowerCase(Locale.ROOT);
            if (tI < 0 && h.contains("interval")) tI = j;
            else if (nI < 0 && h.contains("node")) nI = j;
            else if (fI < 0 && h.contains("final")) fI = j;
            else if (rI < 0 && h.contains("rtd")) rI = j;
        }
        // fall back to looking at the values themselves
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

    // ------------------------------------------------------------------ site navigation

    private static final String DEFAULT_NODE = "14SRL_T1L1";
    private static final String[] BUILT_IN_NODES = {"14SRL_T1L1", "14TACSUR_L02"};

    /** Built-in nodes first (default on top), then any the user typed before. */
    private List<String> nodeList() {
        List<String> out = new ArrayList<>(java.util.Arrays.asList(BUILT_IN_NODES));
        for (String n : prefs.getString("customNodes", "").split(",")) {
            n = n.trim();
            if (!n.isEmpty() && !out.contains(n)) out.add(n);
        }
        return out;
    }
    private String pendingFilter = null;

    private String priceNode() {
        return prefs.getString("priceNode", DEFAULT_NODE);
    }

    private String[] lastPath;
    private int navDelay = 1500, navAttempt = 0;
    private int navToken = 0;

    /** Taps through the site's menus by label, e.g. Market Result > DIPC Output Displays > DIPC LMPs. */
    private void goPath(String[] path, boolean thenCards) {
        if (phase != Phase.READY) {
            toast("Sign in first");
            return;
        }
        lastPath = path;
        if (screen != Screen.LMP) {
            show(Screen.WEB);
            toast("Opening " + path[path.length - 1] + "...");
        }
        final int token = ++navToken;
        cur().evaluateJavascript(mpiJs, null);
        navStep(path, 0, 0, thenCards, token);
    }

    private void navStep(String[] path, int i, int tries, boolean thenCards, int token) {
        if (token != navToken) return;
        if (i >= path.length) {
            ev("opened " + path[path.length - 1]);
            if (thenCards) h.postDelayed(() -> verifyLmpPage(0, token), 2000);
            return;
        }
        js("__mpi.clickText(" + JSONObject.quote(path[i]) + ")", o -> {
            if (token != navToken) return;
            if (o != null && o.optBoolean("ok")) {
                ev("menu: " + path[i]);
                if (screen == Screen.LMP) lmpScreen.showLoading("Opening " + path[i] + "...");
                h.postDelayed(() -> navStep(path, i + 1, 0, thenCards, token), navDelay);
            } else if (tries < 25) {
                // the site's menus can take a while to build after sign-in
                h.postDelayed(() -> navStep(path, i, tries + 1, thenCards, token), 1000);
            } else {
                ev("menu item not found: " + path[i]);
                if (screen == Screen.LMP) {
                    lmpScreen.showError("Couldn't find \"" + path[i] + "\" on the MPI site.");
                    return;
                }
                toast("Couldn't find \"" + path[i] + "\" on the page. Use the menu \u22ee > Show site menu items and send me a screenshot.");
            }
        });
    }

    /**
     * Filters the DIPC LMP grid to the saved price node using the grid's funnel button,
     * then falls back to the page's Price Node dropdown + Apply, then to filtering the cards.
     */
    private void applyNodeFilter(int tries, int token) {
        if (token != navToken) return;
        final String node = priceNode();
        pendingFilter = node;
        if (screen == Screen.LMP && tries == 0 && !lmpSilent) lmpScreen.showLoading("Filtering to " + node + "...");
        cur().evaluateJavascript(mpiJs, null);
        js("__mpi.filterButtons()", list -> {
            if (token != navToken) return;
            JSONArray items = list == null ? null : list.optJSONArray("items");
            if ((items == null || items.length() == 0) && tries < 8) {
                h.postDelayed(() -> applyNodeFilter(tries + 1, token), 1000);
                return;
            }
            js("__mpi.inlineOpen()", open -> {
                if (token != navToken) return;
                if (open != null && open.optBoolean("ok")) {
                    fillFunnel(node, 0, token); // filter row already showing; clicking would close it
                    return;
                }
                ev("grid filter buttons: " + (items == null ? "none" : items.toString()));
                js("__mpi.clickFunnel()", o -> {
                    if (token != navToken) return;
                    ev("funnel: " + (o == null ? "error" : o.toString()));
                    h.postDelayed(() -> fillFunnel(node, 0, token), 900);
                });
            });
        });
    }

    private void fillFunnel(String node, int tries, int token) {
        if (token != navToken) return;
        js("__mpi.fillColumnFilter(\"Price Node\"," + JSONObject.quote(node) + ")", o -> {
            if (token != navToken) return;
            if (o != null && o.optBoolean("ok")) {
                ev("price node filter set to " + node + " via " + o.optString("how")
                        + (o.optString("pressed").isEmpty() ? "" : " (" + o.optString("pressed") + ")"));
                h.postDelayed(() -> waitForGrid(0, token), 2000);
            } else if (tries < 3) {
                h.postDelayed(() -> fillFunnel(node, tries + 1, token), 800);
            } else {
                ev("funnel filter box not found - trying the Price Node dropdown");
                js("__mpi.selectAndApply(\"Price Node\"," + JSONObject.quote(node) + ")", r -> {
                    ev("dropdown: " + (r == null ? "error" : r.toString()));
                    h.postDelayed(() -> waitForGrid(0, token), 2000);
                });
            }
        });
    }

    /** After opening a data page, wait for its grid to fill and then show it as cards. */
    private void waitForGrid(int tries, int token) {
        if (token != navToken) return;
        cur().evaluateJavascript(mpiJs, null);
        js("__mpi.grid(" + JSONObject.quote(pendingFilter != null ? pendingFilter : priceNode()) + ")", o -> {
            if (token != navToken) return;
            JSONArray rows = o == null ? null : o.optJSONArray("rows");
            boolean hasNode = pendingFilter == null;
            for (int i = 0; !hasNode && rows != null && i < rows.length(); i++) {
                if (rows.optJSONArray(i) != null
                        && rows.optJSONArray(i).toString().toLowerCase(Locale.ROOT).contains(pendingFilter.toLowerCase(Locale.ROOT))) {
                    hasNode = true;
                }
            }
            if (rows != null && rows.length() > 0 && (hasNode || tries >= 12)) {
                if (!hasNode) ev("filtered rows for " + pendingFilter + " not visible yet");
                if (lmpFlow) {
                    String node = pendingFilter == null ? priceNode() : pendingFilter;
                    pendingFilter = null;
                    List<LmpScreen.Interval> fresh = parseLmp(o, node);
                    if (fresh.isEmpty()) {
                        lmpFail("No LMP rows for " + node + " were found on the page. The Price Node filter didn't apply.");
                    } else {
                        lmpRows.clear();
                        lmpRows.addAll(fresh);
                        lmpScreen.setData(node, lmpRows, false);
                        lmpBusy = false;
                        lmpSilent = false;
                        lmpUpdatedAt = System.currentTimeMillis();
                        lmpInfo();
                        PriceAlerts.check(this, node, lmpRows);
                        if (MonitorService.instance != null && PriceAlerts.anyOn(this)) {
                            LmpScreen.Interval last = lmpRows.get(0);
                            MonitorService.instance.updateStatus(PriceAlerts.summary(this, node)
                                    + "  \u2022  " + last.time.substring(Math.max(0, last.time.lastIndexOf(' ') + 1))
                                    + " Final \u20B1" + PriceAlerts.fmt(last.fin));
                        }
                    }
                } else {
                    openCards();
                }
            } else if (tries < 20) {
                h.postDelayed(() -> waitForGrid(tries + 1, token), 1000);
            } else if (lmpFlow) {
                lmpFail("The LMP page opened but its data didn't load.");
            } else {
                toast("The page opened, but no data table showed up yet. Tap the cards icon once it loads.");
            }
        });
    }

    private void show(Screen s) {
        screen = s;
        cardsPanel.setVisibility(s == Screen.CARDS ? View.VISIBLE : View.GONE);
        if (s == Screen.CARDS) cardsPanel.bringToFront();
        lmpScreen.setVisibility(s == Screen.LMP ? View.VISIBLE : View.GONE);
        if (s == Screen.LMP) lmpScreen.bringToFront();
        toolbar.setNavigationIcon(s == Screen.LMP ? null : tinted(R.drawable.ic_arrow_back, Color.WHITE));
        if (getSupportActionBar() != null && s == Screen.LMP) {
            getSupportActionBar().setTitle("DIPC LMPs");
            getSupportActionBar().setSubtitle(priceNode());
        } else if (getSupportActionBar() != null) {
            if (s == Screen.WEB) {
                getSupportActionBar().setTitle(pageTitle.isEmpty() ? "MPI UIP" : pageTitle);
                getSupportActionBar().setSubtitle("Website view");
            } else {
                getSupportActionBar().setTitle(pageTitle.isEmpty() ? "MPI UIP" : pageTitle);
                getSupportActionBar().setSubtitle("Card view");
            }
        }
        invalidateOptionsMenu();
    }

    // ------------------------------------------------------------------ card view

    private static class Row {
        String title = "";
        final List<String[]> kv = new ArrayList<>();
        String hay = "";
    }

    private class CardAdapter extends RecyclerView.Adapter<CardAdapter.VH> {
        List<Row> all = new ArrayList<>();
        List<Row> shown = new ArrayList<>();

        void set(List<Row> r) {
            all = r;
            filter(cardSearch == null || cardSearch.getText() == null ? "" : cardSearch.getText().toString());
        }

        void filter(String q) {
            String s = q.toLowerCase(Locale.ROOT).trim();
            shown = new ArrayList<>();
            for (Row r : all) if (s.isEmpty() || r.hay.contains(s)) shown.add(r);
            notifyDataSetChanged();
        }

        class VH extends RecyclerView.ViewHolder {
            final TextView title;
            final LinearLayout body;

            VH(View v, TextView t, LinearLayout b) {
                super(v);
                title = t;
                body = b;
            }
        }

        @Override
        public VH onCreateViewHolder(ViewGroup p, int type) {
            LinearLayout c = new LinearLayout(MainActivity.this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setPadding(dp(16), dp(14), dp(16), dp(14));
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.WHITE);
            g.setCornerRadius(dp(14));
            g.setStroke(dp(1), 0xFFE0E0E0);
            c.setBackground(g);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(-1, -2);
            lp.setMargins(dp(12), dp(6), dp(12), dp(6));
            c.setLayoutParams(lp);

            TextView t = new TextView(MainActivity.this);
            t.setTextSize(15);
            t.setTextColor(BLUE);
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
            c.addView(t);

            LinearLayout b = new LinearLayout(MainActivity.this);
            b.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.setMargins(0, dp(8), 0, 0);
            c.addView(b, bl);
            return new VH(c, t, b);
        }

        @Override
        public void onBindViewHolder(VH vh, int pos) {
            Row r = shown.get(pos);
            vh.title.setText(r.title);
            vh.body.removeAllViews();
            for (String[] kv : r.kv) {
                LinearLayout line = new LinearLayout(MainActivity.this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, dp(3), 0, dp(3));
                TextView k = new TextView(MainActivity.this);
                k.setText(kv[0]);
                k.setTextSize(12);
                k.setTextColor(0xFF757575);
                line.addView(k, new LinearLayout.LayoutParams(0, -2, 0.42f));
                TextView v = new TextView(MainActivity.this);
                v.setText(kv[1]);
                v.setTextSize(13);
                v.setTextColor(0xFF212121);
                line.addView(v, new LinearLayout.LayoutParams(0, -2, 0.58f));
                vh.body.addView(line);
            }
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }
    }

    private void setupCards() {
        cardList.setLayoutManager(new LinearLayoutManager(this));
        cardList.setAdapter(cardAdapter);
        cardSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                cardAdapter.filter(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        MaterialButton prev = findViewById(R.id.btnPrev);
        MaterialButton next = findViewById(R.id.btnNext);
        prev.setOnClickListener(v -> changePage(-1));
        next.setOnClickListener(v -> changePage(1));
    }

    private void changePage(int dir) {
        js("__mpi.page(" + dir + ")", o -> {
            if (o == null || !"ok".equals(o.optString("r"))) {
                toast(dir > 0 ? "No next page found" : "No previous page found");
                return;
            }
            h.postDelayed(this::openCards, 1500);
        });
    }

    private void openCards() {
        cur().evaluateJavascript(mpiJs, null);
        js("__mpi.grid(" + JSONObject.quote(pendingFilter != null ? pendingFilter : priceNode()) + ")", o -> {
            JSONArray rows = o == null ? null : o.optJSONArray("rows");
            if (o == null || !o.optBoolean("ok") || rows == null || rows.length() == 0) {
                toast("No table found on this page");
                return;
            }
            JSONArray heads = o.optJSONArray("heads");
            int maxCells = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONArray c = rows.optJSONArray(i);
                if (c != null) maxCells = Math.max(maxCells, c.length());
            }
            if (heads == null || heads.length() == 0) {
                heads = new JSONArray();
                for (int i = 0; i < maxCells; i++) heads.put("Column " + (i + 1));
            }
            int hn = heads.length();
            List<Row> list = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONArray cells = rows.optJSONArray(i);
                if (cells == null) continue;
                int off = Math.max(0, cells.length() - hn);
                Row r = new Row();
                StringBuilder hay = new StringBuilder();
                for (int j = 0; j < hn; j++) {
                    int idx = j + off;
                    if (idx >= cells.length()) break;
                    String hd = heads.optString(j, "").trim();
                    String val = cells.optString(idx, "").trim();
                    if (hd.isEmpty() || val.isEmpty()) continue;
                    hay.append(val).append(' ');
                    if (r.title.isEmpty()) r.title = val;
                    else r.kv.add(new String[]{hd, val});
                }
                if (r.title.isEmpty()) continue;
                r.hay = hay.toString().toLowerCase(Locale.ROOT);
                list.add(r);
            }
            if (list.isEmpty()) {
                toast("This table has no readable columns");
                return;
            }
            if (pendingFilter != null && cardSearch != null) {
                cardSearch.setText(pendingFilter);
                pendingFilter = null;
            }
            cardAdapter.set(list);
            String total = o.optString("total", "");
            cardInfo.setText(list.size() + " rows on this page"
                    + (total.isEmpty() ? "" : "  •  " + total + " total"));
            show(Screen.CARDS);
        });
    }
}
