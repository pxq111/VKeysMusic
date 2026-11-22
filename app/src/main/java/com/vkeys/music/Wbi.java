package com.vkeys.music;

import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * WBI signing for Bilibili's {@code x/player/wbi/playurl} endpoint.
 *
 * <p>Bilibili serves play URLs from a WBI-protected route. The two signing keys are public: they
 * are the file names of the two images in {@code /x/web-interface/nav}'s {@code wbi_img}, which
 * are stable for a day. The signature is
 * {@code md5(wbiSignedQuery(query + mixinKey))} where the query is sorted by key and the mixin key
 * is the 4-character-subset permutation of the concatenated keys.</p>
 */
final class Wbi {
    private static final String TAG = "VKeysWbi";
    private static final String NAV = "https://api.bilibili.com/x/web-interface/nav";
    private static final String REFERER = "https://www.bilibili.com/";

    /** Fixed permutation Bilibili applies to the raw key material. */
    private static final int[] MIXIN_KEY_ENC_TAB = {
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52
    };

    private static volatile String imgKey = "";
    private static volatile String subKey = "";
    private static volatile long fetchedAt = 0L;
    private static final long TTL_MS = 12L * 60 * 60 * 1000;

    private Wbi() {
    }

    static synchronized boolean ensureKeys() {
        long now = System.currentTimeMillis();
        if (!imgKey.isEmpty() && !subKey.isEmpty() && now - fetchedAt < TTL_MS) return true;
        try {
            Http.Response response = Http.request(NAV, REFERER, true, 3000, 4000, 256 * 1024);
            if (!response.isOk()) return false;
            JSONObject root = new JSONObject(response.body);
            JSONObject wbi = root.optJSONObject("data") == null
                    ? null : root.getJSONObject("data").optJSONObject("wbi_img");
            if (wbi == null) return false;
            imgKey = fileStem(Song.str(wbi, "img_url"));
            subKey = fileStem(Song.str(wbi, "sub_url"));
            if (imgKey.isEmpty() || subKey.isEmpty()) return false;
            fetchedAt = now;
            Log.i(TAG, "wbi keys updated img=" + imgKey + " sub=" + subKey);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "wbi key fetch failed: " + e.getMessage());
            return false;
        }
    }

    /** "https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png" -> "7cd08..." */
    private static String fileStem(String url) {
        if (url == null) return "";
        int slash = url.lastIndexOf('/');
        String name = slash >= 0 ? url.substring(slash + 1) : url;
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(0, dot) : name;
    }

    /** Appends {@code w_rid} and {@code wts} to the query and returns the signed URL. */
    static String sign(String baseUrl, java.util.Map<String, String> params) {
        if (!ensureKeys()) return "";
        String mixin = mixinKey(imgKey + subKey);
        long wts = System.currentTimeMillis() / 1000L;

        List<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys);
        StringBuilder query = new StringBuilder();
        for (String key : keys) {
            String value = params.get(key);
            if (value == null) continue;
            if (query.length() > 0) query.append('&');
            query.append(Http.encode(sanitize(key))).append('=')
                    .append(Http.encode(sanitize(value)));
        }
        query.append("&wts=").append(wts);

        String signed = md5(query.toString() + mixin);
        return baseUrl + "?" + query + "&w_rid=" + signed;
    }

    /**
     * Bilibili's reference signer strips {@code !'()*} from every key and value before encoding.
     * Keeping them would produce a signature the server does not agree with.
     */
    private static final String ILLEGAL = "!'()*";

    private static String sanitize(String value) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (ILLEGAL.indexOf(c) < 0) sb.append(c);
        }
        return sb.toString();
    }

    private static String mixinKey(String raw) {
        if (raw.length() < 64) return raw;
        StringBuilder sb = new StringBuilder(32);
        for (int index : MIXIN_KEY_ENC_TAB) {
            sb.append(raw.charAt(index));
        }
        return sb.substring(0, 32);
    }

    private static String md5(String input) {
        try {
            java.security.MessageDigest digest =
                    java.security.MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
