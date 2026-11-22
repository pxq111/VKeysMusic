package com.vkeys.music;

import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Meting aggregator source. Meting is the de-facto open-source bridge that turns a platform
 * song id into a direct CDN link, and several public instances are reachable without any
 * authentication.
 *
 * <p>Crucially Meting also answers {@code type=name}, which returns the real track name of the
 * id. We use it as a cheap identity check before spending a candidate slot: an id that maps to a
 * different song (common when NetEase and Kugou id spaces are confused) is dropped.</p>
 *
 * <p>Meting does not implement search, so the matching id comes from {@link NeteaseSearch},
 * which is a plain unauthenticated JSON endpoint.</p>
 */
public class MetingSource extends MusicSource {
    private static final String TAG = "VKeysMeting";
    private static final int MAX_CANDIDATES = 3;
    /** Soft budget for link lookups; the router kills the call at 5s. */
    private static final long BUDGET_MS = 3200L;
    /** The last-resort pass probes one link anyway, so a single candidate is enough. */
    private static final int FALLBACK_MAX_CANDIDATES = 1;
    private static final long FALLBACK_BUDGET_MS = 2400L;
    /** Marker returned as the primary link so the fallback pass knows not to probe it. */
    private static final String PENDING_FALLBACK = "meting:fallback";

    /** Public instances in preference order; each is tried once per call. */
    private static final String[] INSTANCES = {
            "https://api.injahow.cn/meting/",
            "https://api.qijieya.cn/meting/"
    };

    /** Platforms whose ids we can resolve through Meting. */
    private static final String[] PLATFORMS = {"netease", "kugou", "kuwo"};

    private final android.content.Context context;

    public MetingSource() {
        this(null);
    }

    /** @param context enables the WebView-authorized NetEase cookie for candidate search. */
    public MetingSource(android.content.Context context) {
        super("meting", "Meting 聚合", "公开 Meting 节点：网易/酷狗/酷我 直链", false, false);
        this.context = context == null ? null : context.getApplicationContext();
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "Meting 聚合";
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("Meting 无可用直链");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song.durationSec <= 0) throw new IOException("缺少原曲时长，跳过 Meting");

        List<NeteaseSearch.Candidate> matches = NeteaseSearch.search(song, context);
        if (matches.isEmpty()) throw new IOException("网易无同名同歌手");

