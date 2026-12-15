package com.buddyapps.diario;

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
 * Stores app settings in SharedPreferences and encrypts secrets (passwords & OAuth tokens)
 * with an AES-256-GCM key held in AndroidKeyStore.
 */
public class SettingsRepository {

    public static final String PROVIDER_WEBDAV = "webdav";
    public static final String PROVIDER_GDRIVE = "gdrive";

    public static final String DRIVE_AUTH_ACCOUNT_MANAGER = "account_manager";
    public static final String DRIVE_AUTH_OAUTH_PKCE = "oauth_pkce";
    public static final String DRIVE_AUTH_MANUAL_TOKEN = "manual_token";

    private static final String PREFS_NAME = "diario_markdown_prefs";
    private static final String KEY_ALIAS = "diario_markdown_aes_key_v1";
    private static final String ENC_PREFIX = "enc_v1:";

    private static final String K_PROVIDER = "provider";
    private static final String K_BASE_FOLDER = "base_folder";

    private static final String K_WEBDAV_URL = "webdav_url";
    private static final String K_WEBDAV_USER = "webdav_user";
    private static final String K_WEBDAV_PASS = "webdav_pass";

    private static final String K_GDRIVE_AUTH_MODE = "gdrive_auth_mode";
    private static final String K_GDRIVE_CLIENT_ID = "gdrive_client_id";
    private static final String K_GDRIVE_CLIENT_SECRET = "gdrive_client_secret";
    private static final String K_GDRIVE_ACCESS_TOKEN = "gdrive_access_token";
    private static final String K_GDRIVE_REFRESH_TOKEN = "gdrive_refresh_token";
    private static final String K_GDRIVE_TOKEN_EXPIRY = "gdrive_token_expiry";
    private static final String K_GDRIVE_ACCOUNT_EMAIL = "gdrive_account_email";
    private static final String K_GDRIVE_ACCOUNT_NAME = "gdrive_account_name";

    private final Context appContext;
    private final SharedPreferences prefs;

