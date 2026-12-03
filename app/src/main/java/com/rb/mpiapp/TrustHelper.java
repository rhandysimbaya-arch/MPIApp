package com.rb.mpiapp;

import android.net.http.SslCertificate;
import android.os.Build;
import android.os.Bundle;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/** Helps with sites whose server does not send its full certificate chain. */
final class TrustHelper {

    private TrustHelper() {
    }

    static X509Certificate fromSsl(SslCertificate c) {
        try {
            if (Build.VERSION.SDK_INT >= 29) return c.getX509Certificate();
            Bundle b = SslCertificate.saveState(c);
            byte[] der = b.getByteArray("x509-certificate");
            if (der == null) return null;
            return (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(der));
        } catch (Exception e) {
            return null;
        }
    }

    private static X509TrustManager systemTm() throws Exception {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init((KeyStore) null);
        for (TrustManager t : tmf.getTrustManagers()) {
            if (t instanceof X509TrustManager) return (X509TrustManager) t;
        }
        throw new IllegalStateException("No trust manager");
    }

    /** True if the phone trusts the chain once any missing issuer certificates are downloaded. */
    static boolean verifyWithAia(X509Certificate leaf) {
        try {
            List<X509Certificate> chain = new ArrayList<>();
            chain.add(leaf);
            X509Certificate cur = leaf;
            for (int i = 0; i < 3; i++) {
                X509Certificate issuer = fetchIssuer(cur);
                if (issuer == null) break;
                chain.add(issuer);
                cur = issuer;
            }
            systemTm().checkServerTrusted(chain.toArray(new X509Certificate[0]),
                    leaf.getPublicKey().getAlgorithm());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static List<String> aiaUrls(X509Certificate cert) {
        List<String> urls = new ArrayList<>();
        byte[] ext = cert.getExtensionValue("1.3.6.1.5.5.7.1.1");
        if (ext == null) return urls;
        try {
            for (int i = 0; i + 2 < ext.length; i++) {
                if ((ext[i] & 0xff) != 0x86) continue;
                int len = ext[i + 1] & 0xff;
                int start = i + 2;
                if (len == 0x81) {
                    len = ext[i + 2] & 0xff;
                    start = i + 3;
                }
                if (len < 8 || start + len > ext.length) continue;
                String u = new String(ext, start, len, "ISO-8859-1");
                if (u.startsWith("http") && !u.toLowerCase().contains("ocsp")) urls.add(u);
            }
        } catch (Exception ignored) {
        }
        return urls;
    }

    private static X509Certificate fetchIssuer(X509Certificate cert) {
        for (String u : aiaUrls(cert)) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream();
                     ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[4096];
                    int r;
                    int total = 0;
                    while ((r = in.read(buf)) > 0 && total < 200000) {
                        bo.write(buf, 0, r);
                        total += r;
                    }
                    X509Certificate got = (X509Certificate) CertificateFactory.getInstance("X.509")
                            .generateCertificate(new ByteArrayInputStream(bo.toByteArray()));
                    if (cert.getIssuerX500Principal().equals(got.getSubjectX500Principal())) return got;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String shortName(String s) {
        return s.length() > 90 ? s.substring(0, 90) + "..." : s;
    }

    /** Connects to the host, records the certificates it sends, and explains what is wrong. */
    static String describe(String host) {
        StringBuilder sb = new StringBuilder();
        final X509Certificate[][] got = new X509Certificate[1][];
        try {
            TrustManager[] capture = {new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] c, String a) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] c, String a) {
                    got[0] = c;
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, capture, null);
            Socket plain = new Socket();
            plain.connect(new InetSocketAddress(host, 443), 15000);
            plain.setSoTimeout(15000);
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket(plain, host, 443, true);
            s.startHandshake();
            s.close();
        } catch (Exception e) {
            sb.append("Connection: ").append(e.getClass().getSimpleName()).append(": ")
                    .append(e.getMessage()).append("\n");
        }
        X509Certificate[] chain = got[0];
        if (chain == null) {
            sb.append("The server's certificates could not be read.\n");
            return sb.toString();
        }
        sb.append("The server sent ").append(chain.length)
                .append(chain.length == 1 ? " certificate" : " certificates").append(":\n");
        for (X509Certificate c : chain) {
            sb.append("- ").append(shortName(c.getSubjectX500Principal().getName()))
                    .append("\n  issued by ").append(shortName(c.getIssuerX500Principal().getName()))
                    .append("\n  expires ").append(new Date(c.getNotAfter().getTime())).append("\n");
        }
        boolean trusted;
        try {
            systemTm().checkServerTrusted(chain, chain[0].getPublicKey().getAlgorithm());
            trusted = true;
        } catch (Exception e) {
            trusted = false;
        }
        sb.append("\nPhone trusts the chain as sent: ").append(trusted ? "YES" : "NO").append("\n");
        if (!trusted) {
            boolean fixed = verifyWithAia(chain[0]);
            sb.append("Trusted after downloading the missing issuer: ").append(fixed ? "YES" : "NO").append("\n");
        }
        return sb.toString();
    }
}
