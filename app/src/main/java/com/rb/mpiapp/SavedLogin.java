package com.rb.mpiapp;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * "Remember password": the MPI password kept encrypted with a key that lives in this phone's
 * Android Keystore (it can't be copied off the device). Used to sign back in automatically.
 */
final class SavedLogin {

    private static final String KEY = "mpi_saved_login";
    private static final String PREFS = "login";

    private SavedLogin() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean on(Context c) {
        return prefs(c).contains("pass");
    }

    static void save(Context c, String pass) {
        try {
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.ENCRYPT_MODE, key());
            byte[] enc = ci.doFinal(pass.getBytes(StandardCharsets.UTF_8));
            prefs(c).edit()
                    .putString("iv", Base64.encodeToString(ci.getIV(), Base64.NO_WRAP))
                    .putString("pass", Base64.encodeToString(enc, Base64.NO_WRAP))
                    .apply();
        } catch (Exception e) {
            clear(c); // never keep a half-written password
        }
    }

    /** The saved password, or null when none is saved (or it can't be decrypted any more). */
    static String load(Context c) {
        SharedPreferences sp = prefs(c);
        String iv = sp.getString("iv", null), pass = sp.getString("pass", null);
        if (iv == null || pass == null) return null;
        try {
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(ci.doFinal(Base64.decode(pass, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            clear(c);
            return null;
        }
    }

    static void clear(Context c) {
        prefs(c).edit().clear().apply();
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY)) return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }
}
