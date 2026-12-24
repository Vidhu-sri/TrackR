package com.trackr.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The user's Sarvam API key, encrypted with an AES key that never leaves the Android Keystore.
 * Only the ciphertext is in app storage (and app backup is off). The key is never logged.
 */
public final class SecretStore {
    private static final String ALIAS = "trackr_sarvam_key";
    private static final String PREFS = "trackr_secret";
    private static volatile String cached;

    private SecretStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey aes() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    public static synchronized void save(Context c, String key) throws Exception {
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.ENCRYPT_MODE, aes());
        byte[] enc = ci.doFinal(key.getBytes(StandardCharsets.UTF_8));
        prefs(c).edit()
                .putString("iv", Base64.encodeToString(ci.getIV(), Base64.NO_WRAP))
                .putString("key", Base64.encodeToString(enc, Base64.NO_WRAP))
                .apply();
        cached = key;
    }

    public static synchronized String get(Context c) {
        if (cached != null) return cached;
        String iv = prefs(c).getString("iv", null), enc = prefs(c).getString("key", null);
        if (iv == null || enc == null) return null;
        try {
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.DECRYPT_MODE, aes(), new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            cached = new String(ci.doFinal(Base64.decode(enc, Base64.NO_WRAP)), StandardCharsets.UTF_8);
            return cached;
        } catch (Exception e) {
            Log.w(Sync.TAG, "saved key unreadable: " + e.getClass().getSimpleName());
            return null;
        }
    }

    public static synchronized void clear(Context c) {
        prefs(c).edit().clear().apply();
        cached = null;
    }
}
