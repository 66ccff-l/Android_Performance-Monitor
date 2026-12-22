package com.floatmon.monitor;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String FILE = "loadmonitor_settings";

    public static final String KEY_INTERVAL_MS = "interval_ms";
    public static final String KEY_INTERVAL = "interval_sec";
    public static final String KEY_SCALE = "scale_pct";
    public static final String KEY_OPACITY = "opacity_pct";
    public static final String KEY_BG_OPACITY = "bg_opacity_pct";
    public static final String KEY_CONTENT_OPACITY = "content_opacity_pct";
    public static final String KEY_TOUCH_THROUGH = "touch_through";
    public static final String KEY_EXEC_MODE = "exec_mode";
    public static final String KEY_DARK_MODE = "dark_mode";
    public static final String KEY_X = "overlay_x";
    public static final String KEY_Y = "overlay_y";

    public static final String MODE_ROOT = "root";
    public static final String MODE_SHIZUKU = "shizuku";

    private Prefs() {
    }

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static int intervalMs(Context c) {
        int ms = get(c).getInt(KEY_INTERVAL_MS, 0);
        if (ms <= 0) {
            ms = get(c).getInt(KEY_INTERVAL, 1) * 1000;
        }
        if (ms <= 750) return 500;
        if (ms <= 1500) return 1000;
        if (ms <= 2500) return 2000;
        return 3000;
    }

    public static void setIntervalMs(Context c, int value) {
        int ms;
        if (value <= 750) ms = 500;
        else if (value <= 1500) ms = 1000;
        else if (value <= 2500) ms = 2000;
        else ms = 3000;
        get(c).edit().putInt(KEY_INTERVAL_MS, ms).apply();
    }

    public static boolean darkMode(Context c) {
        return get(c).getBoolean(KEY_DARK_MODE, true);
    }

    public static void setDarkMode(Context c, boolean value) {
        get(c).edit().putBoolean(KEY_DARK_MODE, value).apply();
    }

    public static int scalePct(Context c) {
        return clamp(get(c).getInt(KEY_SCALE, 100), 50, 110);
    }

    public static void setScalePct(Context c, int value) {
        get(c).edit().putInt(KEY_SCALE, clamp(value, 50, 110)).apply();
    }

    public static int backgroundOpacityPct(Context c) {
        int fallback = clamp(get(c).getInt(KEY_OPACITY, 88), 0, 100);
        return clamp(get(c).getInt(KEY_BG_OPACITY, fallback), 0, 100);
    }

    public static void setBackgroundOpacityPct(Context c, int value) {
        get(c).edit().putInt(KEY_BG_OPACITY, clamp(value, 0, 100)).apply();
    }

    public static int contentOpacityPct(Context c) {
        return clamp(get(c).getInt(KEY_CONTENT_OPACITY, 100), 0, 100);
    }

    public static void setContentOpacityPct(Context c, int value) {
        get(c).edit().putInt(KEY_CONTENT_OPACITY, clamp(value, 0, 100)).apply();
    }

    public static boolean touchThrough(Context c) {
        return get(c).getBoolean(KEY_TOUCH_THROUGH, false);
    }

    public static void setTouchThrough(Context c, boolean value) {
        get(c).edit().putBoolean(KEY_TOUCH_THROUGH, value).apply();
    }

    public static String execMode(Context c) {
        String value = get(c).getString(KEY_EXEC_MODE, "");
        if (MODE_ROOT.equals(value) || MODE_SHIZUKU.equals(value)) return value;
        return null;
    }

    public static void setExecMode(Context c, String mode) {
        get(c).edit().putString(KEY_EXEC_MODE, mode).commit();
    }

    public static int positionX(Context c) {
        return get(c).getInt(KEY_X, Integer.MIN_VALUE);
    }

    public static int positionY(Context c) {
        return get(c).getInt(KEY_Y, Integer.MIN_VALUE);
    }

    public static void setPosition(Context c, int x, int y) {
        get(c).edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
