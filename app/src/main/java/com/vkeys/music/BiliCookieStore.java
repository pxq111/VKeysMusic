package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

/**
 * Persists the Bilibili risk-control cookies that the CDN checks before it will stream.
 *
 * <p>{@code buvid3}/{@code buvid4} come from the official fingerprint endpoint
 * {@code x/frontend/finger/spi}, which answers without any prior cookie. They are stored so the
 * same device identity is reused for search, playurl and the stream request; minting a fresh
 * buvid per request is itself a risk signal.</p>
 *
 * <p>{@code SESSDATA} is the user's login token. It is optional and only needed for
 * higher-quality audio; when present it is appended to every Bilibili request.</p>
 */
final class BiliCookieStore {
    private static final String TAG = "VKeysBiliCookie";
    private static final String PREFS = "bili_auth";
    private static final String KEY_BUVID3 = "buvid3";
    private static final String KEY_BUVID4 = "buvid4";
    private static final String KEY_FETCHED_AT = "fetched_at";
    private static final String KEY_SESSDATA = "sessdata";
    private static final String SPI = "https://api.bilibili.com/x/frontend/finger/spi";
    private static final String REFERER = "https://www.bilibili.com/";
    private static final long TTL_MS = 6L * 60 * 60 * 1000;

    private BiliCookieStore() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Returns a full Cookie header value, refreshing the buvid pair when stale or missing. */
    static synchronized String cookieHeader(Context context) {
        SharedPreferences p = prefs(context);
        String buvid3 = p.getString(KEY_BUVID3, "");
        String buvid4 = p.getString(KEY_BUVID4, "");
        long fetchedAt = p.getLong(KEY_FETCHED_AT, 0L);
        long now = System.currentTimeMillis();
        if (buvid3 == null || buvid3.isEmpty() || now - fetchedAt > TTL_MS) {
            String[] fresh = fetchSpi();
            if (fresh != null) {
                buvid3 = fresh[0];
                buvid4 = fresh[1];
                p.edit().putString(KEY_BUVID3, buvid3)
                        .putString(KEY_BUVID4, buvid4)
                        .putLong(KEY_FETCHED_AT, now)
                        .commit();
                Log.i(TAG, "buvid3=" + buvid3 + " buvid4=" + buvid4);
            }
        }
        StringBuilder cookie = new StringBuilder();
        if (buvid3 != null && !buvid3.isEmpty()) cookie.append("buvid3=").append(buvid3);
        if (buvid4 != null && !buvid4.isEmpty()) {
            if (cookie.length() > 0) cookie.append("; ");
            cookie.append("buvid4=").append(buvid4);
        }
        // A WebView login is the strongest identity we can hold: prefer its SESSDATA / bili_jct /
        // DedeUserID, which is what the CDN risk-control actually grades.
        String captured = CookieStore.cookie(context, CookieStore.BILIBILI);
        if (!captured.isEmpty()) {
            if (cookie.length() > 0) cookie.append("; ");
            cookie.append(captured);
        } else {
            String sess = p.getString(KEY_SESSDATA, "");
            if (sess != null && !sess.isEmpty()) {
                if (cookie.length() > 0) cookie.append("; ");
                cookie.append("SESSDATA=").append(sess);
            }
        }
        return cookie.toString();
    }

    /**
     * Adopts the buvid values from a cookie header captured by {@link AuthActivity}, so the
     * streaming requests use the same device fingerprint the browser session used.
     */
    static synchronized void adoptFromCookieHeader(Context context, String rawCookie) {
        if (context == null || rawCookie == null || rawCookie.isEmpty()) return;
        String buvid3 = field(rawCookie, "buvid3");
        String buvid4 = field(rawCookie, "buvid4");
        SharedPreferences p = prefs(context);
        SharedPreferences.Editor editor = p.edit();
        if (!buvid3.isEmpty()) editor.putString(KEY_BUVID3, buvid3);
        if (!buvid4.isEmpty()) editor.putString(KEY_BUVID4, buvid4);
        editor.putLong(KEY_FETCHED_AT, System.currentTimeMillis()).commit();
        Log.i(TAG, "adopted webview buvid3=" + buvid3);
    }

    private static String field(String cookie, String name) {
        for (String pair : cookie.split(";")) {
            String piece = pair.trim();
            if (piece.startsWith(name + "=")) return piece.substring(name.length() + 1).trim();
        }
        return "";
    }

    /** Forces a refresh on the next call; used after a 412 so the next attempt is not identical. */
    static void invalidate(Context context) {
        prefs(context).edit().putLong(KEY_FETCHED_AT, 0L).commit();
    }

    static String sessData(Context context) {
        return prefs(context).getString(KEY_SESSDATA, "");
    }

    static void saveSessData(Context context, String value) {
        String clean = value == null ? "" : value.trim();
        prefs(context).edit().putString(KEY_SESSDATA, clean).commit();
        // A new login identity must not be paired with a stale buvid pair.
        prefs(context).edit().putLong(KEY_FETCHED_AT, 0L).commit();
    }

    /** @return {buvid3, buvid4} or null when the endpoint could not be reached. */
    private static String[] fetchSpi() {
        try {
            Http.Response response = Http.request(SPI, REFERER, true, 3000, 4000, 64 * 1024);
            if (!response.isOk()) return null;
            JSONObject root = new JSONObject(response.body);
            JSONObject data = root.optJSONObject("data");
            if (data == null) return null;
            String buvid3 = Song.str(data, "b_3");
            String buvid4 = Song.str(data, "b_4");
            if (buvid3.isEmpty()) return null;
            return new String[]{buvid3, buvid4};
        } catch (Exception e) {
            Log.w(TAG, "spi fetch failed: " + e.getMessage());
            return null;
        }
    }
}
