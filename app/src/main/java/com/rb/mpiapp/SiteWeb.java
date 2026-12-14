package com.rb.mpiapp;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Environment;
import android.os.Handler;
import android.os.Message;
import android.security.KeyChain;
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
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/**
 * The MPI website itself: the main view, the pop-up windows the site opens (its main page opens
 * in a new window, as on desktop), the security-certificate warning, the device digital
 * certificate, and downloads. The screen is told about page events through {@link Host}.
 */
final class SiteWeb {

    interface Host {
        void log(String msg);

        void toast(String msg);

        /** The page script (mpi.js) to load into every page. */
        String pageScript();

        void onLoading(boolean loading, int progress);

        /** A page in the window the user is on finished loading. */
        void onPageFinished(WebView v);

        /** A pop-up window opened or closed. */
        void onWindowsChanged(boolean opened);

        void onTitle(String title);

        boolean openFileChooser(Intent i, ValueCallback<Uri[]> cb);

        /** The user finished with the certificate picker (so timers can restart). */
        void onCertificateChosen();
    }

    private final Activity act;
    private final Host host;
    private final Handler h;
    private final SharedPreferences prefs;
    private final WebView main;
    private final FrameLayout container;
    private final List<WebView> popups = new ArrayList<>();
    private long lastPopupAt = 0;
    private int popupBurst = 0;
    private boolean restarting = false;

    /** Why the last page failed to load, in plain words ("" when fine). */
    String loadError = "";
    /** The user accepted the security warning for this session. */
    boolean sslAllowed = false;
    boolean sslDialogOpen = false;
    boolean sslChecking = false;
    boolean certPicking = false;
    /** The page in the current window has started showing content. */
    boolean committed = false;
    String pageTitle = "";

    /** Backup sign-in address, used only while the original (SignInFlow.BASE) can't be reached. */
    static final String FALLBACK = "https://mpiuib.iemop.ph/mpi/logon.do";
    private Runnable logonGuard;

    private static boolean isPrimaryLogon(String url) {
        if (url == null) return false;
        Uri u = Uri.parse(url);
        return u.getHost() != null && u.getHost().equals(Uri.parse(SignInFlow.BASE).getHost())
                && u.getPath() != null && u.getPath().contains("/mpi/logon.do");
    }

    /** The original sign-in page failed: open the backup one. The original is tried first again next time. */
    private void tryFallback(WebView v, String url, String why) {
        if (v != main || !isPrimaryLogon(url)) return;
        host.log("original site not accessible (" + why + ") - opening " + FALLBACK);
        h.post(() -> main.loadUrl(FALLBACK));
    }

    SiteWeb(Activity act, Host host, Handler h, SharedPreferences prefs, WebView main, FrameLayout container) {
        this.act = act;
        this.host = host;
        this.h = h;
        this.prefs = prefs;
        this.main = main;
        this.container = container;
        configure(main);
    }

    WebView main() {
        return main;
    }

    /** The window the user is looking at: the newest pop-up, or the main view. */
    // The website may only take the keyboard in Website view: otherwise the app's own work on the
    // page (setting the Interval End, the Price Node filter) focused its boxes and the keyboard popped up.
    private boolean typing = false;

    void allowTyping(boolean on) {
        typing = on;
        applyTyping(main);
        for (WebView w : popups) applyTyping(w);
        if (!on) {
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(main.getWindowToken(), 0);
        }
    }

    private void applyTyping(WebView w) {
        w.setFocusable(typing);
        w.setFocusableInTouchMode(typing);
        if (!typing) w.clearFocus();
    }

    WebView cur() {
        return popups.isEmpty() ? main : popups.get(popups.size() - 1);
    }

    boolean hasPopups() {
        return !popups.isEmpty();
    }

    int windowCount() {
        return 1 + popups.size();
    }

    void closePopup(WebView w) {
        if (w != main && popups.remove(w)) {
            host.log("window closed");
            container.removeView(w);
            w.destroy();
            host.onWindowsChanged(false);
        }
    }

    void closeAllPopups() {
        while (!popups.isEmpty()) closePopup(popups.get(popups.size() - 1));
    }

    void destroy() {
        for (WebView w : popups) w.destroy();
        popups.clear();
        main.destroy();
    }