        List<String> urls = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        long started = System.currentTimeMillis();
        for (NeteaseSearch.Candidate candidate : matches) {
            if (urls.size() >= MAX_CANDIDATES) break;
            if (!urls.isEmpty() && System.currentTimeMillis() - started > BUDGET_MS) break;
            for (String platform : PLATFORMS) {
                try {
                    if (!identityOk(platform, candidate.id, song)) continue;
                    String url = directUrl(platform, candidate.id);
                    if (url.isEmpty() || !seen.add(url)) continue;
                    Log.i(TAG, "hit server=" + platform + " id=" + candidate.id
                            + " dur=" + candidate.durationMs + " title=" + candidate.title);
                    urls.add(url);
                    break;
                } catch (Exception e) {
                    Log.w(TAG, "server=" + platform + " id=" + candidate.id
                            + " failed: " + e.getMessage());
                }
            }
        }
        if (urls.isEmpty()) throw new IOException("Meting 所有节点均失败");
        return urls;
    }

    @Override
    public boolean isPlaceholder(String url) {
        return PENDING_FALLBACK.equals(url);
    }

    /**
     * Same catalogue, but the identity check is skipped for candidates outside the strict
     * window: {@link NeteaseSearch} already enforces exact title + artist overlap, and the
     * caller probes every link before using it. Ordered by duration distance, so the closest
     * version is the one that gets played.
     */
    @Override
    public List<String> fallbackCandidates(Song song) throws Exception {
        List<NeteaseSearch.Candidate> matches = NeteaseSearch.search(song, context);
        if (matches.isEmpty()) throw new IOException("网易无同名同歌手");
        List<String> urls = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        long started = System.currentTimeMillis();
        for (NeteaseSearch.Candidate candidate : matches) {
            if (urls.size() >= FALLBACK_MAX_CANDIDATES) break;
            if (System.currentTimeMillis() - started > FALLBACK_BUDGET_MS) break;
            for (String platform : PLATFORMS) {
                try {
                    String url = directUrl(platform, candidate.id);
                    if (url.isEmpty() || !seen.add(url)) continue;
                    Log.i(TAG, "fallback server=" + platform + " id=" + candidate.id
                            + " dur=" + candidate.durationMs + " title=" + candidate.title);
                    urls.add(url);
                    break;
                } catch (Exception e) {
                    Log.w(TAG, "fallback server=" + platform + " id=" + candidate.id
                            + " failed: " + e.getMessage());
                }
            }
        }
        return urls;
    }

    /**
     * Degraded pass: the same candidate, with the {@code br} parameter pinned to the lowest
     * bitrate Meting nodes serve. Aggregator nodes are the most likely to answer for a track the
     * strict pass could not get a full stream for.
     */
    @Override
    public List<String> trialCandidates(Song song) throws Exception {
        if (song.durationSec <= 0) return new ArrayList<>();
        List<NeteaseSearch.Candidate> matches = NeteaseSearch.search(song, context);
        if (matches.isEmpty()) return new ArrayList<>();
        List<String> urls = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        long started = System.currentTimeMillis();
        for (NeteaseSearch.Candidate candidate : matches) {
            if (urls.size() >= FALLBACK_MAX_CANDIDATES) break;
            if (System.currentTimeMillis() - started > FALLBACK_BUDGET_MS) break;
            for (String platform : PLATFORMS) {
                try {
                    String url = directUrl(platform, candidate.id, "128");
                    if (url.isEmpty() || !seen.add(url)) continue;
                    Log.i(TAG, "trial server=" + platform + " id=" + candidate.id);
                    urls.add(url);
                    break;
                } catch (Exception e) {
                    Log.w(TAG, "trial server=" + platform + " failed: " + e.getMessage());
                }
            }
        }
        return urls;
    }

    private boolean identityOk(String platform, String id, Song song) {
        try {
            String name = text(instance(0) + "?type=name&server=" + platform + "&id=" + id);
            if (name.isEmpty() || name.startsWith("{")) return false;
            return SongMatch.score(song, name, song.artist, "", 0) >= SongMatch.THRESHOLD;
        } catch (Exception e) {
            // Fail open on transport errors: the strict duration gate still protects us.
            return true;
        }
    }

    /** Asks each instance for the direct CDN link; Meting answers with a redirect. */
    private String directUrl(String platform, String id) {
        return directUrl(platform, id, "");
    }

    /**
     * @param br bitrate hint ({@code 128} for the degraded pass); empty keeps the node's default
     */
    private String directUrl(String platform, String id, String br) {
        for (String base : INSTANCES) {
            String requestUrl = base + "?type=url&server=" + platform + "&id=" + id
                    + (br.isEmpty() ? "" : "&br=" + br);
            try {
                Http.Response response = Http.request(requestUrl, "", false, 3000, 4000,
                        256 * 1024);
                if (response.isRedirect()) {
                    String location = Http.absolute(requestUrl, response.location);
                    if (!location.isEmpty() && location.startsWith("http")) return location;
                    continue;
                }
                if (response.isOk() && response.isAudio()) return requestUrl;
                String body = response.body.trim();
                if (body.startsWith("http")) return body;
            } catch (Exception e) {
                Log.w(TAG, base + " unreachable: " + e.getMessage());
            }
        }
        return "";
    }

    private String text(String url) throws IOException {
        for (String base : INSTANCES) {
            try {
                Http.Response response = Http.request(url.replace(instance(0), base), "", true,
                        2500, 3000, 64 * 1024);
                if (response.isOk()) return response.body.trim();
            } catch (Exception ignored) {
            }
        }
        throw new IOException("Meting 节点不可用");
    }

    private static String instance(int index) {
        return INSTANCES[Math.min(index, INSTANCES.length - 1)];
    }
}
