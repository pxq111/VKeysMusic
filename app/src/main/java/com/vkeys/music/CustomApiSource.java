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
 * One user-supplied or preset aggregation endpoint, raced alongside the built-in sources.
 *
 * <p>Every public music API eventually rots, and this app has already lost one to an unreachable
 * host. Rather than betting the whole 酷我 source on any single provider, the user can point this
 * at their own deployment ({@code http://127.0.0.1:7002}), or pick one of the presets measured to
 * work in {@link ApiPresets}, and it takes part in the same concurrent race: whichever answers
 * first with a playable link wins.</p>
 *
 * <p>The shape of such endpoints is not standardised, so the request shape is chosen by the
 * entry's {@link ApiPresets.Dialect} — measured, not guessed:</p>
 *
 * <ol>
 *   <li><b>GDStudio</b> — {@code ?types=search&source=netease&name=…} answers with a bare array,
 *       then {@code ?types=url&source=netease&id=…&br=320} mints the link. The {@code Referer}
 *       of its own web player is required.</li>
 *   <li><b>Action</b> — {@code ?action=search&type=music&keyword=…} then
 *       {@code ?action=music_url&music_id=<id>}. The documented apizero-style shape.</li>
 *   <li><b>Meting</b> — {@code ?server=&type=search&id=…} then {@code ?type=url&id=…}.</li>
 *   <li><b>Random</b> — no search: every call draws one random track that may or may not carry a
 *       {@code url} (measured: 3 of 20 draws). Used by 试试运气 only.</li>
 * </ol>
 *
 * <p>Quality is pinned to 320k then standard and <b>never</b> lossless: the lossless tier is an
 * encrypted container this app cannot decode, so requesting it could only waste a round trip. Any
 * link that still arrives in an encrypted format is dropped by
 * {@link KuwoParser#isUnplayableFormat}.</p>
 *
 * <h3>Measured behaviour that the code works around</h3>
 *
 * <ul>
 *   <li><b>GDStudio answers 503 under load while being perfectly healthy.</b> A single 503 is
 *       not a verdict: the search is retried twice with a short pause, which turned 503 into a
 *       full result list in 3 of 5 measured attempts.</li>
 *   <li><b>随机酷我 returns {@code "url":""} in most draws.</b> The JSON is always 200 with a real
 *       song name and cover, so the only usable outcome is a non-empty url; the link step
 *       therefore samples a handful of draws rather than trusting one.</li>
 * </ul>
 */
public class CustomApiSource extends MusicSource {
    private static final String TAG = "VKeysCustomApi";
    private static final String PREFS = "custom_api";
    /** Legacy single-address key, migrated (and kept in sync) so an older build still works. */
    static final String KEY_BASE = "base_url";
    /** Which presets the user has switched on: a comma-separated list of {@link ApiPresets} ids. */
    static final String KEY_PRESETS = "presets";
    static final String KEY_PRESET = "preset";

    static final String GD_REFERER = "https://music.gdstudio.xyz/";

    /** High first for GDStudio (name search agrees with the track), standard afterwards. */
    private static final String[] GD_BR = {"320", "128"};
    /** Standard first elsewhere: it exists for nearly every track, so it is the cheapest win. */
    private static final String[] QUALITIES = {"h", "p"};

    private static final int CONNECT_MS = 1500;
    private static final int READ_MS = 2600;
    /** The search hop is the slow one on GDStudio (measured 0.5-4.8s). */
    private static final int SEARCH_READ_MS = 3500;
    private static final int MAX_CANDIDATES = 2;
    /** GDStudio's 503 is load shedding, not an outage: two extra attempts cover most of it. */
    private static final int SEARCH_ATTEMPTS = 3;
    private static final long RETRY_PAUSE_MS = 220L;
    /** Draws per call for the random endpoint; 3 of 20 draws carried a link. */
    private static final int RANDOM_DRAWS = 6;

    private static final int TEST_CONNECT_MS = 4000;
    private static final int TEST_READ_MS = 6000;

    private final String baseUrl;
    private final ApiPresets.Dialect dialect;
    private final ApiPresets.Mode mode;
    /** Catalogue the GDStudio preset asks for; ignored by the other dialects. */
    private final String gdSource;
    private final String presetId;

    public CustomApiSource(ApiPresets.Preset preset) {
        super(sourceId(preset), preset.name, preset.summary, false, false);
        this.presetId = preset.id;
        this.baseUrl = normalise(preset.baseUrl);
        this.dialect = preset.dialect;
        this.mode = preset.mode;
        this.gdSource = "gdstudio_joox".equals(preset.id) ? "joox" : "netease";
    }

    /** A user-entered address: no preset, so the request shape is negotiated at runtime. */
    public CustomApiSource(String baseUrl, ApiPresets.Dialect dialect) {
        super(sourceId(null), "自定义 API",
                "用户自建的聚合接口，与内置音源一起竞速", false, false);
        this.presetId = null;
        this.baseUrl = normalise(baseUrl);
        this.dialect = dialect == null ? ApiPresets.Dialect.Action : dialect;
        this.mode = ApiPresets.Mode.SEARCH_THEN_LINK;
        this.gdSource = "netease";
    }

    /** Legacy constructor kept for callers that only have an address. */
    public CustomApiSource(String baseUrl) {
        this(baseUrl, ApiPresets.Dialect.Action);
    }

    private static String sourceId(ApiPresets.Preset preset) {
        return preset == null ? "custom_api" : "custom_api_" + preset.id;
    }

    // ---------------------------------------------------------------------------------
    // MusicSource
    // ---------------------------------------------------------------------------------

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return name;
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
        if (urls.isEmpty()) throw new IOException(name + " 无可用直链");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song == null) throw new IOException("没有歌曲信息");
        if (baseUrl.isEmpty()) throw new IOException("未配置 " + name);
        if (mode == ApiPresets.Mode.RANDOM_LINK) {
            // A random draw can never be matched to a requested song with confidence, so it is
            // not allowed to feed the race. 试试运气 is the only caller that wants it.
            throw new IOException(name + " 只能随机播放，不参与匹配");
        }
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) throw new IOException("缺少歌名，无法查询 " + name);

        JSONArray hits = search(keyword);
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < hits.length() && urls.size() < MAX_CANDIDATES; i++) {
            JSONObject hit = hits.optJSONObject(i);
            if (hit == null || !matches(song, hit)) continue;
            String direct = Song.str(hit, "url");
            if (!direct.isEmpty()) {
                String ok = acceptable(direct);
                if (!ok.isEmpty()) urls.add(ok);
                continue;
            }
            String id = idOf(hit);
            if (id.isEmpty()) continue;
            String minted = mintUrl(id);
            if (!minted.isEmpty()) urls.add(minted);
        }
        if (urls.isEmpty()) throw new IOException(name + " 无匹配结果");
        return urls;
    }

    /**
     * Trial pass: same query, lowest quality, and the link step is retried once. Reached only when
     * the strict pass produced nothing, so anything the endpoint will still serve is worth having.
     */
    @Override
    public List<String> trialCandidates(Song song) throws Exception {
        if (baseUrl.isEmpty() || song == null || mode == ApiPresets.Mode.RANDOM_LINK) {
            return new ArrayList<>();
        }
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) return new ArrayList<>();
        List<String> urls = new ArrayList<>();
        JSONArray hits = search(keyword);
        for (int i = 0; i < hits.length() && urls.size() < 1; i++) {
            JSONObject hit = hits.optJSONObject(i);
            if (hit == null || !matches(song, hit)) continue;
            String direct = acceptable(Song.str(hit, "url"));
            if (!direct.isEmpty()) {
                urls.add(direct);
                continue;
            }
            String id = idOf(hit);
            if (id.isEmpty()) continue;
            String minted = mintUrl(id);
            if (!minted.isEmpty()) urls.add(minted);
        }
        return urls;
    }

    // ---------------------------------------------------------------------------------
    // Request shapes
    // ---------------------------------------------------------------------------------

    /** Search hop, retried because a 503 from GDStudio means "busy", not "gone". */
    private JSONArray search(String keyword) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= SEARCH_ATTEMPTS; attempt++) {
            try {
                JSONArray hits = switch (dialect) {
                    case GDStudio -> searchGdStudio(keyword);
                    case Meting -> searchMeting(keyword);
                    case Action -> searchAction(keyword);
                };
                if (hits.length() > 0) return hits;
            } catch (IOException e) {
                last = e;
                Log.i(TAG, name + " search attempt " + attempt + " failed: " + e.getMessage());
            }
            if (attempt < SEARCH_ATTEMPTS) {
                try {
                    Thread.sleep(RETRY_PAUSE_MS * attempt);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (last != null) throw last;
        return new JSONArray();
    }

    private JSONArray searchGdStudio(String keyword) throws IOException {
        String url = baseUrl + separator() + "types=search&source=" + gdSource
                + "&name=" + encode(keyword) + "&count=10";
        String body = Http.getJson(url, GD_REFERER, null, CONNECT_MS, SEARCH_READ_MS);
        return unwrapArray(body);
    }

    private JSONArray searchMeting(String keyword) throws IOException {
        // Meting has no keyword search of its own; a Meting instance mirrors NetEase's
        // /api/search?keywords= shape when it exposes one.
        String url = baseUrl + separator() + "server=netease&type=search&id=" + encode(keyword);
        String body = Http.getJson(url, "", null, CONNECT_MS, SEARCH_READ_MS);
        return unwrapArray(body);
    }

    private JSONArray searchAction(String keyword) throws IOException {
        String url = baseUrl + separator()
                + "action=search&type=music&size=10&keyword=" + encode(keyword);
        String body = Http.getJson(url, "", null, CONNECT_MS, SEARCH_READ_MS);
        try {
            JSONObject root = new JSONObject(body);
            JSONArray data = firstArray(root, "data", "result", "songs", "list");
            if (data != null) return data;
            JSONObject dataObject = root.optJSONObject("data");
            if (dataObject != null) {
                JSONArray nested = firstArray(dataObject, "songs", "list", "result", "data");
                if (nested != null) return nested;
            }
        } catch (Exception e) {
            Log.i(TAG, "action-style search body not an object: " + e.getMessage());
        }
        return unwrapArray(body);
    }

    /** Bare array, or an object wrapping one, which is what several instances answer with. */
    private JSONArray unwrapArray(String body) {
        String text = body == null ? "" : body.trim();
        if (text.isEmpty()) return new JSONArray();
        try {
            if (text.startsWith("[")) return new JSONArray(text);
            JSONObject root = new JSONObject(text);
            JSONArray data = firstArray(root, "data", "result", "songs", "list");
            return data == null ? new JSONArray() : data;
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    /** Mints a playable URL for one id, trying the quality ladder. */
    private String mintUrl(String id) {
        if (dialect == ApiPresets.Dialect.GDStudio) {
            for (String br : GD_BR) {
                String minted = acceptable(extractFromResponse(baseUrl + separator()
                        + "types=url&source=" + gdSource + "&id=" + encode(id) + "&br=" + br,
                        GD_REFERER));
                if (!minted.isEmpty()) {
                    Log.i(TAG, "minted id=" + id + " br=" + br);
                    return minted;
                }
            }
            return "";
        }
        for (String quality : QUALITIES) {
            String action = acceptable(extractFromResponse(baseUrl + separator()
                    + "action=music_url&music_id=" + encode(id) + "&quality=" + quality, ""));
            if (!action.isEmpty()) {
                Log.i(TAG, "minted id=" + id + " quality=" + quality);
                return action;
            }
            String meting = acceptable(extractFromResponse(baseUrl + separator()
                    + "type=url&id=" + encode(id), ""));
            if (!meting.isEmpty()) {
                Log.i(TAG, "minted (meting) id=" + id);
                return meting;
            }
        }
        return "";
    }

    /**
     * Calls one URL and digs a playable link out of whatever the endpoint answered: JSON
     * ({@code url}, {@code data.url}, {@code data[0].url}) or a bare {@code http…} body, which is
     * what a Meting instance returns once its redirect is followed.
     */
    private String extractFromResponse(String url, String referer) {
        try {
            Http.Response response = Http.request(url, referer, true, CONNECT_MS, READ_MS,
                    512 * 1024);
            if (response.isRedirect()) {
                return acceptable(Http.absolute(url, response.location));
            }
            if (response.isAudio() && response.url != null) {
                // The hop was itself the media (a Meting url call answers with the stream).
                return acceptable(response.url);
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

    /**
     * 试试运气: one random track from a random-draw endpoint.
     *
     * <p>Draws are sampled because most of them come back with {@code "url":""} — the endpoint
     * always answers 200 with a real name and cover, so an empty url is the only signal that the
     * draw was not usable. Returns null when every draw was empty.</p>
     *
     * @param baseUrl the random endpoint, e.g. {@code https://api.brtl.cn/api/randomkuwo}
     */
    static RandomTrack randomTrack(String baseUrl) {
        String base = normalise(baseUrl);
        if (base.isEmpty()) return null;
        for (int i = 0; i < RANDOM_DRAWS; i++) {
            try {
                String body = Http.getJson(base, "", null, TEST_CONNECT_MS, TEST_READ_MS);
                JSONObject root = new JSONObject(body.trim());
                JSONObject data = root.optJSONObject("data");
                if (data == null) continue;
                String url = Song.str(data, "url");
                if (url.isEmpty() || KuwoParser.isUnplayableFormat(url)) continue;
                String title = Song.str(data, "name");
                if (title.isEmpty()) continue;
                String singer = Song.str(data, "singer");
                String cover = Song.str(data, "image");
                Log.i(TAG, "random draw " + (i + 1) + " carried a link");
                return new RandomTrack(title, singer, cover, url);
            } catch (Exception e) {
                Log.i(TAG, "random draw failed: " + e.getMessage());
            }
        }
        return null;
    }

    /** A track handed out by a random-draw endpoint. */
    static final class RandomTrack {
        final String title;
        final String singer;
        final String cover;
        final String url;

        RandomTrack(String title, String singer, String cover, String url) {
            this.title = title;
            this.singer = singer;
            this.cover = cover;
            this.url = url;
        }
    }

    // ---------------------------------------------------------------------------------
    // Matching and helpers
    // ---------------------------------------------------------------------------------

    private static String idOf(JSONObject hit) {
        return firstNonEmpty(hit, "rid", "id", "music_id", "songid", "url_id");
    }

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
            if (artists != null) artist = joinNames(artists);
        }
        if (artist.isEmpty()) artist = Song.str(hit, "singer");
        String album = Song.str(hit, "album");
        int duration = hit.optInt("duration", hit.optInt("interval", 0));
        int durationMs = duration > 0 ? duration * 1000 : 0;
        int score = SongMatch.score(song, title, artist, album, durationMs);
        return score >= SongMatch.THRESHOLD;
    }

    /** {@code ["周杰伦","方文山"]} → {@code "周杰伦 / 方文山"} (plain strings, not objects). */
    private static String joinNames(JSONArray array) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (item == null) continue;
            String name = item instanceof JSONObject
                    ? firstNonEmpty((JSONObject) item, "name", "title") : String.valueOf(item);
            if (!name.trim().isEmpty()) names.add(name.trim());
        }
        return String.join(" / ", names);
    }

    private static JSONArray firstArray(JSONObject root, String... keys) {
        for (String key : keys) {
            JSONArray array = root.optJSONArray(key);
            if (array != null) return array;
        }
        return null;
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
    // Stored configuration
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

    /** Preset ids the user has switched on, in declaration order. */
    static List<String> storedPresetIds(Context context) {
        List<String> ids = new ArrayList<>();
        if (context == null) return ids;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_PRESETS, "");
        for (ApiPresets.Preset preset : ApiPresets.ALL) {
            if (("," + raw + ",").contains("," + preset.id + ",")) ids.add(preset.id);
        }
        return ids;
    }

    static boolean isPresetEnabled(Context context, String presetId) {
        return storedPresetIds(context).contains(presetId);
    }

    static void setPresetEnabled(Context context, String presetId, boolean enabled) {
        if (context == null || ApiPresets.byId(presetId) == null) return;
        List<String> ids = storedPresetIds(context);
        ids.remove(presetId);
        if (enabled) ids.add(presetId);
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PRESETS, String.join(",", ids)).apply();
    }

    /** The custom address the user typed, or "" when none is set. */
    static String storedBaseUrl(Context context) {
        if (context == null) return "";
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return normalise(prefs.getString(KEY_BASE, ""));
    }

    /** The request shape last chosen for the custom address; Action by default. */
    static ApiPresets.Dialect storedPresetDialect(Context context) {
        if (context == null) return ApiPresets.Dialect.Action;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_PRESET, "");
        if ("gdstudio".equals(raw)) return ApiPresets.Dialect.GDStudio;
        if ("meting".equals(raw)) return ApiPresets.Dialect.Meting;
        return ApiPresets.Dialect.Action;
    }

    static void savePresetDialect(Context context, ApiPresets.Dialect dialect) {
        if (context == null) return;
        String raw = dialect == ApiPresets.Dialect.GDStudio ? "gdstudio"
                : dialect == ApiPresets.Dialect.Meting ? "meting" : "action";
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PRESET, raw).apply();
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

    /** Everything the settings page should show as "in play", in a stable order. */
    static String summary(Context context) {
        List<String> parts = new ArrayList<>();
        for (String id : storedPresetIds(context)) {
            ApiPresets.Preset preset = ApiPresets.byId(id);
            if (preset != null) parts.add(preset.name);
        }
        String custom = storedBaseUrl(context);
        if (!custom.isEmpty()) parts.add("自定义 " + custom);
        return parts.isEmpty() ? "" : String.join(" · ", parts);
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
     * One probe of one endpoint, judged together with a real search and link step when possible.
     *
     * <p>A plain "did it answer 200" check would be wrong on both sides of this problem, which is
     * why several things are checked together:</p>
     *
     * <ul>
     *   <li><b>Content, not just status.</b> A Cloudflare "origin down" page, a parked domain and
     *       a JSON error body all answer with a status line but none of them can serve a song.</li>
     *   <li><b>HTTP 503 with a valid body still counts.</b> GDStudio answers its search endpoint
     *       with 503 while returning correct results.</li>
     *   <li><b>A link, when the endpoint can produce one.</b> The strongest verdict available is a
     *       searched song turned into a playable URL for a well-known title.</li>
     * </ul>
     */
    static TestResult testConnection(Context context, ApiPresets.Preset preset) {
        if (preset == null) return new TestResult(false, "未知预设");
        CustomApiSource source = new CustomApiSource(preset);
        return source.probe();
    }

    static TestResult testConnection(String rawBaseUrl, ApiPresets.Dialect dialect) {
        return new CustomApiSource(rawBaseUrl, dialect).probe();
    }

    /** Searches for a well-known title and, where possible, mints a link from it. */
    private TestResult probe() {
        if (baseUrl.isEmpty()) return new TestResult(false, "接口不可用，请检查地址");
        try {
            JSONArray hits = search("晴天");
            if (hits.length() == 0) {
                return new TestResult(false, name + "：能连上但没有搜到结果");
            }
            String id = "";
            for (int i = 0; i < hits.length() && id.isEmpty(); i++) {
                JSONObject hit = hits.optJSONObject(i);
                if (hit != null) {
                    String direct = acceptable(Song.str(hit, "url"));
                    if (!direct.isEmpty()) return new TestResult(true, name + "：搜索+直链可用");
                    id = idOf(hit);
                }
            }
            if (id.isEmpty()) {
                return new TestResult(true, name + "：搜索可用，结果里没有可用的 id");
            }
            String minted = mintUrl(id);
            if (!minted.isEmpty()) return new TestResult(true, name + "：搜索+直链可用");
            return new TestResult(true, name + "：搜索可用，但这次没拿到直链");
        } catch (Exception e) {
            Log.w(TAG, "probe failed: " + e.getMessage());
            return new TestResult(false, name + "：接口不可用，请检查地址");
        }
    }
}