    public SettingsRepository(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = this.appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public Context getAppContext() {
        return appContext;
    }

    public String getDriveAuthMode() {
        return prefs.getString(K_GDRIVE_AUTH_MODE, DRIVE_AUTH_ACCOUNT_MANAGER);
    }

    public void setDriveAuthMode(String mode) {
        prefs.edit().putString(K_GDRIVE_AUTH_MODE, mode).apply();
    }

    public String getProvider() {
        return prefs.getString(K_PROVIDER, PROVIDER_WEBDAV);
    }

    public void setProvider(String provider) {
        prefs.edit().putString(K_PROVIDER, provider).apply();
    }

    public String getBaseFolder() {
        return DatePathHelper.normalizeBaseFolder(
                prefs.getString(K_BASE_FOLDER, DatePathHelper.DEFAULT_BASE_FOLDER));
    }

    public void setBaseFolder(String folder) {
        prefs.edit().putString(K_BASE_FOLDER, DatePathHelper.normalizeBaseFolder(folder)).apply();
    }

    public String getWebDavUrl() {
        return prefs.getString(K_WEBDAV_URL, "").trim();
    }

    public void setWebDavUrl(String url) {
        prefs.edit().putString(K_WEBDAV_URL, url == null ? "" : url.trim()).apply();
    }

    public String getWebDavUser() {
        return prefs.getString(K_WEBDAV_USER, "").trim();
    }

    public void setWebDavUser(String user) {
        prefs.edit().putString(K_WEBDAV_USER, user == null ? "" : user.trim()).apply();
    }

    public String getWebDavPass() {
        return decrypt(prefs.getString(K_WEBDAV_PASS, ""));
    }

    public void setWebDavPass(String pass) {
        prefs.edit().putString(K_WEBDAV_PASS, encrypt(pass == null ? "" : pass)).apply();
    }

    public String getDriveClientId() {
        return prefs.getString(K_GDRIVE_CLIENT_ID, "").trim();
    }

    public void setDriveClientId(String clientId) {
        prefs.edit().putString(K_GDRIVE_CLIENT_ID, clientId == null ? "" : clientId.trim()).apply();
    }

    public String getDriveClientSecret() {
        return decrypt(prefs.getString(K_GDRIVE_CLIENT_SECRET, ""));
    }

    public void setDriveClientSecret(String secret) {
        prefs.edit().putString(K_GDRIVE_CLIENT_SECRET, encrypt(secret == null ? "" : secret.trim())).apply();
    }

    public String getDriveAccessToken() {
        return decrypt(prefs.getString(K_GDRIVE_ACCESS_TOKEN, ""));
    }

    public String getDriveRefreshToken() {
        return decrypt(prefs.getString(K_GDRIVE_REFRESH_TOKEN, ""));
    }

    public long getDriveTokenExpiry() {
        return prefs.getLong(K_GDRIVE_TOKEN_EXPIRY, 0L);
    }

    public String getDriveAccountEmail() {
        return prefs.getString(K_GDRIVE_ACCOUNT_EMAIL, "");
    }

    public String getDriveAccountName() {
        return prefs.getString(K_GDRIVE_ACCOUNT_NAME, "");
    }

    public void saveDriveSession(String accessToken, String refreshToken, long expiryMs,
                                 String email, String displayName) {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putString(K_GDRIVE_ACCESS_TOKEN, encrypt(accessToken == null ? "" : accessToken));
        if (refreshToken != null && !refreshToken.isEmpty()) {
            ed.putString(K_GDRIVE_REFRESH_TOKEN, encrypt(refreshToken));
        }
        ed.putLong(K_GDRIVE_TOKEN_EXPIRY, expiryMs);
        if (email != null) ed.putString(K_GDRIVE_ACCOUNT_EMAIL, email);
        if (displayName != null) ed.putString(K_GDRIVE_ACCOUNT_NAME, displayName);
        ed.apply();
    }

    public void updateDriveAccessToken(String accessToken, long expiryMs) {
        prefs.edit()
                .putString(K_GDRIVE_ACCESS_TOKEN, encrypt(accessToken == null ? "" : accessToken))
                .putLong(K_GDRIVE_TOKEN_EXPIRY, expiryMs)
                .apply();
    }

    public void clearDriveSession() {
        prefs.edit()
                .remove(K_GDRIVE_AUTH_MODE)
                .remove(K_GDRIVE_ACCESS_TOKEN)
                .remove(K_GDRIVE_REFRESH_TOKEN)
                .remove(K_GDRIVE_TOKEN_EXPIRY)
                .remove(K_GDRIVE_ACCOUNT_EMAIL)
                .remove(K_GDRIVE_ACCOUNT_NAME)
                .apply();
    }

    public boolean isDriveConnected() {
        if (DRIVE_AUTH_ACCOUNT_MANAGER.equals(getDriveAuthMode())
                && !getDriveAccountEmail().isEmpty()
                && !getDriveAccessToken().isEmpty()) {
            return true;
        }
        return !getDriveAccessToken().isEmpty() || !getDriveRefreshToken().isEmpty();
    }

    public boolean isConfigured() {
        if (PROVIDER_GDRIVE.equals(getProvider())) {
            return isDriveConnected();
        }
        return !getWebDavUrl().isEmpty();
    }

    public DiaryStorage createStorage() {
        if (PROVIDER_GDRIVE.equals(getProvider())) {
            return new GoogleDriveStorage(this);
        }
        return new WebDavStorage(
                getWebDavUrl(),
                getWebDavUser(),
                getWebDavPass(),
                getBaseFolder()
        );
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            KeyStore.SecretKeyEntry entry = (KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null);
            if (entry != null) return entry.getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        try {
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Exception e) {
            return plain;
        }
    }

    private String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) return "";
        if (!stored.startsWith(ENC_PREFIX)) return stored;
        try {
            byte[] combined = Base64.decode(stored.substring(ENC_PREFIX.length()), Base64.NO_WRAP);
            if (combined.length < 13) return "";
            byte[] iv = new byte[12];
            byte[] ct = new byte[combined.length - 12];
            System.arraycopy(combined, 0, iv, 0, 12);
            System.arraycopy(combined, 12, ct, 0, ct.length);
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
