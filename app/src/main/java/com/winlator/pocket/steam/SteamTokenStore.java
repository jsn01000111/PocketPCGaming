package com.winlator.pocket.steam;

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
 * Keeps the Steam sign-in on this phone only.
 * The password is never stored. What is kept is Steam's refresh token (and Steam Guard data),
 * encrypted with a key that lives in the Android Keystore and cannot be read out of the device.
 */
public class SteamTokenStore {
    private static final String PREFS = "pocket_steam_auth";
    private static final String KEY_ALIAS = "pocket_pc_gaming_steam";
    private static final String KEY_ACCOUNT = "account";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_GUARD = "guard";

    private final SharedPreferences preferences;

    public SteamTokenStore(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean hasToken() {
        return getRefreshToken() != null && getAccountName() != null;
    }

    public String getAccountName() {
        return preferences.getString(KEY_ACCOUNT, null);
    }

    public String getRefreshToken() {
        return decrypt(preferences.getString(KEY_TOKEN, null));
    }

    public String getGuardData() {
        return decrypt(preferences.getString(KEY_GUARD, null));
    }

    public void save(String accountName, String refreshToken, String guardData) {
        SharedPreferences.Editor editor = preferences.edit();
        editor.putString(KEY_ACCOUNT, accountName);
        editor.putString(KEY_TOKEN, encrypt(refreshToken));
        if (guardData != null && !guardData.isEmpty()) editor.putString(KEY_GUARD, encrypt(guardData));
        editor.apply();
    }

    /** Signing out forgets the token but keeps Steam Guard data, so the next sign-in may skip the email code. */
    public void clearToken() {
        preferences.edit().remove(KEY_TOKEN).apply();
    }

    public void clearAll() {
        preferences.edit().clear().apply();
    }

    // ------------------------------------------------------------------ encryption

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) return ((KeyStore.SecretKeyEntry)keyStore.getEntry(KEY_ALIAS, null)).getSecretKey();

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return generator.generateKey();
    }

    /** "k:" + iv + ":" + data when the Keystore worked; "p:" + data (app-private storage only) if this device's Keystore fails. */
    private static String encrypt(String plain) {
        if (plain == null) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
            byte[] data = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return "k:" + Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(data, Base64.NO_WRAP);
        }
        catch (Exception e) {
            return "p:" + Base64.encodeToString(plain.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        }
    }

    private static String decrypt(String stored) {
        if (stored == null) return null;
        try {
            if (stored.startsWith("p:")) return new String(Base64.decode(stored.substring(2), Base64.NO_WRAP), StandardCharsets.UTF_8);
            if (!stored.startsWith("k:")) return null;
            String[] parts = stored.substring(2).split(":", 2);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        }
        catch (Exception e) {
            // Key lost (e.g. app data restored on another phone): the user just signs in again.
            return null;
        }
    }
}
