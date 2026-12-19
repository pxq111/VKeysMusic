package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bilibili audio source.
 *
 * <p>Pipeline:</p>
 * <ol>
 *   <li>Obtain the risk-control cookie pair ({@code buvid3}/{@code buvid4}) from the official
 *       fingerprint endpoint via {@link BiliCookieStore}. Without it the search API answers
 *       HTTP 412.</li>
 *   <li>{@code x/web-interface/search/type?search_type=video} for "title mainArtist".</li>
 *   <li>Reject every video whose own {@code duration} differs from the original track by more
 *       than the tolerance <em>before</em> fetching any stream. This is the cheap first half of
 *       the strict-duration contract; the router repeats the check against the real media
 *       duration in {@code MediaPlayer.onPrepared}.</li>
 *   <li>{@code x/web-interface/view} for the upload, then the part's cid from
 *       {@code pages[p-1]} — {@code p} comes from the hit's {@code ?p=} URL, defaulting to 1, so
 *       multi-part uploads address the right track instead of always part 1.</li>
 *   <li>Unsigned {@code x/player/playurl?qn=80&fnval=1&fnver=0&fourk=1&platform=html5
 *       &high_quality=1} (no WBI signature), taking {@code data.durl[0].url} — one complete
 *       progressive MP4 that MediaPlayer can seek in. If the CDN grants less than asked, the
 *       response's {@code quality} is logged and the stream is used as-is; if it fails, the
 *       ladder steps down 80 → 64 → 32 → 16.</li>
 *   <li>Hand the CDN URL to {@link LocalStreamProxy}, so MediaPlayer requests
 *       {@code http://127.0.0.1:<port>/stream/<id>} and <em>every</em> upstream hop — including
 *       redirects, HEAD probes and Range re-requests — carries the Referer, UA and full cookie
 *       set. MediaPlayer itself can only attach headers to its first request.</li>
 * </ol>
 *
 * <p>Failure policy: a 403/412 is reported immediately and once. The router then silently moves
 * to the next source. There is deliberately no tight retry loop, because hammering a risk-control
 * endpoint is what gets the device banned harder.</p>
 */
public class BilibiliMusicSource extends MusicSource {
    private static final String TAG = "VKeysBili";
    private static final String API = "https://api.bilibili.com";
    private static final String HOME = "https://www.bilibili.com/";
    private static final int MAX_CANDIDATES = 1;

    /**
     * Videos chosen by {@link BilibiliHeatSearch}, keyed by normalised title|artist.
     *
     * <p>When the catalogue has nothing (or only a 变调/剪辑版), the resolver runs the heat search
     * once and records the winner here. This source then opens that exact video instead of running
     * its own title/duration search — which would have to guess all over again, and would very
     * likely land on a different upload than the one the ranking picked.</p>
     */
    private static final java.util.Map<String, String> PREFERRED =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Records the heat-search winner for this song. */
    static void notePreferred(Song song, String bvid) {
        if (song == null || bvid == null || bvid.isEmpty()) return;
        if (PREFERRED.size() > 128) PREFERRED.clear();
        PREFERRED.put(preferredKey(song), bvid);
    }

    static String preferredBvid(Song song) {
        if (song == null) return "";
        String bvid = PREFERRED.get(preferredKey(song));
        return bvid == null ? "" : bvid;
    }

    /** True when this song already has a heat-search winner, so B站 should lead the pool. */
    static boolean hasPreferred(Song song) {
        return !preferredBvid(song).isEmpty();
    }

    private static String preferredKey(Song song) {
        return SongMatch.norm(song.title) + "|"
                + SongMatch.norm(SongMatch.mainArtist(song.artist));
    }
    /** Soft budget for stream lookups; the router kills the call at the first-attempt deadline. */
    private static final long BUDGET_MS = 2600L;
    /** Marker returned as the primary link so the fallback pass knows not to probe it. */
    private static final String PENDING_FALLBACK = "bilibili:fallback";

    /**
     * Quality ladder, best first. {@code qn} is Bilibili's own quality id: 80 is 1080P, 64 is
     * 720P, 32 is 480P and 16 is 360P.
     *
     * <p>Every rung is the same MP4 with the same audio track as far as MediaPlayer is concerned,
     * so stepping down costs a little picture quality on an audio-only player and buys a stream
     * that the CDN is actually willing to hand over. This is the "high quality -> standard ->
     * trial" ladder for this platform: rungs are tried in order, each with its own deadline, and
     * only when all of them fail does the source report failure.</p>
     */
    private static final int[] QUALITY_LADDER = {80, 64, 32, 16};

    /** Per-HTTP-hop deadline. The old 3.5s/4.5s pair let one stalled call eat the whole race. */
    private static final int CONNECT_MS = 2000;
    private static final int READ_MS = 2600;
    /** Deadline for the last rung, used by the router's trial pass. */
    private static final int TRIAL_CONNECT_MS = 2500;
    private static final int TRIAL_READ_MS = 3500;

    private final Context context;

    /**
     * The most specific reason the last attempt failed, e.g. "视频只有 3 个分P，没有第 5 P".
     *
     * <p>Carried out of {@link #openVideo} because that method only returns a URL or nothing; the
     * router's own message ("音轨获取失败") would hide a condition the user can actually act on.</p>
     */
    private volatile String lastError = "";

    public BilibiliMusicSource(Context context) {
        super("bilibili", "B站 音轨", "HTML5 单文件 mp4（720P+阶梯降级），2 秒时长强校验", false, false);
        this.context = context == null ? null : context.getApplicationContext();
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    /**
     * Looser than the catalogue sources on purpose.
     *
     * <p>A Bilibili upload routinely carries a spoken intro or an outro card, and trimming it is
     * not an option. With the 2-second tolerance the source used to inherit, those uploads were
     * rejected at the search stage and the pool fell through to Kugou — which is exactly why
     * Bilibili "almost never won". Six seconds still rejects a different edit or a medley, and the
     * player aligns lyrics to the real first vocal onset for every mismatched stream, so a short
     * intro does not shift the words.</p>
     */
    @Override
    public int durationToleranceMs() {
        return 6000;
    }

    @Override
    public String playbackLabel() {
        return "B站 音轨";
    }

    @Override
    public Map<String, String> playbackHeaders() {
        // Only used for the fallback path where the loopback proxy could not start.
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Referer", HOME);
        headers.put("Origin", "https://www.bilibili.com");
        if (context != null) {
            String cookie = BiliCookieStore.cookieHeader(context);
            if (!cookie.isEmpty()) headers.put("Cookie", cookie);
        }
        return headers;
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("没有时长匹配的 B 站音轨");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song.durationSec <= 0) {
            // Without a reference duration we cannot honour the contract, so stay out of the way
            // instead of risking a mismatched track and drifted lyrics.
            throw new IOException("缺少原曲时长，跳过 B 站");
        }
        if (context == null) throw new IOException("缺少 Context，跳过 B 站");

        String cookie = BiliCookieStore.cookieHeader(context);
        // A song picked from the Bilibili section of the search box already carries its bvid in
        // the mid; open exactly that video. Searching again would be slower and could land on a
        // different upload than the row the user tapped.
        String direct = song.mid.startsWith("bili:") ? song.mid.substring("bili:".length()) : "";
        if (!direct.isEmpty()) {
            return candidatesForPreferred(song, direct, cookie);
        }
        // Heat-search winner: open exactly that upload. A second search here would have to guess
        // again and could easily land on a different video than the one the ranking chose.
        String preferred = preferredBvid(song);
        if (!preferred.isEmpty()) {
            return candidatesForPreferred(song, preferred, cookie);
        }

        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        String searchUrl = API + "/x/web-interface/search/type?search_type=video&page=1&keyword="
                + Http.encode(keyword);
        JSONObject root = new JSONObject(Http.getJson(searchUrl, HOME, cookie, CONNECT_MS, READ_MS));
        if (root.optInt("code", -1) == -412) {
            // Refresh the fingerprint once, then give up. Repeating the same request would only
            // deepen the risk-control score for this device.
            BiliCookieStore.invalidate(context);
            cookie = BiliCookieStore.cookieHeader(context);
            root = new JSONObject(Http.getJson(searchUrl, HOME, cookie, CONNECT_MS, READ_MS));
            if (root.optInt("code", -1) == -412) {
                throw new IOException("B站风控 412，跳过");
            }
        }
        if (root.optInt("code", -1) != 0) {
            throw new IOException("B站搜索 " + root.optInt("code", -1));
        }
        JSONObject data = root.optJSONObject("data");
        JSONArray results = data == null ? null : data.optJSONArray("result");
        if (results == null || results.length() == 0) throw new IOException("B站无搜索结果");

        List<Video> matched = collectVideos(song, results);
        if (matched.isEmpty()) throw new IOException("B站无 2 秒内时长匹配的视频");

        long started = System.currentTimeMillis();
        List<String> urls = new ArrayList<>();
        lastError = "";
        for (int i = 0; i < matched.size() && urls.size() < MAX_CANDIDATES; i++) {
            // pagelist + playurl cost roughly 500ms per video; stop before the router's
            // deadline so whatever we already have is still returned instead of discarded.
            if (!urls.isEmpty() && System.currentTimeMillis() - started > BUDGET_MS) break;
            Video video = matched.get(i);
            // A multi-part upload carries its part number here; openVideo passes it down to the
            // cid lookup, which is what makes P2/P3 addressable instead of always P1.
            setPartNumber(video.part);
            // Walk the quality ladder inside this one video: a 1080P request that the CDN
            // declines must not cost us the 480P version of the very same upload.
            String routed = openVideo(video, cookie, QUALITY_LADDER, CONNECT_MS, READ_MS);
            if (!routed.isEmpty()) urls.add(routed);
        }
        if (urls.isEmpty()) {
            // Prefer the part-range message when that is what stopped us: it tells the user
            // something they can act on, unlike "音轨获取失败".
            throw new IOException(lastError.isEmpty() ? "B站音轨获取失败" : lastError);
        }
        return urls;
    }

    /**
     * Opens one already-chosen video (a heat-search winner) without searching again.
     *
     * <p>The duration on the song is the video's own, set by the resolver, so the strict duration
     * gate downstream compares like with like instead of rejecting the very video the ranking
     * picked because it happens to be 40 seconds longer than the studio cut.</p>
     */
    private List<String> candidatesForPreferred(Song song, String bvid, String cookie)
            throws Exception {
        Video video = new Video();
        video.bvid = bvid;
        video.title = song.title;
        video.durationMs = song.durationSec * 1000;
        setPartNumber(video.part);
        String routed = openVideo(video, cookie, QUALITY_LADDER, CONNECT_MS, READ_MS);
        if (routed.isEmpty()) {
            throw new IOException(lastError.isEmpty()
                    ? "B站热度视频取流失败 " + bvid : lastError);
        }
        Log.i(TAG, "heat-preferred " + bvid + " for 「" + song.title + "」");
        return java.util.Collections.singletonList(routed);
    }

    /**
     * Search, title gate and duration ranking, shared by every pass. Strict ranking is closest
     * duration first then most-viewed; the relaxed pass is handled separately.
     */
    private List<Video> collectVideos(Song song, JSONArray results) {
        List<Video> matched = new ArrayList<>();
        // Uploads the user rejected for this song. Filtered here — before any pagelist/playurl
        // round trip — so a rejected video is never even opened, while every OTHER video for the
        // same song, and every other song on B站, is searched normally.
        java.util.Set<String> rejected = context == null
                ? java.util.Collections.emptySet()
                : SourceBlacklist.blockedTrackIds(context, id, song);
        int expectedMs = song.durationSec * 1000;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String bvid = Song.str(item, "bvid");
            if (bvid.isEmpty()) continue;
            if (rejected.contains(bvid)) {
                Log.i(TAG, "skip user-rejected upload " + bvid);
                continue;
            }
            String title = SongMatch.stripMarkup(Song.str(item, "title"));
            int durationMs = SongMatch.parseDurationToMs(Song.str(item, "duration"));
            // Video titles wrap the song name in rankings and quality markers, so containment
            // rather than equality is the right title gate here.
            if (!titleContains(song.title, title)) continue;
            if (!durationMatches(song, durationMs)) {
                Log.i(TAG, "skip " + bvid + " title=" + title + " dur=" + durationMs
                        + " expected=" + expectedMs + " delta=" + Math.abs(durationMs - expectedMs));
                continue;
            }
            Video video = new Video();
            video.bvid = bvid;
            video.title = title;
            video.durationMs = durationMs;
            video.distance = SongMatch.distance(song, durationMs);
            video.views = item.optLong("play", 0);
            video.part = partFromSearchResult(item);
            matched.add(video);
        }
        // Closest duration first, then most-viewed: the plain studio upload beats an odd edit.
        Collections.sort(matched, (a, b) -> {
            if (a.distance != b.distance) return Integer.compare(a.distance, b.distance);
            return Long.compare(b.views, a.views);
        });
        return matched;
    }

    /**
     * Resolves one video through the quality ladder and routes the winning stream through the
     * loopback proxy. Returns "" when no rung produced a usable link.
     */
    private String openVideo(Video video, String cookie, int[] ladder, int connectMs, int readMs) {
        // Set the part here rather than at every call site: the strict, trial and relaxed passes
        // all funnel through this method, and a missed call site would silently play part 1 of a
        // multi-part upload for a song that lives in part 3.
        setPartNumber(video.part);
        String cid = "";
        try {
            cid = fetchCid(video.bvid, cookie, connectMs, readMs);
        } catch (IOException e) {
            // A friendly, user-visible reason (part out of range) rather than a generic failure.
            Log.w(TAG, "cid for " + video.bvid + ": " + e.getMessage());
            lastError = e.getMessage();
            return "";
        } catch (Exception e) {
            Log.w(TAG, "video info " + video.bvid + " failed: " + e.getMessage());
            return "";
        }
        if (cid.isEmpty()) return "";
        final String videoBvid = video.bvid;
        final String videoCid = cid;
        final String videoCookie = cookie;
        // Remember which upload's audio is being served, so lyricsFor() can ask THAT video for its
        // subtitles. The player asks the winning source for lyrics right after the stream opens,
        // so this field is the only link between "which stream" and "which subtitle track".
        rememberVideo(video.bvid, cid, cookie);
        for (int qn : ladder) {
            try {
                String audio = fetchAudioUrl(videoBvid, videoCid, videoCookie, qn, connectMs, readMs);
                if (audio.isEmpty()) {
                    Log.i(TAG, "qn=" + qn + " empty for " + videoBvid + ", trying lower quality");
                    continue;
                }
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Cookie", cookie);
                // Route through the loopback proxy so every upstream request keeps the headers.
                // The refresher re-mints at the quality that just worked, not the top rung.
                String routed = LocalStreamProxy.get().route(audio, HOME, headers, () -> {
                    try {
                        String fresh = fetchAudioUrl(videoBvid, videoCid, videoCookie, qn,
                                CONNECT_MS, READ_MS);
                        return fresh;
                    } catch (Exception e) {
                        Log.w(TAG, "token refresh failed: " + e.getMessage());
                        return "";
                    }
                });
                // Stamp the identity onto the URL that leaves this method. Cache and preload
                // entries store this exact string, so a later play can tell which video it is
                // hearing even though openVideo() is not called for it — the missing link that
                // made the subtitle lookup give up on every cached/preloaded B站 stream.
                cidToBvid.put(videoCid, videoBvid);
                routed = withIdentity(routed, videoBvid, videoCid);
                Log.i(TAG, "candidate " + video.bvid + " qn=" + qn + " dur=" + video.durationMs
                        + " delta=" + video.distance + " title=" + video.title);
                return routed;
            } catch (Exception e) {
                Log.w(TAG, "qn=" + qn + " " + videoBvid + " failed: " + e.getMessage());
            }
        }
        return "";
    }

    /**
     * Trial pass: the lowest rung only, with a shorter deadline. Reaching here means the strict
     * ladder already came back empty, so anything the CDN still serves is better than silence.
     */
    @Override
    public List<String> trialCandidates(Song song) throws Exception {
        if (song.durationSec <= 0) return Collections.emptyList();
        if (context == null) return Collections.emptyList();
        String cookie = BiliCookieStore.cookieHeader(context);
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        String searchUrl = API + "/x/web-interface/search/type?search_type=video&page=1&keyword="
                + Http.encode(keyword);
        JSONObject root;
        try {
            root = new JSONObject(Http.getJson(searchUrl, HOME, cookie, 1800, 2400));
        } catch (Exception e) {
            Log.w(TAG, "trial search failed: " + e.getMessage());
            return Collections.emptyList();
        }
        if (root.optInt("code", -1) != 0) return Collections.emptyList();
        JSONObject data = root.optJSONObject("data");
        JSONArray results = data == null ? null : data.optJSONArray("result");
        if (results == null) return Collections.emptyList();

        // The relaxed window: title must still match, but a shorter/longer edit is acceptable as
        // a preview -- it is labelled as one by the router.
        List<Video> matched = new ArrayList<>();
        int expectedMs = song.durationSec * 1000;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String bvid = Song.str(item, "bvid");
            if (bvid.isEmpty()) continue;
            String title = SongMatch.stripMarkup(Song.str(item, "title"));
            int durationMs = SongMatch.parseDurationToMs(Song.str(item, "duration"));
            if (!titleContains(song.title, title)) continue;
            if (durationMs <= 0) continue;
            int delta = Math.abs(durationMs - expectedMs);
            if (delta > SongMatch.IDENTITY_LIMIT_MS) continue;
            Video video = new Video();
            video.bvid = bvid;
            video.title = title;
            video.durationMs = durationMs;
            video.distance = delta;
            video.views = item.optLong("play", 0);
            matched.add(video);
        }
        if (matched.isEmpty()) return Collections.emptyList();
        Collections.sort(matched, (a, b) -> Integer.compare(a.distance, b.distance));

        // Shortest ladder possible: one rung, the lowest, first match only.
        int[] lastRung = {QUALITY_LADDER[QUALITY_LADDER.length - 1]};
        for (int i = 0; i < Math.min(2, matched.size()); i++) {
            Video video = matched.get(i);
            String routed = openVideo(video, cookie, lastRung, TRIAL_CONNECT_MS, TRIAL_READ_MS);
            if (!routed.isEmpty()) {
                Log.i(TAG, "trial " + video.bvid + " qn=" + lastRung[0]
                        + " delta=" + video.distance);
                return Collections.singletonList(routed);
            }
        }
        return Collections.emptyList();
    }

    @Override
    public boolean isPlaceholder(String url) {
        return PENDING_FALLBACK.equals(url);
    }

    /**
     * Relaxed pass for the very last resort: the same search, the same title gate, but videos
     * inside the 12-second identity window are accepted whatever their length, closest first.
     * The title gate is what keeps this from picking an unrelated video; the length difference is
     * reported to the user ("仅供预览") instead of being silently played as if it matched.
     */
    @Override
    public List<String> fallbackCandidates(Song song) throws Exception {
        if (song.durationSec <= 0) throw new IOException("缺少原曲时长，跳过 B 站");
        if (context == null) throw new IOException("缺少 Context，跳过 B 站");
        String cookie = BiliCookieStore.cookieHeader(context);
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        String searchUrl = API + "/x/web-interface/search/type?search_type=video&page=1&keyword="
                + Http.encode(keyword);
        JSONObject root = new JSONObject(Http.getJson(searchUrl, HOME, cookie, CONNECT_MS, READ_MS));
        if (root.optInt("code", -1) == -412) {
            BiliCookieStore.invalidate(context);
            cookie = BiliCookieStore.cookieHeader(context);
            root = new JSONObject(Http.getJson(searchUrl, HOME, cookie, CONNECT_MS, READ_MS));
        }
        if (root.optInt("code", -1) != 0) return new ArrayList<>();
        JSONObject data = root.optJSONObject("data");
        JSONArray results = data == null ? null : data.optJSONArray("result");
        if (results == null) return new ArrayList<>();

        int expectedMs = song.durationSec * 1000;
        List<Video> matched = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String bvid = Song.str(item, "bvid");
            if (bvid.isEmpty()) continue;
            String title = SongMatch.stripMarkup(Song.str(item, "title"));
            int durationMs = SongMatch.parseDurationToMs(Song.str(item, "duration"));
            if (!titleContains(song.title, title)) continue;
            if (durationMs <= 0) continue;
            int delta = Math.abs(durationMs - expectedMs);
            if (delta > SongMatch.IDENTITY_LIMIT_MS) continue;
            Video video = new Video();
            video.bvid = bvid;
            video.title = title;
            video.durationMs = durationMs;
            video.distance = delta;
            video.views = item.optLong("play", 0);
            matched.add(video);
        }
        if (matched.isEmpty()) throw new IOException("B站无可辨识音轨");
        // Closest length first: the least wrong timeline is the best preview.
        Collections.sort(matched, (a, b) -> Integer.compare(a.distance, b.distance));

        List<String> urls = new ArrayList<>();
        long started = System.currentTimeMillis();
        for (Video video : matched) {
            if (!urls.isEmpty()) break;
            if (System.currentTimeMillis() - started > BUDGET_MS) break;
            try {
                String cid = fetchCid(video.bvid, cookie);
                if (cid.isEmpty()) continue;
                final String videoBvid = video.bvid;
                final String videoCid = cid;
                final String videoCookie = cookie;
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Cookie", cookie);
                String audio = fetchAudioUrl(videoBvid, videoCid, videoCookie);
                if (audio.isEmpty()) continue;
                urls.add(LocalStreamProxy.get().route(audio, HOME, headers, () -> {
                    try {
                        return fetchAudioUrl(videoBvid, videoCid, videoCookie);
                    } catch (Exception e) {
                        Log.w(TAG, "token refresh failed: " + e.getMessage());
                        return "";
                    }
                }));
                Log.i(TAG, "fallback " + video.bvid + " dur=" + video.durationMs
                        + " delta=" + video.distance + " title=" + video.title);
            } catch (Exception e) {
                Log.w(TAG, "fallback " + video.bvid + " failed: " + e.getMessage());
            }
        }
        return urls;
    }

    /**
     * Part number carried by a search hit, or "" when the hit is not a part of a larger upload.
     *
     * <p>The search payload gives a {@code url} field for every hit
     * ({@code https://www.bilibili.com/video/BVxxxx?p=3}). That is the only place the part number
     * appears before the video is opened, so it is parsed here and carried on the candidate.</p>
     */
    private static String partFromSearchResult(JSONObject item) {
        String url = Song.str(item, "url");
        if (url.isEmpty()) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[?&]p=(\\d+)").matcher(url);
        return m.find() ? m.group(1) : "";
    }

    private boolean titleContains(String songTitle, String videoTitle) {
        String wanted = SongMatch.norm(songTitle);
        if (wanted.isEmpty()) return false;
        return SongMatch.norm(videoTitle).contains(wanted);
    }

    private boolean durationMatches(Song song, int candidateMs) {
        if (candidateMs <= 0) return false;
        int expectedMs = song.durationSec * 1000;
        return Math.abs(candidateMs - expectedMs) <= durationToleranceMs();
    }

    private String fetchCid(String bvid, String cookie) throws Exception {
        return fetchCid(bvid, cookie, CONNECT_MS, READ_MS);
    }

    /**
     * Resolves the cid for a video, honouring a {@code p} (part) number.
     *
     * <p>{@code p} is Bilibili's 1-based index of a "part" inside a multi-part upload: a full
     * album uploaded as P1..P9 is one bvid with nine cids, and every part is a different song.
     * The pagelist call used to return only {@code pages[0]}, so any multi-part upload always
     * played its first track no matter which song was requested — the single most visible reason
     * a correct-looking match produced the wrong audio.</p>
     *
     * <p>The number comes from the video URL when it carries {@code p=}, defaulting to 1. A part
     * number outside the upload's real range is refused with a message naming the actual count,
     * rather than silently clamping: clamping would play a different song and label it as the one
     * the user asked for.</p>
     *
     * @return the cid, or "" when the upload has no pages at all
     * @throws IOException when the requested part does not exist
     */
    private String fetchCid(String bvid, String cookie, int connectMs, int readMs)
            throws Exception {
        // /x/web-interface/view is the same payload the web player uses and it carries the full
        // pages[] array, which pagelist alone did not give us reliably for multi-part uploads.
        String url = API + "/x/web-interface/view?bvid=" + bvid;
        JSONObject root = new JSONObject(Http.getJson(url, HOME, cookie, connectMs, readMs));
        int code = root.optInt("code", -1);
        if (code == -403 || code == -412) throw new IOException("视频信息被风控 " + code);
        if (code != 0) {
            // Fall back to the older pagelist route: some restrictive deployments expose it while
            // view() is gated.
            return fetchCidFromPagelist(bvid, cookie, connectMs, readMs);
        }
        JSONObject data = root.optJSONObject("data");
        if (data == null) return "";
        JSONArray pages = data.optJSONArray("pages");
        if (pages == null || pages.length() == 0) return "";

        int part = Math.max(1, pNumber(data));
        if (part > pages.length()) {
            Log.w(TAG, "bvid=" + bvid + " asked p=" + part + " but only "
                    + pages.length() + " part(s) exist, giving up");
            throw new IOException("视频只有 " + pages.length() + " 个分P，没有第 " + part + " P");
        }
        JSONObject page = pages.optJSONObject(part - 1);
        if (page == null) return "";
        long cid = page.optLong("cid", 0L);
        if (cid <= 0) return "";
        if (pages.length() > 1) {
            Log.i(TAG, "multi-part bvid=" + bvid + " p=" + part + "/" + pages.length()
                    + " cid=" + cid + " title=" + Song.str(page, "part"));
        }
        return String.valueOf(cid);
    }

    /**
     * Part number for this upload: the URL's {@code p} when present, else the API's own
     * {@code data.p} (which is what a shared link resolves to), else 1.
     */
    private static int pNumber(JSONObject data) {
        String fromUrl = urlPartNumber();
        if (!fromUrl.isEmpty()) {
            try {
                return Integer.parseInt(fromUrl);
            } catch (NumberFormatException ignored) {
            }
        }
        return Math.max(1, data.optInt("p", 1));
    }

    /**
     * {@code p=} extracted from the currently requested video URL, or "".
     *
     * <p>Held in a thread-local because the router may resolve several candidates concurrently and
     * two uploads of the same song can carry different part numbers.</p>
     */
    private static final ThreadLocal<String> CURRENT_P =
            new ThreadLocal<String>() {
                @Override
                protected String initialValue() {
                    return "";
                }
            };

    private static String urlPartNumber() {
        String value = CURRENT_P.get();
        return value == null ? "" : value.trim();
    }

    /** Sets the part number for the upload about to be opened. Called before {@link #openVideo}. */
    static void setPartNumber(String value) {
        CURRENT_P.set(value == null ? "" : value.trim());
    }

    /** Older route, kept only for deployments where {@code view} is gated. Single-part only. */
    private String fetchCidFromPagelist(String bvid, String cookie, int connectMs, int readMs)
            throws Exception {
        String url = API + "/x/player/pagelist?bvid=" + bvid + "&jsonp=jsonp";
        JSONObject root = new JSONObject(Http.getJson(url, HOME, cookie, connectMs, readMs));
        if (root.optInt("code", -1) != 0) return "";
        JSONArray pages = root.optJSONArray("data");
        if (pages == null || pages.length() == 0) return "";
        int part = 1;
        String fromUrl = urlPartNumber();
        if (!fromUrl.isEmpty()) {
            try {
                part = Math.max(1, Integer.parseInt(fromUrl));
            } catch (NumberFormatException ignored) {
            }
        }
        if (part > pages.length()) {
            throw new IOException("视频只有 " + pages.length() + " 个分P，没有第 " + part + " P");
        }
        JSONObject page = pages.optJSONObject(part - 1);
        return page == null ? "" : String.valueOf(page.optLong("cid", 0L));
    }

    private String fetchAudioUrl(String bvid, String cid, String cookie)
            throws Exception {
        return fetchAudioUrl(bvid, cid, cookie, QUALITY_LADDER[0], CONNECT_MS, READ_MS);
    }

    /**
     * One playurl round trip at the requested {@code qn}, on the unsigned html5 path.
     *
     * <p>The signed {@code /x/player/wbi/playurl} endpoint used to be tried first, with this one as
     * the fallback. It is now the only path, because the WBI signature is an extra failure mode
     * (its keys are fetched from a separate nav call, and a stale key rejects the request outright)
     * and the html5 branch does not consult it at all. One request, one chance to fail.</p>
     *
     * <p>Asking for a lower qn is the graceful-degradation knob: the API answers with the best
     * stream it is willing to give for that id, and the CDN serves the same MP4 container, so
     * MediaPlayer never notices. An empty return value means "try the next rung"; an IOException
     * means the request itself was rejected or timed out.</p>
     */
    private String fetchAudioUrl(String bvid, String cid, String cookie, int qn,
                                 int connectMs, int readMs) throws Exception {
        // fnval=1 asks for the legacy single-stream MP4 instead of the DASH manifest: one
        // complete file, so MediaPlayer gets a normal MP4 it can seek in without stitching
        // separate video/audio segments together.
        // platform=html5 + high_quality=1 makes the CDN answer with a plain progressive MP4
        // (H.264/AAC, moov up front) rather than the fragmented, DASH-style container that
        // MediaPlayer chokes on while buffering. This is the exact combination that was proven
        // working outside the app, so the request is sent verbatim rather than assembled from a
        // parameter map that a later refactor could silently reorder.
        Log.i(TAG, "playurl(html5, unsigned) qn=" + qn + " for " + bvid);
        String requestUrl = API + "/x/player/playurl?bvid=" + bvid + "&cid=" + cid
                + "&qn=" + qn + "&fnval=1&fnver=0&fourk=1&otype=json"
                + "&platform=html5&high_quality=1";

        JSONObject root = new JSONObject(Http.getJson(requestUrl, HOME, cookie, connectMs, readMs));
        int code = root.optInt("code", -1);
        if (code == -403 || code == -412) throw new IOException("B站取流风控 " + code);
        if (code != 0) return "";
        JSONObject data = root.optJSONObject("data");
        if (data == null) return "";
        // The API reports the quality it actually granted; log it so a silent downgrade is visible.
        int granted = data.optInt("quality", 0);
        if (granted > 0 && granted != qn) {
            Log.i(TAG, "asked qn=" + qn + " granted qn=" + granted + " for " + bvid);
        }
        // fnval=1 payload: {"durl":[{"order":1,"url":"https://...","size":...}]}
        JSONArray durl = data.optJSONArray("durl");
        if (durl == null || durl.length() == 0) {
            Log.w(TAG, "playurl has no durl (fnval=1) qn=" + qn);
            return "";
        }
        JSONObject segment = durl.optJSONObject(0);
        if (segment == null) return "";
        String complete = Song.str(segment, "url");
        if (complete.isEmpty()) {
            // Rare, but the API occasionally answers with only the backup list.
            JSONArray backups = segment.optJSONArray("backup_url");
            if (backups != null && backups.length() > 0) {
                complete = backups.optString(0, "");
            }
        }
        if (complete.isEmpty()) return "";
        Log.i(TAG, "qn=" + qn + " mp4 segment size=" + segment.optLong("size", 0L));
        return complete;
    }

    private static class Video {
        String bvid;
        String title;
        int durationMs;
        int distance;
        long views;
        /** Part number for a multi-part upload, "" meaning "the video's default part". */
        String part = "";
    }

    // ---------------------------------------------------------------------------------
    // Source-provided lyrics (B站 subtitles)
    // ---------------------------------------------------------------------------------

    /**
     * The upload whose audio this source last served, and its cookie.
     *
     * <p>Written from {@link #openVideo}, read from {@link #lyricsFor}. Sources are shared objects
     * living as long as the service, and the router only ever asks about the stream that won, so
     * a single slot is enough — and it is volatile because the two calls are on different
     * threads.</p>
     */
    private volatile String servedBvid = "";
    private volatile String servedCid = "";
    private volatile String servedCookie = "";
    /** Cached subtitle LRC per "bvid|cid", so a re-ask costs no request. */
    private final java.util.Map<String, String> subtitleCache =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());
    /** "bvid|cid|mid|title" → reconciled lyric (B站时间轴+QQ文本, or cleaned QQ text). */
    private final java.util.Map<String, String> reconciledCache =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());
    /**
     * Videos found to carry <b>no</b> subtitles, with the time they were checked.
     *
     * <p>Kept separately from {@link #subtitleCache} instead of caching an empty LRC: re-asking
     * five times per song (the player's retry loop does exactly that) only burns requests.</p>
     *
     * <p><b>Time limited on purpose.</b> B站 adds AI-generated captions minutes to hours after an
     * upload, and a permanent negative meant that the first play of a fresh upload locked that
     * video out of subtitles for the rest of the process's life — the exact symptom of "the
     * subtitle feature never works". A negative is now trusted for {@link #NO_SUBTITLE_TTL_MS}
     * only; after that the video is asked once more.</p>
     */
    private final java.util.Map<String, Long> noSubtitleVideos =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());

    /** How long "this upload has no caption track" is believed before asking again. */
    private static final long NO_SUBTITLE_TTL_MS = 30L * 60L * 1000L;

    /** {@code true} when the negative is still fresh; prunes it otherwise. */
    private boolean recentlyHadNoSubtitle(String key) {
        Long at = noSubtitleVideos.get(key);
        if (at == null) return false;
        if (System.currentTimeMillis() - at > NO_SUBTITLE_TTL_MS) {
            noSubtitleVideos.remove(key);
            Log.d(TAG, "no-subtitle 记录已过期，重新询问 " + key);
            return false;
        }
        return true;
    }

    private void rememberVideo(String bvid, String cid, String cookie) {
        this.servedBvid = bvid == null ? "" : bvid;
        this.servedCid = cid == null ? "" : cid;
        this.servedCookie = cookie == null ? "" : cookie;
    }

    /**
     * The BVID of the upload whose audio this source most recently served.
     *
     * <p>Used when the user rejects a recording: B站 is searched by keyword and picks the video
     * itself, so only the source knows which upload was actually played, and only that one should
     * be ruled out.</p>
     */
    String lastServedBvid() {
        return servedBvid;
    }

    /**
     * Lyrics carried by the video itself: its subtitle (CC) track, converted to LRC.
     *
     * <p>This is the highest-priority lyric source in the app. A subtitle track belongs to the
     * exact upload whose audio is playing, so it matches the edit, the intro length and the
     * language — everything a catalogue lookup has to guess. Returning "" here is what lets the
     * player fall back to the global search, so every failure path returns "" rather than
     * throwing: lyrics must never break playback.</p>
     *
     * <p>B站 exposes the track list at {@code x/player/v2} and the body at
     * {@code subtitle_url} (a JSON of {@code {from,to,content}} entries, protocol-relative).</p>
     */
    @Override
    public String lyricsFor(Song song) {
        return lyricsFor(song, "");
    }

    /**
     * Lyrics for the stream that is currently playing.
     *
     * @param streamUrl the exact URL the player opened. Used to recover the video identity when
     *                  the stream came from {@code RouteCache} or {@code PreloadCache}: those
     *                  paths resolve the URL while the previous song was still playing, so
     *                  {@link #openVideo} never ran for them and {@link #servedBvid} is empty.
     *                  That empty field was why the subtitle lookup answered "no video" and
     *                  silently fell back to the catalogue.
     */
    @Override
    public String lyricsFor(Song song, String streamUrl) {
        String bvid = servedBvid;
        String cid = servedCid;
        if ((bvid.isEmpty() || cid.isEmpty()) && context != null) {
            // Last resort: ask the API which upload this stream belongs to. Only done when the
            // direct identity is missing, so the common path costs no extra request.
            BiliVideoId recovered = recover(streamUrl, servedCookie);
            if (recovered != null) {
                bvid = recovered.bvid;
                cid = recovered.cid;
                rememberVideo(bvid, cid, servedCookie);
                Log.i(TAG, "lyricsFor: 由播放地址恢复视频身份 bvid=" + bvid + " cid=" + cid);
            }
        }
        if (bvid.isEmpty() || cid.isEmpty() || context == null) {
            String shown = streamUrl == null ? "" : streamUrl;
            if (shown.length() > 80) shown = shown.substring(0, 80) + "…";
            Log.d(TAG, "lyricsFor: 没有正在播放的视频记录，降级 (bvid=" + bvid
                    + " cid=" + cid + " url=" + shown + ")");
            return "";
        }
        String key = bvid + "|" + cid;
        String cached = subtitleCache.get(key);
        if (cached != null) {
            Log.d(TAG, "lyricsFor: 命中字幕缓存 " + key + " " + cached.length() + " chars");
            return reconcileWithQqLyrics(song, cached, key);
        }
        if (recentlyHadNoSubtitle(key)) {
            Log.d(TAG, "lyricsFor: " + key + " 近期确认无字幕，降级全局搜索");
            return "";
        }
        try {
            Log.d(TAG, "lyricsFor: 优先向 B站 索取字幕 " + key);
            String lrc = fetchSubtitleLrc(bvid, cid, servedCookie);
            // Cache positive results only: an empty answer may mean "not indexed yet", and a
            // permanent negative would hide a subtitle that appears a moment later.
            if (!lrc.isEmpty()) {
                subtitleCache.put(key, lrc);
                return reconcileWithQqLyrics(song, lrc, key);
            }
            return lrc;
        } catch (NoSubtitleException e) {
            // A definite "this upload has no caption track": remember it (for a while) so the
            // retry loop does not hit the API five more times for the same answer.
            noSubtitleVideos.put(key, System.currentTimeMillis());
            Log.i(TAG, "B站无字幕 " + bvid + "，已记录" + (NO_SUBTITLE_TTL_MS / 60000)
                    + " 分钟后可重试，本次降级全局搜索");
            return "";
        } catch (Exception e) {
            Log.w(TAG, "subtitle fetch failed for " + bvid + ": " + e.getClass().getSimpleName()
                    + " " + e.getMessage());
            return "";
        }
    }

    /**
     * Cross-checks the B站 subtitle against QQ Music's lyric text.
     *
     * <p>Agreement is judged by a character-level error rate after stripping QQ's leading
     * credit block (作词/作曲/编曲… which subtitles never contain). Low error → keep B站's
     * timeline but use QQ's text. High error → the subtitle is wrong, use QQ's lyric as-is.
     * No QQ lyric available → keep the subtitle untouched.</p>
     */
    private String reconcileWithQqLyrics(Song song, String subtitleLrc, String videoKey) {
        if (song == null || subtitleLrc == null || subtitleLrc.isEmpty()) return subtitleLrc;
        String cacheKey = videoKey + "|" + song.mid + "|" + song.title;
        String hit = reconciledCache.get(cacheKey);
        if (hit != null) return hit;
        String qq = qqLyricFor(song);
        if (qq == null || qq.trim().isEmpty()) {
            reconciledCache.put(cacheKey, subtitleLrc);
            return subtitleLrc;
        }
        try {
            LyricAligner.Result r = LyricAligner.reconcile(subtitleLrc, qq);
            if (r == null) {
                reconciledCache.put(cacheKey, subtitleLrc);
                return subtitleLrc;
            }
            Log.i(TAG, "字幕比对 " + videoKey + ": 错误率="
                    + String.format(java.util.Locale.ROOT, "%.1f%%", r.errorRate * 100.0)
                    + (r.merged ? " → 采用 B站时间轴 + QQ 文本" : " → 字幕与 QQ 歌词差异过大，改用 QQ 歌词"));
            reconciledCache.put(cacheKey, r.lrc);
            return r.lrc;
        } catch (Exception e) {
            Log.w(TAG, "subtitle reconcile failed: " + e.getMessage());
            return subtitleLrc;
        }
    }

    /** QQ Music lyric used as reference for the subtitle check (supports bili: songs). */
    private static String qqLyricFor(Song song) {
        if (song == null) return "";
        try {
            String mid = song.mid == null ? "" : song.mid.trim();
            if (!mid.isEmpty() && !mid.startsWith("bili:")) {
                String lrc = ApiClient.getLyrics(mid, song.id);
                if (lrc != null && !lrc.trim().isEmpty()) return lrc;
            }
            if (song.title == null || song.title.trim().isEmpty()) return "";
            // B站行携带的是 bili:<bvid>，不是 QQ songmid；用歌名+歌手找曲库版本。
            Song catalogue = SongResolver.resolveCatalogue(song.title, song.artist);
            if (catalogue != null && catalogue.hasMid() && !catalogue.mid.startsWith("bili:")) {
                String lrc = ApiClient.getLyrics(catalogue.mid, catalogue.id);
                if (lrc != null && !lrc.trim().isEmpty()) return lrc;
            }
        } catch (Exception e) {
            Log.w(TAG, "QQ lyric lookup for subtitle check failed: " + e.getMessage());
        }
        return "";
    }

    /**
     * True when this upload carries a caption track (AI captions included).
     *
     * <p>Used by the resolver's priority rule: a Bilibili pick outranks the catalogue only when it
     * can also supply lyrics. The check is one cid lookup plus the subtitle fetch, both of which
     * the player would request moments later anyway, and both are cached.</p>
     */
    boolean hasLyrics(String bvid) {
        if (context == null || bvid == null || bvid.isEmpty()) return false;
        try {
            String cookie = BiliCookieStore.cookieHeader(context);
            String cid = fetchCid(bvid, cookie);
            if (cid.isEmpty()) return false;
            if (subtitleCache.get(bvid + "|" + cid) != null) return true;
            return !fetchSubtitleLrc(bvid, cid, cookie).isEmpty();
        } catch (NoSubtitleException e) {
            return false;
        } catch (Exception e) {
            Log.w(TAG, "lyric probe failed for " + bvid + ": " + e.getMessage());
            return false;
        }
    }

    /** Static form for the resolver, which has no source instance at hand. */
    static boolean videoHasLyrics(Context context, String bvid) {
        return new BilibiliMusicSource(context).hasLyrics(bvid);
    }

    /** Distinguishes "this video has no subtitle track" from a transient fetch failure. */
    private static final class NoSubtitleException extends Exception {
        NoSubtitleException(String bvid) {
            super("no subtitle track on " + bvid);
        }
    }

    /** A video identity recovered from a stream URL. */
    private static final class BiliVideoId {
        final String bvid;
        final String cid;

        BiliVideoId(String bvid, String cid) {
            this.bvid = bvid;
            this.cid = cid;
        }
    }

    /**
     * Recovers the upload behind a routed stream URL.
     *
     * <p>Two mechanisms, cheapest first:</p>
     * <ol>
     *   <li>The loopback proxy URL carries the query string of the original CDN URL, and B站's
     *       own player data endpoints embed the cid there. {@code cid=} is extracted directly.</li>
     *   <li>If that fails, the cid is matched against a small in-memory map filled by
     *       {@code openVideo}; a miss is answered with null and no request is made.</li>
     * </ol>
     *
     * <p>Deliberately no network probe: lyrics must never delay playback, and an identification
     * request here would cost more than the lyrics are worth.</p>
     */
    private BiliVideoId recover(String streamUrl, String cookie) {
        if (streamUrl == null || streamUrl.isEmpty()) return null;
        // Fast path: the marker this source stamped onto the URL when it minted it. Present for
        // every stream we produced, including the ones replayed from the route/preload caches.
        java.util.regex.Matcher marker = java.util.regex.Pattern
                .compile(IDENTITY_PREFIX + "([A-Za-z0-9]+)/(\\d+)").matcher(streamUrl);
        if (marker.find()) {
            return new BiliVideoId(marker.group(1), marker.group(2));
        }
        // Fallback: some upstream hops embed the cid themselves.
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[?&/]cid[=/](\\d+)").matcher(streamUrl);
        if (m.find()) {
            String cid = m.group(1);
            String known = knownBvidForCid(cid);
            if (!known.isEmpty()) return new BiliVideoId(known, cid);
        }
        return null;
    }

    /**
     * Appends the video identity to a routed URL as a fragment.
     *
     * <p>A fragment, not a query parameter, on purpose: {@code LocalStreamProxy} forwards the query
     * string upstream, and adding {@code bvid=}/{@code cid=} there could confuse the CDN or a
     * signed URL. The fragment is never sent over HTTP — it exists purely so the cached string
     * can be traced back to the upload when the player later asks for lyrics.</p>
     *
     * <p>Idempotent: a URL that already carries the marker is returned untouched, which matters
     * because the same value round-trips through the route cache and the preload cache.</p>
     */
    private static String withIdentity(String routed, String bvid, String cid) {
        if (routed == null || routed.isEmpty()) return routed;
        if (bvid == null || bvid.isEmpty() || cid == null || cid.isEmpty()) return routed;
        String marker = IDENTITY_PREFIX + bvid + "/" + cid;
        if (routed.contains(marker)) return routed;
        // Strip any previous marker so a re-mint cannot stack them.
        int existing = routed.indexOf("#" + IDENTITY_PREFIX);
        if (existing >= 0) routed = routed.substring(0, existing);
        return routed + "#" + marker;
    }

    /** Fragment prefix that carries the upload identity on a routed stream URL. */
    private static final String IDENTITY_PREFIX = "vkeys-bili=";

    /** "bvid|cid" pairs this source has opened, newest last. Bounded, so a session cannot grow it. */    private final java.util.Map<String, String> cidToBvid =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, String>() {
                @Override
                protected boolean removeEldestEntry(
                        java.util.Map.Entry<String, String> eldest) {
                    return size() > 64;
                }
            });

    private String knownBvidForCid(String cid) {
        String bvid = cidToBvid.get(cid);
        return bvid == null ? "" : bvid;
    }

    /** One {@code x/player/v2} round trip plus one subtitle-body fetch, as LRC. */
    private String fetchSubtitleLrc(String bvid, String cid, String cookie) throws Exception {
        String infoUrl = API + "/x/player/v2?bvid=" + Http.encode(bvid)
                + "&cid=" + Http.encode(cid);
        Log.d(TAG, "请求B站字幕接口 player/v2 bvid=" + bvid + " cid=" + cid);
        JSONObject root = new JSONObject(Http.getJson(infoUrl, HOME, cookie, CONNECT_MS, READ_MS));
        if (root.optInt("code", -1) != 0) {
            // -403/-404 here is usually a signed-out or region-gated view(), not "no subtitles":
            // it must stay transient so the next play retries instead of remembering a lie.
            Log.w(TAG, "player/v2 code=" + root.optInt("code", -1) + " for " + bvid
                    + " -> 视为临时失败，未缓存");
            return "";
        }
        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            Log.d(TAG, "player/v2 无 data 字段 for " + bvid);
            return "";
        }
        JSONObject subtitle = data.optJSONObject("subtitle");
        JSONArray list = subtitle == null ? null : subtitle.optJSONArray("subtitles");
        if (list == null || list.length() == 0) {
            Log.d(TAG, "B站无字幕 bvid=" + bvid + "（subtitles 为空），降级全局搜索");
            throw new NoSubtitleException(bvid);
        }
        Log.d(TAG, "B站字幕轨数量=" + list.length() + " for " + bvid);
        // Prefer a Chinese track, then anything: the foreign tracks are often machine
        // translations of the same lines, which would scroll lyrics in the wrong language.
        //
        // Two passes on purpose. B站 lists AI-generated captions as lan="ai-zh", which also
        // starts with "ai-" and not with "zh" — a single pass that only recognises "zh" would
        // silently prefer an English track over the Chinese AI subtitle that is actually there.
        JSONObject chosen = null;
        JSONObject aiZh = null;
        JSONObject any = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            if (any == null) any = item;
            String lan = Song.str(item, "lan").toLowerCase(java.util.Locale.ROOT);
            if (!lan.contains("zh")) continue;
            // B站把自动识别字幕标成 ai-zh（语音识别，常有同音错字），人工字幕则是 zh-CN/zh-Hans。
            // 优先人工中文轨；只有没有人工轨时才退回 AI 字幕。
            if (lan.startsWith("ai-")) {
                if (aiZh == null) aiZh = item;
            } else if (chosen == null) {
                chosen = item;
            }
        }
        if (chosen == null) chosen = aiZh;
        if (chosen == null) chosen = any;
        if (chosen == null) return "";
        String url = Song.str(chosen, "subtitle_url");
        if (url.isEmpty()) {
            Log.w(TAG, "subtitle_url 为空 for " + bvid + " lan=" + Song.str(chosen, "lan"));
            throw new NoSubtitleException(bvid);
        }
        if (url.startsWith("//")) url = "https:" + url;
        Log.d(TAG, "正在下载字幕正文 lan=" + Song.str(chosen, "lan") + " url=" + url);
        String body = Http.getJson(url, HOME, cookie, 2500, 3500);
        String lrc = subtitleJsonToLrc(body);
        if (!lrc.isEmpty()) {
            Log.i(TAG, "B站字幕解析成功: " + bvid + " lan=" + Song.str(chosen, "lan")
                    + " " + lrc.length() + " chars");
        } else {
            Log.w(TAG, "字幕正文解析为空 for " + bvid + " bodyLen="
                    + (body == null ? 0 : body.length()));
        }
        return lrc;
    }

    /**
     * B站 subtitle body → LRC.
     *
     * <p>The body is {@code {"body":[{"from":12.34,"to":15.0,"content":"..."}]}} with seconds as
     * floats. Each entry becomes one {@code [mm:ss.xx]} line, which is exactly what
     * {@link LrcParser} already consumes, so no new lyric pipeline is introduced.</p>
     */
    static String subtitleJsonToLrc(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        try {
            JSONObject root = new JSONObject(raw);
            JSONArray items = root.optJSONArray("body");
            if (items == null) return "";
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String content = Song.str(item, "content");
                if (content.isEmpty()) continue;
                double from = item.optDouble("from", -1);
                if (from < 0) continue;
                String stamp = lrcStamp(from);
                // Timestamp and text MUST share one line. Writing them on separate lines looked
                // fine in the log ("解析成功 … chars") but LrcParser strips the tag and then needs
                // text on the same line, so every entry was skipped and the lyric page stayed
                // empty — the exact "解析成功但没有显示" symptom.
                String text = content.replace('\n', ' ').replace('\r', ' ').trim();
                if (text.isEmpty()) continue;
                out.append('[').append(stamp).append(']').append(text).append('\n');
            }
            return out.toString().trim();
        } catch (Exception e) {
            Log.w(TAG, "subtitle body not JSON: " + e.getMessage());
            return "";
        }
    }

    /** {@code 83.456} → {@code 01:23.45}, the centisecond precision LRC uses. */
    private static String lrcStamp(double seconds) {
        long totalCs = Math.max(0, Math.round(seconds * 100));
        long minutes = totalCs / 6000;
        long secs = (totalCs % 6000) / 100;
        long cs = totalCs % 100;
        return String.format(java.util.Locale.ROOT, "%02d:%02d.%02d", minutes, secs, cs);
    }
}
