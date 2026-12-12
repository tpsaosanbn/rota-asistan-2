package com.rota.assistant;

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

/** Encrypts API keys with Android Keystore and stores AI, voice, humor, and overlay preferences. */
public final class SecureKeyStore {
    public static final String PROVIDER_GEMINI = "gemini";
    public static final String PROVIDER_OPENAI = "openai";
    public static final String PROVIDER_GROQ = "groq";
    public static final String PROVIDER_CUSTOM = "custom";

    public static final String MIC_AUTO = "auto";
    public static final String MIC_ANDROID = "android";
    public static final String MIC_VOSK = "vosk";

    private static final String PREFS = "rota_secure_settings";
    private static final String ENTRY_KEY = "ai_key_v2";
    private static final String LEGACY_ENTRY_KEY = "ai_key_v1";
    private static final String ENTRY_PROVIDER = "ai_provider";
    private static final String ENTRY_MODEL = "ai_model";
    private static final String ENTRY_CUSTOM_URL = "ai_custom_url";
    private static final String ENTRY_WAKE_ENABLED = "wake_enabled_v4";
    private static final String ENTRY_TTS_ENABLED = "tts_enabled";
    private static final String ENTRY_HANDS_FREE = "hands_free_enabled";
    private static final String ENTRY_FLOATING_ORB = "floating_orb_enabled";
    private static final String ENTRY_HUMOR_ENABLED = "humor_enabled";
    private static final String ENTRY_MIC_ENGINE = "mic_engine";
    private static final String ENTRY_WAKE_PHRASES = "wake_phrases";
    private static final String ALIAS = "rota_openai_key_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private SecureKeyStore() {}

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        java.security.Key existing = ks.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return kg.generateKey();
    }

    public static void saveApiKey(Context context, String value) throws Exception {
        if (value == null || value.trim().isEmpty()) {
            clearApiKey(context);
            return;
        }
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] encrypted = cipher.doFinal(value.trim().getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        byte[] packed = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, packed, 0, iv.length);
        System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
        prefs(context).edit().putString(ENTRY_KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).apply();
    }

    public static String readApiKey(Context context) {
        try {
            SharedPreferences p = prefs(context);
            String encoded = p.getString(ENTRY_KEY, null);
            if (encoded == null) encoded = p.getString(LEGACY_ENTRY_KEY, null);
            if (encoded == null) return "";
            byte[] packed = Base64.decode(encoded, Base64.NO_WRAP);
            if (packed.length < 13) return "";
            byte[] iv = new byte[12];
            byte[] encrypted = new byte[packed.length - 12];
            System.arraycopy(packed, 0, iv, 0, 12);
            System.arraycopy(packed, 12, encrypted, 0, encrypted.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    public static void clearApiKey(Context context) {
        prefs(context).edit().remove(ENTRY_KEY).remove(LEGACY_ENTRY_KEY).apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(ALIAS);
        } catch (Exception ignored) {}
    }

    public static String getProvider(Context context) {
        return prefs(context).getString(ENTRY_PROVIDER, PROVIDER_GEMINI);
    }

    public static void setProvider(Context context, String provider) {
        prefs(context).edit().putString(ENTRY_PROVIDER, provider).apply();
    }

    public static String getModel(Context context) {
        String custom = prefs(context).getString(ENTRY_MODEL, "");
        if (custom != null && !custom.trim().isEmpty()) return custom.trim();
        return defaultModelFor(getProvider(context));
    }

    public static void setModel(Context context, String model) {
        prefs(context).edit().putString(ENTRY_MODEL, model == null ? "" : model.trim()).apply();
    }

    public static String defaultModelFor(String provider) {
        if (PROVIDER_OPENAI.equals(provider)) return "gpt-4o-mini";
        if (PROVIDER_GROQ.equals(provider)) return "llama-3.3-70b-versatile";
        if (PROVIDER_CUSTOM.equals(provider)) return "gpt-4o-mini";
        return "gemini-2.5-flash";
    }

    public static String getCustomUrl(Context context) {
        return prefs(context).getString(ENTRY_CUSTOM_URL, "");
    }

    public static void setCustomUrl(Context context, String url) {
        prefs(context).edit().putString(ENTRY_CUSTOM_URL, url == null ? "" : url.trim()).apply();
    }

    public static boolean isWakeEnabled(Context context) {
        return prefs(context).getBoolean(ENTRY_WAKE_ENABLED, false);
    }

    public static void setWakeEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENTRY_WAKE_ENABLED, enabled).apply();
    }

    public static boolean isTtsEnabled(Context context) {
        return prefs(context).getBoolean(ENTRY_TTS_ENABLED, true);
    }

    public static void setTtsEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENTRY_TTS_ENABLED, enabled).apply();
    }

    public static boolean isHandsFreeEnabled(Context context) {
        return prefs(context).getBoolean(ENTRY_HANDS_FREE, false);
    }

    public static void setHandsFreeEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENTRY_HANDS_FREE, enabled).apply();
    }

    public static boolean isFloatingOrbEnabled(Context context) {
        return prefs(context).getBoolean(ENTRY_FLOATING_ORB, false);
    }

    public static void setFloatingOrbEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENTRY_FLOATING_ORB, enabled).apply();
    }

    public static boolean isHumorEnabled(Context context) {
        return prefs(context).getBoolean(ENTRY_HUMOR_ENABLED, true);
    }

    public static void setHumorEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENTRY_HUMOR_ENABLED, enabled).apply();
    }

    public static String getMicEngine(Context context) {
        return prefs(context).getString(ENTRY_MIC_ENGINE, MIC_AUTO);
    }

    public static void setMicEngine(Context context, String engine) {
        prefs(context).edit().putString(ENTRY_MIC_ENGINE, engine).apply();
    }

    public static String getCustomWakePhrases(Context context) {
        return prefs(context).getString(ENTRY_WAKE_PHRASES, "hey rota, rota uyan");
    }

    public static void setCustomWakePhrases(Context context, String phrases) {
        prefs(context).edit().putString(ENTRY_WAKE_PHRASES, phrases == null ? "" : phrases.trim()).apply();
    }

    public static boolean hasAiConfigured(Context context) {
        String p = getProvider(context);
        if (PROVIDER_CUSTOM.equals(p)) {
            return !getCustomUrl(context).isEmpty();
        }
        return !readApiKey(context).isEmpty();
    }

    public static String providerDisplayName(Context context) {
        String p = getProvider(context);
        if (PROVIDER_OPENAI.equals(p)) return "OpenAI";
        if (PROVIDER_GROQ.equals(p)) return "Groq AI";
        if (PROVIDER_CUSTOM.equals(p)) return "Özel AI";
        return "Gemini AI";
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
