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
 *   <li>{@code x/player/pagelist} for the cid, then the <b>WBI-signed</b>
 *       {@code x/player/wbi/playurl?fnval=1}, and take {@code data.durl[0].url} — the complete
 *       MP4 stream.</li>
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

    /**
     * Two independent entry points for the same catalogue.
     *
     * <p>{@code api.bilibili.com} is the canonical host; {@code api.biliapi.net} is a long-lived
     * mirror of the same API used by third-party clients. They are different DNS names on
     * different edges, so one being rate-limited, geo-blocked or mid-outage does not take the
     * other down with it. Both are queried <b>at the same time</b> and the first usable answer
     * wins: trying them in sequence would double the worst-case latency, which is exactly what
     * the 3s first attempt cannot afford.</p>
     */
    private static final String[] API_HOSTS = {
            "https://api.bilibili.com",
            "https://api.biliapi.net",
    };
    /** Marker used to tag which host answered, so the logs of a two-host race stay readable. */
    private static final String[] API_LABELS = {"primary", "mirror"};

    private static final int MAX_CANDIDATES = 1;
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

    public BilibiliMusicSource(Context context) {
        super("bilibili", "视频音轨", "WBI 签名 + 本地代理注入 Cookie，2 秒时长强校验", false, false);
        this.context = context == null ? null : context.getApplicationContext();
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "视频音轨";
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
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        String searchPath = "/x/web-interface/search/type?search_type=video&page=1&keyword="
                + Http.encode(keyword);
        // Both hosts answer this in parallel; whichever returns a usable result first is used and
        // the other request is cancelled. One host being blocked no longer costs a whole source.
        JSONObject root = searchViaRace(searchPath, cookie, CONNECT_MS, READ_MS);
        if (root == null) {
            // A stale fingerprint is the usual reason both hosts refuse; refresh once and retry.
            BiliCookieStore.invalidate(context);
            cookie = BiliCookieStore.cookieHeader(context);
            root = searchViaRace(searchPath, cookie, CONNECT_MS, READ_MS);
            if (root == null) {
                throw new IOException("视频音源搜索不可用");
            }
        }
        JSONObject data = root.optJSONObject("data");
        JSONArray results = data == null ? null : data.optJSONArray("result");
        if (results == null || results.length() == 0) throw new IOException("视频音源无搜索结果");

        List<Video> matched = collectVideos(song, results);
        if (matched.isEmpty()) throw new IOException("无时长匹配的视频");

        long started = System.currentTimeMillis();
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < matched.size() && urls.size() < MAX_CANDIDATES; i++) {
            // pagelist + playurl cost roughly 500ms per video; stop before the router's
            // deadline so whatever we already have is still returned instead of discarded.
            if (!urls.isEmpty() && System.currentTimeMillis() - started > BUDGET_MS) break;
            Video video = matched.get(i);
            // Walk the quality ladder inside this one video: a 1080P request that the CDN
            // declines must not cost us the 480P version of the very same upload.
            String routed = openVideo(video, cookie, QUALITY_LADDER, CONNECT_MS, READ_MS);
            if (!routed.isEmpty()) urls.add(routed);
        }
        if (urls.isEmpty()) throw new IOException("视频音轨获取失败");
        return urls;
    }

    /**
     * Search on both hosts simultaneously and return the first useful payload.
     *
     * <p>"Useful" means an HTTP 200 with {@code code == 0} and a non-empty {@code result} array. A
     * risk-control answer (412), an empty result or a transport error is not useful, so the other
     * host still decides. Both futures run on a shared pool and both are cancelled once one wins,
     * which keeps a slow loser from holding a thread for the rest of the round.</p>
     *
     * @return the winning JSON body plus the host that produced it, or null when neither answered
     */
    private JSONObject searchViaRace(String searchPath, String cookie, int connectMs, int readMs) {
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(API_HOSTS.length);
        List<java.util.concurrent.Future<JSONObject>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < API_HOSTS.length; i++) {
                final String host = API_HOSTS[i];
                final String label = API_LABELS[i];
                futures.add(pool.submit(() -> {
                    long started = System.currentTimeMillis();
                    JSONObject root = new JSONObject(Http.getJson(host + searchPath, HOME, cookie,
                            connectMs, readMs));
                    if (!isUsableSearch(root)) {
                        Log.i(TAG, "search " + label + " unusable (code="
                                + root.optInt("code", -1) + ")");
                        return null;
                    }
                    Log.i(TAG, "search " + label + " ok in "
                            + (System.currentTimeMillis() - started) + "ms");
                    return root;
                }));
            }
            // First non-null result wins; nulls (unusable / failed) do not.
            long deadline = System.currentTimeMillis() + connectMs + readMs;
            for (int round = 0; round < futures.size(); round++) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) break;
                for (java.util.concurrent.Future<JSONObject> future : futures) {
                    if (future.isDone()) {
                        try {
                            JSONObject root = future.get();
                            if (root != null) {
                                // Cancel the loser: its answer can no longer be used.
                                for (java.util.concurrent.Future<JSONObject> other : futures) {
                                    if (other != future) other.cancel(true);
                                }
                                return root;
                            }
                        } catch (Exception e) {
                            Log.i(TAG, "search host failed: " + e.getMessage());
                        }
                    }
                }
                try {
                    Thread.sleep(40L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return null;
    }

    private static boolean isUsableSearch(JSONObject root) {
        if (root == null || root.optInt("code", -1) != 0) return false;
        JSONObject data = root.optJSONObject("data");
        JSONArray results = data == null ? null : data.optJSONArray("result");
        return results != null && results.length() > 0;
    }

    /**
     * Search, title gate and duration ranking, shared by every pass. Strict ranking is closest
     * duration first then most-viewed; the relaxed pass is handled separately.
     */
    private List<Video> collectVideos(Song song, JSONArray results) {
        List<Video> matched = new ArrayList<>();
        int expectedMs = song.durationSec * 1000;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String bvid = Song.str(item, "bvid");
            if (bvid.isEmpty()) continue;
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
        String cid = "";
        try {
            cid = fetchCid(video.bvid, cookie, connectMs, readMs);
        } catch (Exception e) {
            Log.w(TAG, "pagelist " + video.bvid + " failed: " + e.getMessage());
            return "";
        }
        if (cid.isEmpty()) return "";
        final String videoBvid = video.bvid;
        final String videoCid = cid;
        final String videoCookie = cookie;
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
        String searchPath = "/x/web-interface/search/type?search_type=video&page=1&keyword="
                + Http.encode(keyword);
        JSONObject root = searchViaRace(searchPath, cookie, 1800, 2400);
        if (root == null) {
            Log.w(TAG, "trial search: neither host answered");
            return Collections.emptyList();
        }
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
        String searchPath = "/x/web-interface/search/type?search_type=video&page=1&keyword="
                + Http.encode(keyword);
        JSONObject root = searchViaRace(searchPath, cookie, CONNECT_MS, READ_MS);
        if (root == null) {
            BiliCookieStore.invalidate(context);
            cookie = BiliCookieStore.cookieHeader(context);
            root = searchViaRace(searchPath, cookie, CONNECT_MS, READ_MS);
        }
        if (root == null) return new ArrayList<>();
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
        if (matched.isEmpty()) throw new IOException("无可辨识音轨");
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

    private String fetchCid(String bvid, String cookie, int connectMs, int readMs)
            throws Exception {
        String url = API + "/x/player/pagelist?bvid=" + bvid + "&jsonp=jsonp";
        JSONObject root = new JSONObject(Http.getJson(url, HOME, cookie, connectMs, readMs));
        if (root.optInt("code", -1) != 0) return "";
        JSONArray pages = root.optJSONArray("data");
        if (pages == null || pages.length() == 0) return "";
        JSONObject first = pages.optJSONObject(0);
        return first == null ? "" : String.valueOf(first.optLong("cid", 0L));
    }

    private String fetchAudioUrl(String bvid, String cid, String cookie)
            throws Exception {
        return fetchAudioUrl(bvid, cid, cookie, QUALITY_LADDER[0], CONNECT_MS, READ_MS);
    }

    /**
     * One playurl round trip at the requested {@code qn}.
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
        // MediaPlayer chokes on while buffering.
        Map<String, String> params = new LinkedHashMap<>();
        params.put("bvid", bvid);
        params.put("cid", cid);
        params.put("qn", String.valueOf(qn));
        params.put("fnval", "1");
        params.put("fnver", "0");
        params.put("fourk", "1");
        params.put("otype", "json");
        params.put("platform", "html5");
        params.put("high_quality", "1");
        String signed = Wbi.sign(API + "/x/player/wbi/playurl", params);
        String url = signed.isEmpty()
                ? API + "/x/player/playurl?bvid=" + bvid + "&cid=" + cid
                        + "&qn=" + qn + "&fnval=1&fourk=1&platform=html5&high_quality=1"
                : signed;
        if (!signed.isEmpty()) Log.i(TAG, "using wbi-signed playurl qn=" + qn);

        JSONObject root = new JSONObject(Http.getJson(url, HOME, cookie, connectMs, readMs));
        int code = root.optInt("code", -1);
        if (code == -403 || code == -412) throw new IOException("取流被风控 " + code);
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
    }
}
