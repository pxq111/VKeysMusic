package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kuwo (酷我音乐) parser: song name or {@code rid} in, a playable m4a HTTP URL out.
 *
 * <p>Pipeline, exactly as Kuwo's own mobile client does it:</p>
 * <ol>
 *   <li>{@code http://search.kuwo.cn/r.s?all=<name>&ft=music&itemset=web_2013&client=kt&pn=0
 *       &rn=20&rformat=json&encoding=utf8} - plain JSON, yields the track id ({@code rid}),
 *       artist, album and {@code duration} in seconds;</li>
 *   <li>build the cleartext {@code "rid=..&f=kuwo&client=..&br=.."} query;</li>
 *   <li>encrypt it with {@link KuwoDES} and base64 it into the {@code q} parameter;</li>
 *   <li>{@code GET http://nmobi.kuwo.cn/mobi.s?f=kuwo&q=<q>} with an Android client
 *       {@code User-Agent} / {@code Referer}; the JSON body carries {@code url} with
 *       {@code \u0026} escapes that must be turned back into {@code &};</li>
 *   <li>hand the URL to MediaPlayer with {@code Icy-Metadata: 1} plus the same mobile identity
 *       headers, which Kuwo's CDN requires.</li>
 * </ol>
 *
 * <p>The class is a plain helper rather than an Android component so it can be exercised
 * directly: {@link #search(String)} for candidates, {@link #resolveById(String)} for a known rid
 * and {@link #resolve(String)} for the whole name-to-URL chain.</p>
 */
public final class KuwoParser {
    private static final String TAG = "VKeysKuwo";

    /** Search: legacy public endpoint, no signature, answers plain JSON. */
    static final String SEARCH_URL = "http://search.kuwo.cn/r.s";
    /** The encrypted mobile gateway (plain HTTP on purpose - that is what the client uses). */
    static final String MOBI_URL = "http://nmobi.kuwo.cn/mobi.s";
    /** The client build string Kuwo's gateway expects; it is echoed back in the signed audio URL. */
    static final String CLIENT = "kwplayer_ar_4.4.2.7";
    /**
     * The {@code source} value the captured client gets back in every signed audio URL:
     * {@code kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk}. That is the app identity the gateway rewards,
     * so requests now advertise exactly this string instead of the bare client build.
     */
    static final String SOURCE_ID = CLIENT + "_B_nuoweida_vh.apk";
    /**
     * User-Agent taken verbatim from every captured {@code nmobi} request on this device
     * (14/14). Kuwo's gateway and CDN are both plain okhttp clients.
     */
    static final String MOBILE_UA = "okhttp/5.1.0";
    /** Referer is absent from the captured nmobi request; sending one is what older builds did. */
    static final String REFERER = "";
    /** Header spelling used by the captured audio request (capital D in "MetaData"). */
    static final String ICY_HEADER = "Icy-MetaData";

    /**
     * Quality ladder, in the order the captured client asks for them.
     *
     * <p>The capture only ever requests {@code br=48&format=aac} (bitrate 48, aac) and always
     * gets HTTP 200 with a signed {@code .m4a} link in 77-160 ms. Older builds asked for
     * {@code 128kmp3} first, which the gateway does not treat the same way. Higher qualities stay
     * as fallbacks, but never ahead of the shape the client actually uses.</p>
     *
     * <p><b>Lossless is deliberately absent.</b> Every entry here is a standard/128k/192k/320k
     * MP3-style stream; the lossless tier would come back as an encrypted {@code .mflac} that this
     * app cannot decode, so asking for it could only ever waste a request. Callers that select by
     * quality name (the custom API path) map onto {@code h}/{@code p} only — never {@code ff}.
     * {@link #isUnplayableFormat} is the backstop in case an endpoint ignores the request.</p>
     */
    private static final String[] FORMATS = {"48", "128kmp3", "192kmp3", "320kmp3"};

    /**
     * Trial order: the cheapest step first. Used by the degraded pass, where the goal is any
     * audible stream rather than the best one, and the low-bitrate AAC endpoint is both the
     * cheapest and the one the captured client uses.
     */
    private static final String[] TRIAL_FORMATS = {"48", "128kmp3"};

    /** Both endpoints normally answer in well under a second; 3s is already a failure signal. */
    static final int CONNECT_MS = 3000;
    static final int READ_MS = 3000;

    private KuwoParser() {
    }

    static {
        // Runs once per process: a mistyped table in KuwoDES must never ship silently.
        String failure = KuwoDES.selfTest();
        if (failure != null) Log.e(TAG, failure);
        else Log.i(TAG, "Kuwo DES known-answer test passed");
    }

    // ---------------------------------------------------------------------------------
    // Data types
    // ---------------------------------------------------------------------------------

    /** One search hit. {@code durationMs <= 0} means the source did not report a length. */
    public static final class Track {
        public final String rid;
        public final String title;
        public final String artist;
        public final String album;
        public final int durationMs;

        Track(String rid, String title, String artist, String album, int durationMs) {
            this.rid = rid == null ? "" : rid.trim();
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.album = album == null ? "" : album.trim();
            this.durationMs = Math.max(0, durationMs);
        }

        @Override
        public String toString() {
            return rid + " " + title + " - " + artist + " (" + durationMs / 1000 + "s)";
        }
    }

    // ---------------------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------------------

    /** Search by free text; results keep Kuwo's own order. */
    public static List<Track> search(String keyword) throws IOException {
        if (keyword == null || keyword.trim().isEmpty()) return Collections.emptyList();
        StringBuilder url = new StringBuilder(SEARCH_URL);
        url.append("?all=").append(Http.encode(keyword.trim()))
                .append("&ft=music&itemset=web_2013&client=kt&pn=0&rn=20")
                .append("&rformat=json&encoding=utf8&vipver=1")
                .append("&_=").append(System.currentTimeMillis());
        String body = Http.getJson(url.toString(), REFERER, "", CONNECT_MS, READ_MS);
        return parseSearch(body);
    }

    /** Parses the {@code abslist} payload; tolerant of the {@code name}'} JSON quirk Kuwo emits. */
    static List<Track> parseSearch(String body) {
        List<Track> result = new ArrayList<>();
        if (body == null) return result;
        String json = normaliseKuwoJson(body);
        try {
            JSONObject root = new JSONObject(json);
            JSONArray list = root.optJSONArray("abslist");
            if (list == null) return result;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String rid = Song.str(item, "MUSICRID");
                if (rid.toLowerCase(java.util.Locale.US).startsWith("music_")) {
                    rid = rid.substring(6);
                }
                if (rid.isEmpty()) rid = Song.str(item, "DC_TARGETID");
                if (rid.isEmpty()) continue;
                String title = Song.str(item, "SONGNAME");
                if (title.isEmpty()) title = Song.str(item, "NAME");
                int durationMs = item.optInt("DURATION", 0) * 1000;
                if (durationMs <= 0) durationMs = item.optInt("DURATIONMS", 0);
                result.add(new Track(rid, title, Song.str(item, "ARTIST"),
                        Song.str(item, "ALBUM"), durationMs));
            }
        } catch (Exception e) {
            Log.w(TAG, "search parse failed: " + e.getMessage());
        }
        return result;
    }

    /**
     * Turns a known {@code rid} into a direct audio URL, trying the quality ladder in order.
     *
     * <p>Fails fast: an HTTP error from the gateway means the request itself was rejected, so
     * walking the remaining qualities (and then the retry pass) would only burn the router's
     * budget to reach the same answer. Only an empty body with a 2xx is worth another quality.</p>
     *
     * @throws IOException when the gateway rejects the request or returns no usable link
     */
    public static String resolveById(String rid) throws IOException {
        return resolveById(rid, false);
    }

    /**
     * Same ladder, with the choice of direction.
     *
     * @param cheapFirst start at the lowest bitrate (trial / degraded pass) instead of the best
     *                   one. Both orders stop at the first working step, so neither walks the
     *                   whole ladder on a working track.
     */
    public static String resolveById(String rid, boolean cheapFirst) throws IOException {
        if (rid == null || rid.trim().isEmpty()) throw new IOException("缺少酷我 rid");
        String clean = rid.trim();
        String[] ladder = cheapFirst ? TRIAL_FORMATS : FORMATS;
        IOException last = null;
        for (String format : ladder) {
            try {
                String url = requestLink(clean, format);
                if (url != null && !url.isEmpty()) {
                    Log.i(TAG, "rid=" + clean + " format=" + format
                            + (cheapFirst ? " (trial)" : "") + " -> " + shortUrl(url));
                    return url;
                }
            } catch (HttpStatusException e) {
                // 404/403/5xx is a request-level rejection: no lower quality will help.
                Log.w(TAG, "gateway rejected rid=" + clean + " format=" + format
                        + " status=" + e.code);
                throw e;
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("酷我未返回可用直链");
    }

    /** Convenience chain: search by name, pick the best hit, return its URL. */
    public static String resolve(String keyword) throws IOException {
        List<Track> tracks = search(keyword);
        if (tracks.isEmpty()) throw new IOException("酷我搜索无结果");
        IOException last = null;
        for (int i = 0; i < Math.min(3, tracks.size()); i++) {
            try {
                return resolveById(tracks.get(i).rid);
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("酷我无可用直链");
    }

    /**
     * Builds the cleartext query that gets encrypted.
     *
     * <p>Field set and order follow the reference implementation exactly
     * ({@code type=convert_url2&br=<bitrate>&format=<mime>&sig=0&rid=<rid>}). Earlier builds sent
     * a longer self-assembled field list and the gateway answered HTTP 404, so the order and the
     * presence of {@code sig=0} matter: keep this string identical to the reference.</p>
     */
    static String buildQuery(String rid, String format) {
        return "type=convert_url2&br=" + bitrateFor(format)
                + "&format=" + formatFor(format)
                + "&sig=0&rid=" + rid
                + "&source=" + SOURCE_ID
                + "&user=0&loginUid=";
    }

    /**
     * Bitrate ids as the gateway spells them. The captured client asks for {@code br=48}, which is
     * the low-bitrate AAC stream; the 128k/192k/320k ids remain as fallbacks.
     */
    static String bitrateFor(String format) {
        if ("48".equals(format)) return "48";
        if ("320kmp3".equals(format)) return "320kmp3";
        if ("192kmp3".equals(format)) return "192kmp3";
        return "128kmp3";
    }

    /** Container preference per quality step; the captured client asks for aac. */
    static String formatFor(String format) {
        if ("48".equals(format)) return "aac";
        return "mp3|aac";
    }

    /**
     * One encrypted round trip; returns the raw {@code url} field or {@code null}.
     *
     * <p>Built to match the captured client request byte for byte:</p>
     * <ul>
     *   <li>plain {@code http://}, no TLS;</li>
     *   <li>{@code ?f=kuwo&q=<base64>} with the Base64 <b>left raw</b>: the capture shows
     *       {@code /} and {@code +} unescaped inside the query and the server answers 200.
     *       Percent-encoding {@code +} as {@code %2B} (or letting it become a space) makes the
     *       gateway fail to decrypt the payload and answer 404;</li>
     *   <li>only {@code User-Agent: okhttp/5.1.0} - no Referer, no Icy header on this hop.</li>
     * </ul>
     */
    private static String requestLink(String rid, String format) throws IOException {
        long started = android.os.SystemClock.elapsedRealtime();
        String plain = buildQuery(rid, format);
        long t0 = android.os.SystemClock.elapsedRealtime();
        String q = KuwoDES.encrypt(plain);
        long encryptMs = android.os.SystemClock.elapsedRealtime() - t0;
        // Do NOT re-encode q: '+' and '/' stay literal, exactly as the captured request sends it.
        String url = MOBI_URL + "?f=kuwo&q=" + q;
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", MOBILE_UA);
        headers.put("Accept-Encoding", "gzip");
        String body;
        long t1 = android.os.SystemClock.elapsedRealtime();
        try {
            Http.Response response = Http.request(url, null, true, CONNECT_MS, READ_MS,
                    512 * 1024, headers, null);
            long httpMs = android.os.SystemClock.elapsedRealtime() - t1;
            // Stage timing is logged for every attempt: the race budget is decided by these
            // numbers, so a regression must be visible in logcat without any extra tooling.
            Log.i(TAG, "gateway rid=" + rid + " format=" + format
                    + " http=" + response.code + " httpMs=" + httpMs + " encryptMs=" + encryptMs
                    + " qLen=" + q.length() + " body=" + preview(response.body));
            if (!response.isOk()) throw new HttpStatusException(response.code);
            body = response.body;
        } catch (HttpStatusException e) {
            throw e;
        } catch (IOException e) {
            Log.w(TAG, "gateway rid=" + rid + " network error after "
                    + (android.os.SystemClock.elapsedRealtime() - t1) + "ms: " + e.getMessage());
            throw e;
        } catch (Exception e) {
            throw new IOException("酷我网关请求失败：" + messageOf(e));
        }
        String extracted = extractUrl(body);
        Log.i(TAG, "gateway rid=" + rid + " totalMs="
                + (android.os.SystemClock.elapsedRealtime() - started)
                + " url=" + (extracted == null ? "none" : "ok"));
        return extracted;
    }

    /**
     * Kept for compatibility with the 3.3.1 diagnostics, but deliberately a no-op now.
     *
     * <p>Percent-encoding the Base64 payload used to look "correct" and actually broke the
     * request: the captured traffic sends {@code +} and {@code /} literally.</p>
     */
    static String encodeBase64ForQuery(String base64) {
        return base64 == null ? "" : base64;
    }

    /**
     * A request-level rejection from the gateway (HTTP 4xx/5xx).
     *
     * <p>Separated from a plain {@link IOException} so callers can stop instead of walking a
     * quality ladder that cannot possibly succeed.</p>
     */
    static final class HttpStatusException extends IOException {
        final int code;

        HttpStatusException(int code) {
            super("酷我网关 HTTP " + code);
            this.code = code;
        }
    }

    /**
     * Pulls the audio address out of the gateway reply.
     *
     * <p>The reply is JSON whose string values are double-escaped in places, so {@code &} arrives
     * as the six characters {@code \u0026}. Both that literal and a real backslash-escape are
     * turned back into a plain ampersand, which is what makes the signed CDN query valid.</p>
     */
    /**
     * Extensions this app can never play, no matter which endpoint minted the link.
     *
     * <p>Kuwo serves its lossless tier as {@code .mflac} / {@code .mgg}, an encrypted container
     * that only its own client can open; handing one to MediaPlayer produces a silent failure that
     * looks exactly like a dead link. Lossless is therefore never requested, and any URL that still
     * comes back in those formats is rejected here: this is the single choke point every link
     * passes through, so one guard protects every caller.</p>
     */
    private static final String[] ENCRYPTED_EXTENSIONS = {".mflac", ".mgg", ".mggl", ".flac"};

    /** {@code true} when the URL points at a container this app cannot decode. */
    static boolean isUnplayableFormat(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        for (String ext : ENCRYPTED_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        // A query parameter can carry the format too ("&f=flac", "&format$flac").
        return url.contains("f=flac") || url.contains("format$flac");
    }

    static String extractUrl(String body) {
        if (body == null) return null;
        String json = unescapeAmpersands(normaliseKuwoJson(body));
        try {
            JSONObject root = new JSONObject(json);
            String value = Song.str(root, "url");
            if (value.isEmpty()) {
                JSONObject data = root.optJSONObject("data");
                if (data != null) value = Song.str(data, "url");
            }
            if (value.isEmpty()) return null;
            value = unescapeAmpersands(value).replace("\\/", "/");
            if (isUnplayableFormat(value)) {
                Log.w(TAG, "rejecting encrypted lossless link: " + shortUrl(value));
                return null;
            }
            return value;
        } catch (Exception e) {
            // Not JSON (a wrapped callback body, for instance): fall back to a plain regex.
            Matcher m = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
            if (!m.find()) return null;
            String value = unescapeAmpersands(m.group(1)).replace("\\/", "/");
            if (isUnplayableFormat(value)) {
                Log.w(TAG, "rejecting encrypted lossless link (regex path): " + shortUrl(value));
                return null;
            }
            return value;
        }
    }

    static String unescapeAmpersands(String value) {
        if (value == null) return "";
        return value.replace("\\u0026", "&").replace("\\u002F", "/").replace("\\/", "/");
    }

    /**
     * Kuwo's web-2013 search reply is not strict JSON: a few string values end with a stray
     * apostrophe ({@code "NAME":"xxx"'} or {@code "SONGNAME":"xxx"'}). Dropping that quote keeps
     * the payload parseable without hand-writing a parser.
     */
    static String normaliseKuwoJson(String body) {
        String text = body.trim();
        int start = text.indexOf('{');
        if (start < 0) return text;
        text = text.substring(start);
        if (!text.endsWith("}")) {
            int end = text.lastIndexOf('}');
            if (end > 0) text = text.substring(0, end + 1);
        }
        return text.replaceAll("\"'([,}\\]])", "\"$1");
    }

    /**
     * Headers the audio CDN request used in the capture, so MediaPlayer and the duration probe
     * send the same identity the real client sends.
     *
     * <p>The captured audio request (to {@code kw-lv.kuwo.cn}) carries exactly:
     * {@code Icy-MetaData: 1}, {@code Accept-Encoding: identity}, a Dalvik User-Agent and
     * {@code Connection: Keep-Alive} - note the capital D in {@code Icy-MetaData}, and note that
     * there is <b>no Referer</b>.</p>
     */
    public static Map<String, String> playbackHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(ICY_HEADER, "1");
        headers.put("Accept-Encoding", "identity");
        headers.put("User-Agent", playbackUserAgent());
        headers.put("Connection", "Keep-Alive");
        return headers;
    }

    /** Dalvik User-Agent in the captured form; the exact model string is irrelevant to the CDN. */
    static String playbackUserAgent() {
        String model = android.os.Build.MODEL == null ? "Android" : android.os.Build.MODEL.trim();
        String build = android.os.Build.DISPLAY == null ? "REL" : android.os.Build.DISPLAY.trim();
        int sdk = android.os.Build.VERSION.SDK_INT;
        return "Dalvik/2.1.0 (Linux; U; Android " + sdk + "; " + model + " Build/" + build + ")";
    }

    /** First 300 characters of a response body, for diagnosing a non-2xx reply. */
    private static String preview(String body) {
        if (body == null) return "<null>";
        String flat = body.replace('\n', ' ').replace('\r', ' ').trim();
        if (flat.isEmpty()) return "<empty>";
        return flat.length() <= 300 ? flat : flat.substring(0, 300) + "…";
    }

    private static String messageOf(Throwable t) {
        if (t == null) return "未知错误";
        String message = t.getMessage();
        return message == null ? t.getClass().getSimpleName() : message;
    }

    private static String shortUrl(String url) {
        int index = url.indexOf('?');
        return index < 0 ? url : url.substring(0, index) + "?…";
    }
}