    // ------------------------------------------------------------------ setup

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
            // Android can stop the website's renderer (often to free memory in the background).
            // Unhandled, that closes the whole app; instead start the screen over (it signs in again).
            @Override
            public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                host.log("website stopped (" + (d.didCrash() ? "crashed" : "closed by Android to free memory") + ") - restarting");
                if (!restarting) {
                    restarting = true;
                    h.post(act::recreate);
                }
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                host.log("nav " + u);
                String hostName = u.getHost();
                String scheme = u.getScheme();
                if (hostName != null && !hostName.endsWith("iemop.ph")
                        && ("http".equals(scheme) || "https".equals(scheme))) {
                    try {
                        act.startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap f) {
                host.log((v == main ? "page started " : "popup page started ") + url);
                if (v == cur()) committed = false;
                loadError = "";
                if (v == main && isPrimaryLogon(url)) { // no answer within 20 s counts as not accessible
                    h.removeCallbacks(logonGuard);
                    logonGuard = () -> { if (isPrimaryLogon(main.getUrl()) && main.getProgress() < 100) tryFallback(main, main.getUrl(), "no answer in 20 s"); };
                    h.postDelayed(logonGuard, 20000);
                }
                host.onLoading(true, v.getProgress());
            }

            @Override
            public void onPageCommitVisible(WebView v, String url) {
                host.log("visible " + url);
                v.evaluateJavascript(host.pageScript(), null);
                if (v == cur()) committed = true;
                if (v == main && logonGuard != null) h.removeCallbacks(logonGuard);
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                host.log("error " + e.getErrorCode() + " " + e.getDescription() + " main=" + r.isForMainFrame() + " " + r.getUrl());
                if (r.isForMainFrame()) loadError = "Can't load the site (" + e.getDescription() + ").";
                if (r.isForMainFrame()) tryFallback(v, r.getUrl().toString(), String.valueOf(e.getDescription()));
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
                host.log("http " + e.getStatusCode() + " main=" + r.isForMainFrame());
                if (r.isForMainFrame() && e.getStatusCode() >= 400) {
                    loadError = "The server replied with HTTP " + e.getStatusCode() + ".";
                    if (e.getStatusCode() >= 500) tryFallback(v, r.getUrl().toString(), "HTTP " + e.getStatusCode());
                }
            }

            @Override
            public void onReceivedSslError(WebView v, SslErrorHandler handler, SslError err) {
                handleSslError(web, handler, err);
            }

            @Override
            public void onReceivedClientCertRequest(WebView v, ClientCertRequest req) {
                handleCertRequest(req);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                host.log("page finished " + url);
                v.setTag(0);
                host.onLoading(false, 100);
                v.evaluateJavascript(host.pageScript(), null);
                CookieManager.getInstance().flush();
                host.onPageFinished(v);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                if (v == cur()) host.onLoading(p < 100, p);
            }

            // The site opens its main page in a separate window (as on desktop). Give it its own
            // view on top of this one so the site's own window checks keep working.
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                long now = System.currentTimeMillis();
                popupBurst = (now - lastPopupAt < 2500) ? popupBurst + 1 : 0;
                lastPopupAt = now;
                host.log("window.open requested (" + popupBurst + ")");
                if (popupBurst > 4) return false;
                WebView pop = new WebView(act);
                configure(pop);
                container.addView(pop, new FrameLayout.LayoutParams(-1, -1));
                popups.add(pop);
                applyTyping(pop);
                WebView.WebViewTransport t = (WebView.WebViewTransport) resultMsg.obj;
                t.setWebView(pop);
                resultMsg.sendToTarget();
                host.onWindowsChanged(true);
                return true;
            }

            @Override
            public void onCloseWindow(WebView w) {
                closePopup(w);
            }

            @Override
            public void onReceivedTitle(WebView v, String t) {
                if (v != cur()) return;
                pageTitle = t == null ? "" : t;
                host.onTitle(pageTitle);
            }

            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                return host.openFileChooser(p.createIntent(), cb);
            }
        });

        web.setDownloadListener((url, ua, cd, mime, len) -> download(url, ua, cd, mime));
    }

    // ------------------------------------------------------------------ security certificate

    /** The phone doesn't fully trust the site's security certificate. Ask before going on. */
    private void handleSslError(WebView web, SslErrorHandler handler, SslError err) {
        String hostName = Uri.parse(err.getUrl()).getHost();
        host.log("SSL error primary=" + err.getPrimaryError() + " untrusted=" + err.hasError(SslError.SSL_UNTRUSTED)
                + " idmismatch=" + err.hasError(SslError.SSL_IDMISMATCH)
                + " expired=" + err.hasError(SslError.SSL_EXPIRED) + " allowed=" + sslAllowed);
        boolean ours = hostName != null && hostName.endsWith("iemop.ph");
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
                act.runOnUiThread(() -> {
                    sslChecking = false;
                    if (ok) {
                        sslAllowed = true;
                        handler.proceed();
                        h.postDelayed(web::reload, 400);
                    } else {
                        askSslContinue(handler, hostName, whyF);
                    }
                });
            }).start();
            return;
        }
        if (sslChecking) {
            handler.cancel();
            return;
        }
        askSslContinue(handler, hostName, why);
    }

    private void askSslContinue(final SslErrorHandler handler, String hostName, String why) {
        if (sslDialogOpen) {
            handler.cancel();
            return;
        }
        sslDialogOpen = true;
        host.log("showing security warning");
        new MaterialAlertDialogBuilder(act)
                .setTitle("Security warning")
                .setMessage(hostName + " can't be verified: " + why
                        + ".\n\nOnly continue if you are on a trusted network and this is your organization's site.")
                .setCancelable(false)
                .setPositiveButton("Continue", (d, w) -> {
                    host.log("user tapped Continue on security warning");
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

    // ------------------------------------------------------------------ device digital certificate

    /** The site asks for the digital certificate installed on this phone. */
    private void handleCertRequest(ClientCertRequest req) {
        String saved = prefs.getString("certAlias", null);
        host.log("client certificate requested by " + req.getHost() + " (saved=" + (saved != null) + ")");
        if (saved != null) {
            useCert(req, saved);
            return;
        }
        certPicking = true;
        KeyChain.choosePrivateKeyAlias(act, alias -> {
            certPicking = false;
            h.post(host::onCertificateChosen);
            host.log("certificate chosen: " + (alias == null ? "none" : "yes"));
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

    private void useCert(final ClientCertRequest req, final String alias) {
        new Thread(() -> {
            try {
                PrivateKey key = KeyChain.getPrivateKey(act, alias);
                X509Certificate[] chain = KeyChain.getCertificateChain(act, alias);
                host.log("certificate key=" + (key != null) + " chain=" + (chain == null ? 0 : chain.length));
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

    // ------------------------------------------------------------------ downloads

    private void download(String url, String ua, String cd, String mime) {
        if (url.startsWith("blob:")) {
            host.toast("This file can only be saved from the website view.");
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
            DownloadManager dm = (DownloadManager) act.getSystemService(Activity.DOWNLOAD_SERVICE);
            dm.enqueue(rq);
            host.toast("Downloading " + fn);
        } catch (Exception e) {
            host.toast("Download failed");
        }
    }
}
