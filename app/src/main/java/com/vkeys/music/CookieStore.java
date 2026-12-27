package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.net.URLDecoder;

/**
 * Credentials captured by the in-app WebView authorization screen.
 *
 * <p>One record per platform ({@code bilibili}, {@code netease}, {@code tencent}). Each record
 * keeps the raw cookie string plus a saved timestamp, so every source can attach it to its own
 * requests without knowing how the user signed in.</p>
 *
 * <p>Cookies are trimmed to the fields that matter for playback: the WebView captures dozens of
 * analytics cookies, and forwarding all of them makes requests look like a browser session replay
 * (which is itself a risk signal).</p>
 */
public final class CookieStore {
    private static final String TAG = "VKeysCookie";
    private static final String PREFS = "platform_auth";
    private static final String PREFIX = "cookie_";
    private static final String TIME_PREFIX = "saved_at_";
    private static final String FIRST_TIME_PREFIX = "first_at_";

    public static final String BILIBILI = "bilibili";
    public static final String NETEASE = "netease";
    public static final String TENCENT = "tencent";

    /** Fields worth keeping per platform, in order. */
    private static final String[] BILIBILI_FIELDS = {
            "SESSDATA", "bili_jct", "DedeUserID", "buvid3", "buvid4"
    };
    private static final String[] NETEASE_FIELDS = {
            "MUSIC_U", "__csrf", "NMTID", "MUSIC_A", "_ntes_nuid"
    };
    private static final String[] TENCENT_FIELDS = {
            "uin", "qqmusic_key", "qm_keyst", "psrf_qqunionid", "wxopenid"
    };

    private CookieStore() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Raw stored cookie for a platform, or "" when the user never authorized it. */
    public static String cookie(Context context, String platform) {
        if (context == null) return "";
        return prefs(context).getString(PREFIX + platform, "");
    }

    public static boolean hasCookie(Context context, String platform) {
        return !cookie(context, platform).isEmpty();
    }

    public static long savedAt(Context context, String platform) {
        return prefs(context).getLong(TIME_PREFIX + platform, 0L);
    }

    public static void save(Context context, String platform, String rawCookie) {
        String filtered = filter(platform, rawCookie);
        SharedPreferences p = prefs(context);
        if (!filtered.isEmpty() && filtered.equals(p.getString(PREFIX + platform, ""))) {
            return; // 内容未变化不重复写盘/刷新时间戳（支持定时静默抓取）
        }
        long now = System.currentTimeMillis();
        android.content.SharedPreferences.Editor ed = p.edit()
                .putString(PREFIX + platform, filtered)
                .putLong(TIME_PREFIX + platform, now);
        if (!p.contains(FIRST_TIME_PREFIX + platform)) {
            ed.putLong(FIRST_TIME_PREFIX + platform, now);
        }
        ed.commit();
        Log.i(TAG, platform + " cookie saved (" + filtered.length() + " chars)");
        // Bilibili's own store derives buvid from the same SPI endpoint; a fresh login should
        // not be paired with the anonymous fingerprint captured earlier.
        if (BILIBILI.equals(platform)) BiliCookieStore.invalidate(context);
    }

    public static void clear(Context context, String platform) {
        prefs(context).edit()
                .remove(PREFIX + platform)
                .remove(TIME_PREFIX + platform)
                .remove(FIRST_TIME_PREFIX + platform)
                .commit();
        if (BILIBILI.equals(platform)) BiliCookieStore.invalidate(context);
    }

    /** 是否具备真正登录身份字段（区分匿名设备指纹）。 */
    public static boolean isLoggedIn(Context context, String platform) {
        String cookie = cookie(context, platform);
        if (cookie.isEmpty()) return false;
        switch (platform) {
            case BILIBILI:
                return cookie.contains("SESSDATA=");
            case NETEASE:
                return cookie.contains("MUSIC_U=");
            case TENCENT:
                return cookie.contains("qqmusic_key=") || cookie.contains("qm_keyst=");
            default:
                return false;
        }
    }

    /** 最早完成有效授权且当前仍处于登录态的平台；全部未登录返回 null。 */
    public static String earliestLoggedInPlatform(Context context) {
        String[] order = {BILIBILI, NETEASE, TENCENT};
        String best = null;
        long bestTime = Long.MAX_VALUE;
        for (String plat : order) {
            if (!isLoggedIn(context, plat)) continue;
            long t = prefs(context).getLong(FIRST_TIME_PREFIX + plat, 0L);
            if (t <= 0L) t = prefs(context).getLong(TIME_PREFIX + plat, 1L);
            if (t < bestTime) { bestTime = t; best = plat; }
        }
        return best;
    }

    /** Returns the value of a single cookie field, or "". */
    public static String field(String cookie, String name) {
        if (cookie == null || cookie.isEmpty()) return "";
        for (String pair : cookie.split(";")) {
            String piece = pair.trim();
            if (piece.startsWith(name + "=")) {
                return unescape(piece.substring(name.length() + 1).trim());
            }
        }
        return "";
    }

    /**
     * QQ encodes some identity cookies as {@code \u0030\u0030...} (JSON escaped digits) and others
     * as percent-encoded values. Both forms appear in practice, so normalise them here.
     */
    private static String unescape(String value) {
        if (value.indexOf('\\') >= 0) {
            try {
                return new JSONObject("{\"v\":\"" + value + "\"}").optString("v", value);
            } catch (Exception ignored) {
                // Fall through to percent decoding.
            }
        }
        if (value.indexOf('%') >= 0) {
            try {
                return URLDecoder.decode(value, "UTF-8");
            } catch (Exception ignored) {
            }
        }
        return value;
    }

    /** Keeps only the platform-relevant fields from a raw Cookie header value. */
    private static String filter(String platform, String rawCookie) {
        if (rawCookie == null) return "";
        String[] wanted = fieldsFor(platform);
        StringBuilder out = new StringBuilder();
        for (String pair : rawCookie.split(";")) {
            String piece = pair.trim();
            if (piece.isEmpty()) continue;
            int eq = piece.indexOf('=');
            if (eq <= 0) continue;
            String name = piece.substring(0, eq).trim();
            if (wanted.length == 0) {
                append(out, piece);
                continue;
            }
            for (String field : wanted) {
                if (field.equalsIgnoreCase(name)) {
                    append(out, piece);
                    break;
                }
            }
        }
        // Nothing recognised (for example the site renamed a field): keep everything rather than
        // silently storing an empty credential.
        return out.length() == 0 ? rawCookie.trim() : out.toString();
    }

    private static void append(StringBuilder out, String pair) {
        if (out.length() > 0) out.append("; ");
        out.append(pair);
    }

    private static String[] fieldsFor(String platform) {
        switch (platform) {
            case BILIBILI:
                return BILIBILI_FIELDS;
            case NETEASE:
                return NETEASE_FIELDS;
            case TENCENT:
                return TENCENT_FIELDS;
            default:
                return new String[0];
        }
    }
}
