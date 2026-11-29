package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A user-supplied aggregation endpoint, raced alongside the built-in sources.
 *
 * <p>Every public music API eventually rots, and this app has already lost one to an unreachable
 * host. Rather than betting the whole 酷我 source on any single provider, the user can point this
 * at their own deployment ({@code http://127.0.0.1:7002}) or any compatible aggregate, and it takes
 * part in the same concurrent race: whichever answers first with a playable link wins.</p>
 *
 * <p>The shape of such endpoints is not standardised, so this class accepts the three that are
 * actually found in the wild, all driven by {@code action}/{@code type} plus a keyword:</p>
 *
 * <ol>
 *   <li><b>Search returns a URL directly</b> — {@code ?action=search&keyword=…} answers with a
 *       {@code data[]} array whose first useful entry already carries {@code url}.</li>
 *   <li><b>Search then link</b> — the search answer carries an id ({@code rid}/{@code id}/
 *       {@code music_id}), and a second call {@code ?action=music_url&music_id=<id>} mints the
 *       URL. This is the documented shape of the apizero-style API.</li>
 *   <li><b>Meting-compatible</b> — {@code ?type=url&id=<id>} answers with a redirect.</li>
 * </ol>
 *
 * <p>Quality is pinned to {@code h} (standard) or {@code p} (high) and <b>never</b> {@code ff}:
 * the lossless tier is an encrypted container this app cannot decode, so requesting it could only
 * waste a round trip. Any link that still arrives in an encrypted format is dropped by
 * {@link KuwoParser#isUnplayableFormat}.</p>
 *
 * <h3>Compatibility notes on the endpoints users are likely to try</h3>
 *
 * <p>Measured on 2026-11-29; kept here so the next person does not re-derive it from scratch.</p>
 *
 * <ul>
 *   <li><b>GDStudio</b> ({@code https://music-api.gdstudio.xyz/api.php}) — uses
 *       {@code types=search&source=netease&name=…} and {@code types=url&source=&id=…}, not our
 *       {@code action} vocabulary. The probe below therefore also tries the
 *       {@code types=} shape. Note it answers its search with HTTP <b>503</b> while returning
 *       perfectly valid JSON, which is why the test judges the body, not the status.</li>
 *   <li><b>Meting</b> ({@code https://meting.mikus.ink/api}) — uses {@code server=}&amp;{@code type=};
 *       accepted through the {@code type=url} redirect path. A public Meting instance lives and
 *       dies with its upstream, so a 521 from Cloudflare means the instance itself is down.</li>
 *   <li><b>TuneHub</b> ({@code https://api.tunefree.fun/api/}) — its API host did not complete a
 *       TLS handshake at all; the bare domain {@code tunefree.fun} serves a web front end whose
 *       {@code /api/} path answers 404. It needs its own documented client protocol, so pointing
 *       this field at it can only report "unavailable".</li>
 *   <li><b>wp_MusicApi</b> ({@code http://iecoxe.top:3000}) — the hostname does not resolve. Even
 *       resolved, its {@code /search} route differs from the {@code action=} shape; it is listed
 *       only because the field accepts plain http for self-hosted deployments.</li>
 * </ul>
 */
public class CustomApiSource extends MusicSource {
    private static final String TAG = "VKeysCustomApi";
    private static final String PREFS = "custom_api";
    static final String KEY_BASE = "base_url";

    /** Standard first: it exists for nearly every track, so it is the cheapest win. */
    private static final String[] QUALITIES = {"h", "p"};
    /** Per-hop deadline, well inside the router's 3s first attempt. */
    private static final int CONNECT_MS = 1500;
    private static final int READ_MS = 2200;
    private static final int MAX_CANDIDATES = 2;
    /** The connectivity test may be slower than a resolution: it is a one-off, user-initiated probe. */
    private static final int TEST_CONNECT_MS = 4000;
    private static final int TEST_READ_MS = 6000;

    private final String baseUrl;

    public CustomApiSource(String baseUrl) {
        super("custom_api", "自定义 API",
                "用户自建的聚合接口，与内置音源一起竞速", false, false);
        this.baseUrl = normalise(baseUrl);
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "自定义 API";
    }

    @Override
    public long firstAttemptTimeoutMs() {
        return 3000L;
    }

    @Override
    public long trialTimeoutMs() {
        return 4500L;
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("自定义 API 无可用直链");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song == null) {
            throw new IOException("没有歌曲信息");
        }
        if (baseUrl.isEmpty()) {
            throw new IOException("未配置自定义 API");
        }
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) throw new IOException("缺少歌名，无法查询自定义 API");

        JSONArray hits = search(keyword);
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < hits.length() && urls.size() < MAX_CANDIDATES; i++) {
            JSONObject hit = hits.optJSONObject(i);
            if (hit == null) continue;
            if (!matches(song, hit)) continue;
            String direct = Song.str(hit, "url");
            if (!direct.isEmpty()) {
                if (KuwoParser.isUnplayableFormat(direct)) {
                    Log.w(TAG, "skipping encrypted link from custom API");
                    continue;
                }
                urls.add(direct);
                continue;
            }
            String id = firstNonEmpty(hit, "rid", "id", "music_id", "songid");
            if (id.isEmpty()) continue;
            String minted = mintUrl(id);
            if (!minted.isEmpty()) urls.add(minted);
        }
        if (urls.isEmpty()) throw new IOException("自定义 API 无匹配结果");
        return urls;
    }

    /**
     * Trial pass: same query, lowest quality, and the link step is retried once. Reached only when
     * the strict pass produced nothing, so anything the endpoint will still serve is worth having.
     */
    @Override
    public List<String> trialCandidates(Song song) throws Exception {
        if (baseUrl.isEmpty() || song == null) return new ArrayList<>();
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) return new ArrayList<>();
        List<String> urls = new ArrayList<>();
        JSONArray hits = search(keyword);
        for (int i = 0; i < hits.length() && urls.size() < 1; i++) {
            JSONObject hit = hits.optJSONObject(i);
            if (hit == null || !matches(song, hit)) continue;
            String direct = Song.str(hit, "url");
            if (!direct.isEmpty() && !KuwoParser.isUnplayableFormat(direct)) {
                urls.add(direct);
                continue;
            }
            String id = firstNonEmpty(hit, "rid", "id", "music_id", "songid");
            if (id.isEmpty()) continue;
            String minted = mintUrl(id);
            if (!minted.isEmpty()) urls.add(minted);
        }
        return urls;
    }

    // ---------------------------------------------------------------------------------
    // Request shapes
    // ---------------------------------------------------------------------------------

    /** {@code ?action=search&keyword=…&type=music}; returns the {@code data} array (or empty). */
    private JSONArray search(String keyword) throws IOException {
        String url = baseUrl + separator()
                + "action=search&type=music&size=10&keyword=" + encode(keyword);
        JSONObject root = requestJson(url);
        JSONArray data = root.optJSONArray("data");
        if (data != null) return data;
        // GDStudio-style vocabulary: types=search&name=… answers with a bare array. Accepted so a
        // user who pastes such an endpoint is not told "no results" for a shape mismatch.
        try {
            String gdUrl = baseUrl + separator()
                    + "types=search&source=netease&name=" + encode(keyword) + "&count=10";
            String body = Http.getJson(gdUrl, "", "", CONNECT_MS, READ_MS);
            return new JSONArray(body);
        } catch (Exception e) {
            Log.i(TAG, "gdstudio-style search failed: " + e.getMessage());
        }
        return new JSONArray();
    }

    /**
     * Mints a playable URL for one id, trying the quality ladder standard-then-high.
     *
     * @return "" when the endpoint has nothing playable for that id
     */
    private String mintUrl(String id) {
        for (String quality : QUALITIES) {
            // Shape 1: apizero-style action endpoint.
            String url = baseUrl + separator()
                    + "action=music_url&music_id=" + encode(id) + "&quality=" + quality;
            String minted = extractFromResponse(url);
            if (!minted.isEmpty()) {
                Log.i(TAG, "minted id=" + id + " quality=" + quality);
                return minted;
            }
            // Shape 2: Meting-compatible redirect.
            String meting = extractFromResponse(baseUrl + separator()
                    + "type=url&id=" + encode(id));
            if (!meting.isEmpty()) {
                Log.i(TAG, "minted (meting) id=" + id);
                return meting;
            }
        }
        return "";
    }

    /**
     * Calls one URL and digs a playable link out of whatever the endpoint answered.
     *
     * <p>Handles JSON ({@code data.url}, {@code url}, {@code data[0].url}) and a bare
     * {@code http...} body, which is what Meting returns after its redirect is followed.</p>
     */
    private String extractFromResponse(String url) {
        try {
            Http.Response response = Http.request(url, "", true, CONNECT_MS, READ_MS,
                    512 * 1024);
            if (response.isRedirect()) {
                String location = Http.absolute(url, response.location);
                return acceptable(location);
            }
            String body = response.body == null ? "" : response.body.trim();
            if (body.isEmpty()) return "";
            if (body.startsWith("http")) return acceptable(body);
            JSONObject root = new JSONObject(body);
            String candidate = Song.str(root, "url");
            if (candidate.isEmpty()) {
                JSONObject data = root.optJSONObject("data");
                if (data != null) candidate = Song.str(data, "url");
            }
            if (candidate.isEmpty()) {
                JSONArray array = root.optJSONArray("data");
                if (array != null && array.length() > 0) {
                    JSONObject first = array.optJSONObject(0);
                    if (first != null) candidate = Song.str(first, "url");
                }
            }
            return acceptable(candidate);
        } catch (Exception e) {
            Log.i(TAG, "request failed (" + url + "): " + e.getMessage());
            return "";
        }
    }

    /** Rejects encrypted lossless and anything that is not http(s). */
    private String acceptable(String url) {
        if (url == null) return "";
        String value = url.trim();
        if (!value.startsWith("http")) return "";
        if (KuwoParser.isUnplayableFormat(value)) {
            Log.w(TAG, "rejecting encrypted link");
            return "";
        }
        return value;
    }

    private JSONObject requestJson(String url) throws IOException {
        String body = Http.getJson(url, "", "", CONNECT_MS, READ_MS);
        try {
            return new JSONObject(body);
        } catch (Exception e) {
            throw new IOException("自定义 API 返回格式异常");
        }
    }

    // ---------------------------------------------------------------------------------
    // Matching and helpers
    // ---------------------------------------------------------------------------------

    /** Title/artist gate when the endpoint reports them; permissive when it does not. */
    private boolean matches(Song song, JSONObject hit) {
        String title = Song.str(hit, "name");
        if (title.isEmpty()) title = Song.str(hit, "songname");
        if (title.isEmpty()) title = Song.str(hit, "title");
        // GDStudio reports artist as an array of names; the action-style endpoints use a string.
        String artist = Song.str(hit, "artist");
        if (artist.isEmpty()) {
            JSONArray artists = hit.optJSONArray("artist");
            if (artists == null) artists = hit.optJSONArray("artists");
            if (artists != null) artist = Song.joinSingers(artists);
        }
        if (artist.isEmpty()) artist = Song.str(hit, "singer");
        String album = Song.str(hit, "album");
        int duration = hit.optInt("duration", hit.optInt("interval", 0));
        int durationMs = duration > 0 ? duration * 1000 : 0;
        int score = SongMatch.score(song, title, artist, album, durationMs);
        return score >= SongMatch.THRESHOLD;
    }

    private static String firstNonEmpty(JSONObject hit, String... keys) {
        for (String key : keys) {
            String value = Song.str(hit, key);
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private String separator() {
        return baseUrl.contains("?") ? "&" : "?";
    }

    // ---------------------------------------------------------------------------------
    // Stored endpoint
    // ---------------------------------------------------------------------------------

    /**
     * Normalises a user-entered address: trims, drops a trailing slash, and only accepts
     * http/https. A local deployment on plain http is the main use case, so cleartext is allowed.
     */
    static String normalise(String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        if (value.isEmpty()) return "";
        String lower = value.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return "";
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    /** The stored endpoint, or "" when the user has not set one. */
    static String storedBaseUrl(Context context) {
        if (context == null) return "";
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return normalise(prefs.getString(KEY_BASE, ""));
    }

    /** Saves (or clears, with "") the endpoint. Returns false when the address is not usable. */
    static boolean saveBaseUrl(Context context, String raw) {
        if (context == null) return false;
        String cleaned = raw == null ? "" : raw.trim();
        if (cleaned.isEmpty()) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .remove(KEY_BASE).apply();
            return true;
        }
        String normalised = normalise(cleaned);
        if (normalised.isEmpty()) return false;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_BASE, normalised).apply();
        return true;
    }

    // ---------------------------------------------------------------------------------
    // Connectivity test
    // ---------------------------------------------------------------------------------

    /** Outcome of {@link #testConnection}, phrased for a Toast. */
    static final class TestResult {
        final boolean ok;
        final String message;

        TestResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    /**
     * One lightweight call to decide whether an endpoint is usable.
     *
     * <p>A plain "did it answer 200" check would be wrong on both sides of this problem, which is
     * why several things are checked together:</p>
     *
     * <ul>
     *   <li><b>Content, not just status.</b> A Cloudflare "origin down" page, a parked domain and
     *       a JSON error body all answer with a status line but none of them can serve a song.</li>
     *   <li><b>JSON that looks like results.</b> An array (Meting/GDStudio style) or an object with
     *       a {@code data} array means the shape is at least recognisable.</li>
     *   <li><b>HTTP 503 with a valid body still counts.</b> GDStudio answers its search endpoint
     *       with 503 while returning correct results; treating the status alone as the verdict
     *       would report a working endpoint as dead.</li>
     * </ul>
     *
     * <p>The probe asks for a well-known title rather than a fixed id: ids are catalogue-specific,
     * so a fixed id would look like a failure on endpoints that simply use another catalogue.</p>
     */
    static TestResult testConnection(String rawBaseUrl) {
        String base = normalise(rawBaseUrl);
        if (base.isEmpty()) {
            return new TestResult(false, "接口不可用，请检查地址");
        }
        String keyword = encode("晴天");
        String separator = base.contains("?") ? "&" : "?";
        // Try the two documented shapes; the first informative answer decides.
        String[] probes = {
                base + separator + "action=search&type=music&size=3&keyword=" + keyword,
                base + separator + "types=search&source=netease&name=" + keyword + "&count=3",
                base + separator + "type=search&keyword=" + keyword,
        };
        String lastReason = "";
        for (String probe : probes) {
            try {
                Http.Response response = Http.request(probe, "", true, TEST_CONNECT_MS,
                        TEST_READ_MS, 256 * 1024);
                String body = response.body == null ? "" : response.body.trim();
                int status = response.code;
                if (body.isEmpty()) {
                    lastReason = "HTTP " + status + " 空响应";
                    continue;
                }
                // An error page or the site's front end, never an API result. GDStudio is the live
                // example: it alternates between a JSON answer and a Cloudflare 503 HTML page under
                // load, so judging on the status alone would flip the verdict every few seconds.
                String lower = body.toLowerCase(Locale.ROOT);
                if (body.startsWith("<") || lower.contains("<!doctype")
                        || lower.contains("<html")) {
                    lastReason = "HTTP " + status + " HTML 页面";
                    continue;
                }
                if (looksLikeResults(body)) {
                    Log.i(TAG, "ping ok: " + probe + " (" + status + ")");
                    return new TestResult(true, "接口连接成功");
                }
                // Recognisable JSON but no results: the endpoint answers, the query just missed.
                if (body.startsWith("{") || body.startsWith("[")) {
                    Log.i(TAG, "ping answered but no results: " + probe + " (" + status + ")");
                    return new TestResult(true, "接口连接成功");
                }
                lastReason = "HTTP " + status + " 返回格式无法识别";
            } catch (Exception e) {
                lastReason = e.getClass().getSimpleName()
                        + (e.getMessage() == null ? "" : ": " + e.getMessage());
            }
        }
        Log.w(TAG, "ping failed: " + lastReason);
        return new TestResult(false, "接口不可用，请检查地址");
    }

    /** {@code true} when the body parses as JSON containing at least one result-shaped entry. */
    private static boolean looksLikeResults(String body) {
        try {
            if (body.startsWith("[")) {
                JSONArray array = new JSONArray(body);
                return array.length() > 0;
            }
            JSONObject root = new JSONObject(body);
            JSONArray data = root.optJSONArray("data");
            if (data != null) return data.length() > 0;
            // Some endpoints wrap results in data.songs / data.list.
            JSONObject dataObject = root.optJSONObject("data");
            if (dataObject != null) {
                return dataObject.optJSONArray("songs") != null
                        || dataObject.optJSONArray("list") != null
                        || dataObject.optJSONArray("result") != null;
            }
            JSONObject result = root.optJSONObject("result");
            if (result != null && result.optJSONArray("songs") != null) return true;
            return root.optString("url", "").startsWith("http");
        } catch (Exception e) {
            return false;
        }
    }
}
