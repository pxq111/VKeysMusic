package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Every user-visible appearance choice in one place.
 *
 * <p>The settings page used to mix playback-source options with a single accent picker, so
 * "make the app look different" was buried under "audio sources". This class is the storage half
 * of the split: {@link AppearanceActivity} is the UI, and every consumer (player, lyrics, overlay)
 * reads through here so a change is picked up uniformly.</p>
 */
final class Appearance {

    private static final String PREFS = "appearance";

    /** Karaoke wipe on the desktop lyric. */
    static final String KEY_KARAOKE = "karaoke";
    /** Show the next line under the current one in the desktop overlay. */
    static final String KEY_OVERLAY_NEXT = "overlay_next";
    /** Show the thin progress rail under the active overlay line. */
    static final String KEY_OVERLAY_RAIL = "overlay_rail";
    /** Vinyl spins while playing. */
    static final String KEY_VINYL_SPIN = "vinyl_spin";
    /** Fade the transport controls while touching the overlay. */
    static final String KEY_OVERLAY_FADE = "overlay_fade";
    /** Active / next lyric size in sp (stored as float). */
    static final String KEY_ACTIVE_SP = "active_sp";
    static final String KEY_NEXT_SP = "next_sp";
    /** Player page artwork corner radius, in dp. */
    static final String KEY_ART_CORNER = "art_corner";
    /** 0 = follow system, 1 = always dark, 2 = always light. */
    static final String KEY_THEME_MODE = "theme_mode";

    static final int MODE_SYSTEM = 0;
    static final int MODE_DARK = 1;
    static final int MODE_LIGHT = 2;
    static final String[] MODE_NAMES = {"跟随系统", "深色", "浅色"};

    static final float DEFAULT_ACTIVE_SP = 19f;
    static final float DEFAULT_NEXT_SP = 12f;
    static final int DEFAULT_ART_CORNER = 18;

    private Appearance() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean karaoke(Context context) {
        return prefs(context).getBoolean(KEY_KARAOKE, true);
    }

    static boolean overlayNextLine(Context context) {
        return prefs(context).getBoolean(KEY_OVERLAY_NEXT, true);
    }

    static boolean overlayRail(Context context) {
        return prefs(context).getBoolean(KEY_OVERLAY_RAIL, true);
    }

    static boolean vinylSpin(Context context) {
        return prefs(context).getBoolean(KEY_VINYL_SPIN, true);
    }

    static boolean overlayFade(Context context) {
        return prefs(context).getBoolean(KEY_OVERLAY_FADE, true);
    }

    static float activeSp(Context context) {
        return clamp(prefs(context).getFloat(KEY_ACTIVE_SP, DEFAULT_ACTIVE_SP), 12f, 30f);
    }

    static float nextSp(Context context) {
        return clamp(prefs(context).getFloat(KEY_NEXT_SP, DEFAULT_NEXT_SP), 9f, 22f);
    }

    static int artCorner(Context context) {
        return Math.max(0, Math.min(36,
                prefs(context).getInt(KEY_ART_CORNER, DEFAULT_ART_CORNER)));
    }

    static int themeMode(Context context) {
        // 液态玻璃主视觉是夜间色板：首次启动默认深色，用户可在外观里切浅色或跟随系统。
        int mode = prefs(context).getInt(KEY_THEME_MODE, MODE_DARK);
        return (mode == MODE_DARK || mode == MODE_LIGHT) ? mode : MODE_SYSTEM;
    }

    static void setThemeMode(Context context, int mode) {
        prefs(context).edit().putInt(KEY_THEME_MODE, mode).apply();
    }

    /**
     * Applies the chosen theme mode to the whole application.
     *
     * <p>资源遵循 Android 标准命名：values = 日间（Day Glass），values-night = 夜间（Night Glass）。
     * 所以 {@code MODE_NIGHT_NO} = 浅色、{@code MODE_NIGHT_YES} = 深色、
     * {@code MODE_NIGHT_FOLLOW_SYSTEM} = 跟随系统。{@link VKeysApp} 启动时与外观页切换时调用；
     * setApplicationNightMode 是 API 31+ 能力，旧系统保持默认（日间）资源。</p>
     */
    static void applyThemeMode(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        int mode = themeMode(app);
        int night = mode == MODE_LIGHT
                ? android.app.UiModeManager.MODE_NIGHT_NO
                : mode == MODE_DARK
                ? android.app.UiModeManager.MODE_NIGHT_YES
                : android.app.UiModeManager.MODE_NIGHT_AUTO;
        try {
            android.app.UiModeManager manager =
                    (android.app.UiModeManager) app.getSystemService(Context.UI_MODE_SERVICE);
            if (manager != null) manager.setApplicationNightMode(night);
        } catch (Throwable ignored) {
            // setApplicationNightMode is API 31+; older devices simply keep the manifest theme.
        }
    }

    static void setVinylSpin(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_VINYL_SPIN, on).apply();
    }

    static void setOverlayNextLine(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_OVERLAY_NEXT, on).apply();
    }

    static void setActiveSp(Context context, float spValue) {
        prefs(context).edit().putFloat(KEY_ACTIVE_SP, clamp(spValue, 12f, 30f)).apply();
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
