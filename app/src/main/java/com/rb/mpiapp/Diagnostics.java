package com.rb.mpiapp;

import android.app.Activity;
import android.net.Uri;
import android.webkit.WebView;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** "Test connection": what happens when this phone reaches the site, plus the page content. */
final class Diagnostics {

    private Diagnostics() {
    }

    static void run(Activity a, SiteWeb site, String events) {
        Toast.makeText(a, "Testing connection...", Toast.LENGTH_SHORT).show();
        WebView cur = site.cur();
        final String webInfo = "App page: " + (cur.getUrl() == null ? "(nothing loaded)" : cur.getUrl())
                + "\nWindows open: " + site.windowCount()
                + "\nProgress: " + cur.getProgress() + "%"
                + (site.loadError.isEmpty() ? "" : "\n" + site.loadError);
        new Thread(() -> {
            String msg = TrustHelper.describe(Uri.parse(SignInFlow.BASE).getHost()) + "\n" + webInfo
                    + "\n\nEvents:\n" + events;
            a.runOnUiThread(() -> {
                final String dump = "(function(){try{var d=document;var o=[];"
                        + "o.push('title: '+d.title);o.push('url: '+location.href);o.push('window.name: '+window.name);"
                        + "o.push('opener: '+(window.opener?'yes':'no'));"
                        + "o.push('inputs: '+d.querySelectorAll('input').length+' forms: '+d.forms.length+' iframes: '+d.querySelectorAll('iframe,frame').length);"
                        + "var t=(d.body?d.body.innerText:'').replace(/\\s+/g,' ').trim();o.push('text('+t.length+'): '+t.substring(0,500));"
                        + "var h=(d.documentElement?d.documentElement.outerHTML:'').replace(/\\s+/g,' ');o.push('html('+h.length+'): '+h.substring(0,900));"
                        + "return o.join('\\n');}catch(e){return 'dump error '+e;}})()";
                site.cur().evaluateJavascript(dump, raw -> {
                    String pg;
                    try {
                        pg = (String) new org.json.JSONTokener(raw).nextValue();
                    } catch (Exception e) {
                        pg = String.valueOf(raw);
                    }
                    new MaterialAlertDialogBuilder(a)
                            .setTitle("Connection test")
                            .setMessage(msg + "\n\nPage content:\n" + pg)
                            .setPositiveButton("OK", null)
                            .show();
                });
            });
        }).start();
    }
}
