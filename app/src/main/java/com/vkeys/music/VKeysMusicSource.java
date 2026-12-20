package com.vkeys.music;

import java.util.Collections;
import java.util.List;

/**
 * Direct QQ resolution through VKeys. It is the most accurate source for the exact track
 * (same songmid as the original metadata), so the duration check is a formality here: a match
 * means we got the right recording. Strict mode is still enabled so a truncated trial clip can
 * never be mistaken for a complete song.
 *
 * <p>Failure policy: for heavily copyrighted tracks the upstream API answers with an opaque
 * Chinese error inside its {@code message} field ("系统运行错误" and friends). That text is a
 * server-internal detail, not something to show the listener, so this class never forwards it.
 * Any non-200 code or missing {@code url} becomes a short neutral {@link IOException}, and the
 * router silently moves on to Bilibili / GDStudio / short-video sources.</p>
 */
public class VKeysMusicSource extends MusicSource {
    private static final String TAG = "VKeysMusic";
    private static final String BASE = "https://api.vkeys.cn";

    /** Fixed, user-facing reason. Never built from the upstream message. */
    private static final String UNAVAILABLE = "VKeys 无可播放地址";

    private static final String[] ENDPOINTS = new String[]{
            "/v2/music/tencent/geturl?mid=%s&quality=8",
            "/v2/music/tencent?mid=%s&quality=8"
    };

    /**
     * Trial endpoints: the same track at the lowest quality. A paid track that refuses the
     * quality=8 stream usually still hands out the low-bitrate preview, and a short clip in the
     * player beats a silent screen.
     */
    private static final String[] TRIAL_ENDPOINTS = new String[]{
            "/v2/music/tencent/geturl?mid=%s&quality=1",
            "/v2/music/tencent?mid=%s&quality=2",
            "/v2/music/tencent?mid=%s&quality=1"
    };

    public VKeysMusicSource() {
        super("vkeys", "VKeys 直连", "QQ 原始 mid 直连，受限歌曲可能仅为试听", false, true);
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "VKeys 直连";
    }

    @Override
    public String resolve(Song song) throws Exception {
        if (song == null || song.mid == null || song.mid.trim().isEmpty()) {
            throw new UnavailableException("缺少歌曲 mid");
        }
        String mid = Http.encode(song.mid.trim());
        for (String template : ENDPOINTS) {
            String url = fetchOne(BASE + String.format(template, mid));
            if (!url.isEmpty()) return url;
        }
        throw new UnavailableException(UNAVAILABLE);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        return Collections.singletonList(resolve(song));
    }

    /**
     * Degraded pass: ask for the cheapest quality the endpoint offers.
     *
     * <p>Only the numeric {@code code} is examined, same as the strict path, so an upstream
     * internal error string can never leak into the UI. Returning an empty list means the
     * endpoint has nothing at all for this mid, which the router reports as a normal failure.</p>
     */
    @Override
    public List<String> trialCandidates(Song song) throws Exception {
        if (song == null || song.mid == null || song.mid.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String mid = Http.encode(song.mid.trim());
        for (String template : TRIAL_ENDPOINTS) {
            String url = fetchOne(BASE + String.format(template, mid));
            if (!url.isEmpty()) {
                android.util.Log.i(TAG, "trial endpoint served a low-quality stream for mid "
                        + song.mid);
                return Collections.singletonList(url);
            }
        }
        return Collections.emptyList();
    }

    /**
     * Lyrics shipped inside the same payload as the stream, when the endpoint includes them.
     *
     * <p>Read from the mid-keyed endpoint (not the playurl one) and cached for the current song, so
     * the router can prefer it over the global lyric search without paying for a second request per
     * play. A missing field simply returns "" and the caller falls back.</p>
     */
    @Override
    public String lyricsFor(Song song) {
        if (song == null || song.mid == null || song.mid.trim().isEmpty()) return "";
        String cached = LyricCache.get(song.mid.trim());
        if (cached != null) return cached;
        try {
            String mid = Http.encode(song.mid.trim());
            String body = ApiClient.getJson(BASE + String.format(
                    "/v2/music/tencent?mid=%s&quality=8", mid));
            org.json.JSONObject root = new org.json.JSONObject(body);
            if (root.optInt("code", -1) != 200) return "";
            org.json.JSONObject data = root.optJSONObject("data");
            if (data == null) return "";
            // 优先用 QQ 的逐字歌词（yrc）：LrcParser/YrcParser 会根据内容自动选择解析器。
            String lyric = Song.str(data, "yrc");
            if (lyric.isEmpty()) lyric = Song.str(data, "lrc");
            if (lyric.isEmpty()) lyric = Song.str(data, "lyric");
            String trans = Song.str(data, "trans");
            if (!lyric.isEmpty() && !trans.isEmpty()) {
                lyric = lyric + "\n<<<VKEYS_TRANS>>>\n" + trans;
            }
            LyricCache.put(song.mid.trim(), lyric);
            return lyric;
        } catch (Exception e) {
            android.util.Log.i(TAG, "lyric lookup failed: " + e.getMessage());
            // Remember the miss too: retrying a dead endpoint on every play is pure latency.
            LyricCache.put(song.mid.trim(), "");
            return "";
        }
    }

    /** Per-mid cache so a repeat play does not re-download the same lyrics. */
    private static final class LyricCache {
        private static final java.util.Map<String, String> VALUES = new java.util.HashMap<>();

        static void put(String mid, String text) {
            if (mid == null) return;
            synchronized (VALUES) {
                VALUES.put(mid, text == null ? "" : text);
            }
        }

        static String get(String mid) {
            synchronized (VALUES) {
                return VALUES.get(mid);
            }
        }
    }

    /**
     * One endpoint attempt. Returns "" when the endpoint has no playable address; the caller
     * decides whether trying the next one is worthwhile. Upstream {@code message} text is
     * deliberately dropped — only the numeric code is logged for diagnosis.
     */
    private String fetchOne(String url) throws UnavailableException {
        try {
            String body = ApiClient.getJson(url);
            org.json.JSONObject root = new org.json.JSONObject(body);
            int code = root.optInt("code", -1);
            if (code != 200) {
                android.util.Log.i(TAG, "endpoint returned code " + code + ", treating as missing");
                return "";
            }
            org.json.JSONObject data = root.optJSONObject("data");
            String playUrl = data == null ? "" : Song.str(data, "url");
            if (!playUrl.isEmpty() && !isBlank(playUrl)) return playUrl;
            android.util.Log.i(TAG, "endpoint returned empty url, treating as missing");
            return "";
        } catch (Exception e) {
            // Transport failure: the message here is our own (HTTP nnn / 空响应), never upstream.
            android.util.Log.i(TAG, "endpoint transport failure: " + e.getMessage());
            return "";
        }
    }

    private static boolean isBlank(String value) {
        String trimmed = value.trim();
        return trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed);
    }

    /** Marks "this source has nothing usable" — distinct from an unexpected bug. */
    public static class UnavailableException extends Exception {
        public UnavailableException(String message) {
            super(message);
        }
    }
}
