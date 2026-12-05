package com.example.cn.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

/** Persisted studio preferences. */
public final class Settings {

    private static final String FILE = "signal_settings";

    public static final String K_BACKEND = "backend";
    public static final String K_DELAY = "delay_ms";
    public static final String K_UA = "ua_override";
    public static final String K_MAX_PAGES = "max_pages";
    public static final String K_MAX_ROWS = "max_rows";
    public static final String K_AUTO_SCROLL = "auto_scroll";
    public static final String K_HIGHLIGHT = "highlight";
    public static final String K_KEEP_SCREEN = "keep_screen";
    public static final String K_ADVANCED = "advanced";
    public static final String K_SCANLINES = "scanlines";
    public static final String K_LAST_SCOPE_URL = "last_scope_url";
    /** 关着的时候取点浏览器的地址栏只读，站点只能从流程库里选 */
    public static final String K_ALLOW_FREE_URL = "allow_free_url";

    /** defaults shared by the engine and the settings screen so both agree */
    public static final int DEFAULT_MAX_PAGES = 60;
    public static final int DEFAULT_MAX_ROWS = 2000;
    public static final int DEFAULT_DELAY_MS = 250;

    private static SharedPreferences prefs;

    private Settings() {
    }

    public static void init(Context ctx) {
        if (prefs == null) {
            prefs = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
            Backend.set(prefs.getString(K_BACKEND, Backend.HEADLESS));
        }
    }

    public static SharedPreferences prefs() {
        return prefs;
    }

    public static String str(String key, String fallback) {
        return prefs == null ? fallback : prefs.getString(key, fallback);
    }

    public static int num(String key, int fallback) {
        return prefs == null ? fallback : prefs.getInt(key, fallback);
    }

    public static boolean flag(String key, boolean fallback) {
        return prefs == null ? fallback : prefs.getBoolean(key, fallback);
    }

    public static void put(String key, String value) {
        if (prefs != null) {
            prefs.edit().putString(key, value).apply();
        }
    }

    public static void put(String key, int value) {
        if (prefs != null) {
            prefs.edit().putInt(key, value).apply();
        }
    }

    public static void put(String key, boolean value) {
        if (prefs != null) {
            prefs.edit().putBoolean(key, value).apply();
        }
    }

    public static void setBackend(String mode) {
        put(K_BACKEND, mode);
        Backend.set(mode);
    }

    public static void reset() {
        if (prefs != null) {
            prefs.edit().clear().apply();
        }
        Backend.set(Backend.HEADLESS);
        RunLog.sys("settings", "preferences reset to defaults");
    }

    public static String describe() {
        if (prefs == null) {
            return "settings not initialised";
        }
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        return b.toString();
    }
}
