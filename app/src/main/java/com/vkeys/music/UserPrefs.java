package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;

/** 新增用户设置的统一读写入口（歌词偏移/字号、悬浮歌词美化、流量缓存策略、外观开关）。 */
final class UserPrefs {
    private static final String PREFS = "vkeys_user_prefs";

    static final int COLOR_THEME = 0;
    static final int COLOR_WHITE = 1;
    static final int COLOR_GOLD = 2;

    private static volatile int cachedOffsetMs = 0;
    private static volatile boolean offsetLoaded = false;

    private UserPrefs() {
    }

    static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- 歌词偏移与字号 ----
    static int lyricOffsetMs(Context c) {
        if (!offsetLoaded && c != null) {
            cachedOffsetMs = sp(c).getInt("lyric_offset_ms", 0);
            offsetLoaded = true;
        }
        return cachedOffsetMs;
    }

    static void setLyricOffsetMs(Context c, int ms) {
        int v = Math.max(-5000, Math.min(5000, ms));
        cachedOffsetMs = v;
        offsetLoaded = true;
        if (c != null) sp(c).edit().putInt("lyric_offset_ms", v).apply();
    }

    static int lyricFontPercent(Context c) {
        return c == null ? 100 : sp(c).getInt("lyric_font_percent", 100);
    }

    static void setLyricFontPercent(Context c, int percent) {
        if (c != null) sp(c).edit().putInt("lyric_font_percent", percent).apply();
    }

    // ---- 流量与缓存策略 ----
    static boolean wifiOnlyCache(Context c) {
        return c != null && sp(c).getBoolean("wifi_only_cache", false);
    }

    static void setWifiOnlyCache(Context c, boolean on) {
        if (c != null) sp(c).edit().putBoolean("wifi_only_cache", on).apply();
    }

    static boolean wifiOnlyPreload(Context c) {
        return c != null && sp(c).getBoolean("wifi_only_preload", false);
    }

    static void setWifiOnlyPreload(Context c, boolean on) {
        if (c != null) sp(c).edit().putBoolean("wifi_only_preload", on).apply();
    }

    /** 当前是否为不计流量的网络（Wi-Fi / 以太网）。 */
    static boolean isUnmetered(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Exception e) {
            return true;
        }
    }

    static boolean allowAutoCache(Context c) {
        return !wifiOnlyCache(c) || isUnmetered(c);
    }

    static boolean allowAutoPreload(Context c) {
        return !wifiOnlyPreload(c) || isUnmetered(c);
    }

    static String networkLabel(Context c) {
        return isUnmetered(c) ? "Wi-Fi / 不限量网络" : "移动数据";
    }

    /** 缓存压缩音质档位：0 省流(96kbps) / 1 标准(128kbps) / 2 高品(192kbps)。 */
    static int cacheQualityMode(Context c) {
        return sp(c).getInt("cache_quality_mode", 1);
    }
    static void setCacheQualityMode(Context c, int mode) {
        sp(c).edit().putInt("cache_quality_mode", mode).apply();
    }

    static int cacheMaxMb(Context c) {
        return c == null ? 300 : sp(c).getInt("cache_max_mb", 300);
    }

    static void setCacheMaxMb(Context c, int mb) {
        if (c != null) sp(c).edit().putInt("cache_max_mb", mb).apply();
    }

    // ---- 悬浮歌词美化 ----
    static int overlayColorMode(Context c) {
        return c == null ? COLOR_THEME : sp(c).getInt("overlay_color_mode", COLOR_THEME);
    }

    static void setOverlayColorMode(Context c, int mode) {
        if (c != null) sp(c).edit().putInt("overlay_color_mode", mode).apply();
    }

    static void postMain(Runnable r) {
        new Handler(Looper.getMainLooper()).post(r);
    }
}
