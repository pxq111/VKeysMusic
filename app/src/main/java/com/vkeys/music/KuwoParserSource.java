package com.vkeys.music;

import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Kuwo source: the upgraded primary resolver.
 *
 * <p>It wraps {@link KuwoParser} in the {@link MusicSource} contract the router already speaks:
 * search by title/artist, keep only exact-title matches with a sane duration, then hand back the
 * m4a links best-first. Every link is still validated by the router's own duration gate, so a
 * mis-matched version is rejected there rather than played.</p>
 *
 * <p>Expired links and failed requests: a link minted by the gateway usually survives hours, but
 * a CDN can still reject one. {@link #candidates(Song)} therefore retries the whole chain once
 * (a fresh encrypted request mints a new signature) before reporting failure, and the service
 * surfaces the final error as a Toast. That keeps this class within the "never touch the queue /
 * fallback order" rule: retrying happens <em>inside</em> one source resolution.</p>
 */
public class KuwoParserSource extends MusicSource {
    private static final String TAG = "VKeysKuwoSource";
    private static final int MAX_CANDIDATES = 3;
    /** Search hits further apart than this are a different recording, not the same song. */
    private static final int MAX_DISTANCE_MS = 12000;

    public KuwoParserSource() {
        super("kuwo", "酷我 直连", "酷我 DES 加密解析（nmobi 网关），m4a 直链", false, false);
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "酷我直连";
    }

    @Override
    public Map<String, String> playbackHeaders() {
        return KuwoParser.playbackHeaders();
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("酷我无可用直链");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song == null) throw new IOException("没有歌曲信息");
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) throw new IOException("缺少歌名，无法搜索酷我");

        List<KuwoParser.Track> matches = searchMatches(song, keyword);
        if (matches.isEmpty()) throw new IOException("酷我无匹配歌曲");

        // Strict pass with the full budget: one hit, no retry round. A second round used to
        // double the wall-clock cost of a platform that was already failing.
        return resolveFrom(matches, 1, false);
    }

    /**
     * Trial pass. Same search, but the request is allowed to be a shortened clip and every
     * quality step is attempted, so a track that is only preview-able still makes a sound.
     *
     * <p>The router labels the result as a preview; this method only has to return *something*
     * playable. It keeps the strict duration ordering so the best-matching recording wins, but
     * prefers the cheap low-bitrate AAC step first: when the gateway is unwilling to serve the
     * full track, the low bitrate is the one that usually still answers.</p>
     */
    @Override
    public List<String> trialCandidates(Song song) throws Exception {
        if (song == null) return java.util.Collections.emptyList();
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) return java.util.Collections.emptyList();
        List<KuwoParser.Track> matches;
        try {
            matches = searchMatches(song, keyword);
        } catch (Exception e) {
            Log.w(TAG, "trial search failed: " + e.getMessage());
            return java.util.Collections.emptyList();
        }
        if (matches.isEmpty()) return java.util.Collections.emptyList();
        try {
            return resolveFrom(matches, 2, true);
        } catch (KuwoParser.HttpStatusException e) {
            // The gateway rejected the request itself; a lower quality cannot fix a 4xx.
            Log.w(TAG, "trial rejected by gateway: " + e.getMessage());
            return java.util.Collections.emptyList();
        } catch (IOException e) {
            Log.w(TAG, "trial produced nothing: " + e.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    /**
     * Turns the first {@code maxTracks} ranked hits into links.
     *
     * @param cheapFirst when true the ladder starts at the lowest bitrate instead of the best,
     *                   which is the right order for a degraded "任何能放的声音" pass
     */
    private List<String> resolveFrom(List<KuwoParser.Track> matches, int maxTracks,
                                     boolean cheapFirst) throws IOException {
        List<String> urls = new ArrayList<>();
        IOException failure = null;
        long started = android.os.SystemClock.elapsedRealtime();
        for (int i = 0; i < matches.size() && urls.size() < MAX_CANDIDATES; i++) {
            if (i >= maxTracks && !urls.isEmpty()) break;
            KuwoParser.Track track = matches.get(i);
            try {
                String url = KuwoParser.resolveById(track.rid, cheapFirst);
                if (url != null && !url.isEmpty()) {
                    Log.i(TAG, "hit rid=" + track.rid + " " + track.title + " in "
                            + (android.os.SystemClock.elapsedRealtime() - started) + "ms"
                            + (cheapFirst ? " (trial)" : ""));
                    urls.add(url);
                }
            } catch (KuwoParser.HttpStatusException e) {
                // The gateway rejected the request itself (404/403/5xx). Another rid cannot
                // change that within this race, so give the budget back immediately.
                Log.w(TAG, "rid=" + track.rid + " rejected " + e.getMessage()
                        + " after " + (android.os.SystemClock.elapsedRealtime() - started)
                        + "ms, aborting kuwo");
                throw e;
            } catch (IOException e) {
                failure = e;
                Log.w(TAG, "rid=" + track.rid + " link failed: " + e.getMessage());
            }
        }
        if (!urls.isEmpty()) return urls;
        throw failure != null ? failure : new IOException("酷我直链解析失败");
    }

    /** Exact-title, artist-preferred, closest-duration ordering of Kuwo's search hits. */
    private List<KuwoParser.Track> searchMatches(Song song, final String keyword) {
        List<KuwoParser.Track> result = new ArrayList<>();
        List<KuwoParser.Track> hits;
        long searchStarted = android.os.SystemClock.elapsedRealtime();
        try {
            hits = KuwoParser.search(keyword);
        } catch (Exception e) {
            Log.w(TAG, "search failed after "
                    + (android.os.SystemClock.elapsedRealtime() - searchStarted) + "ms: "
                    + e.getMessage());
            return result;
        }
        long searchMs = android.os.SystemClock.elapsedRealtime() - searchStarted;
        for (KuwoParser.Track track : hits) {
            int durationMs = track.durationMs;
            int score = SongMatch.score(song, track.title, track.artist, track.album, durationMs);
            if (score < SongMatch.THRESHOLD) continue;
            if (durationMs > 0 && SongMatch.distance(song, durationMs) > MAX_DISTANCE_MS) continue;
            result.add(track);
        }
        final Song target = song;
        result.sort((a, b) -> Integer.compare(
                SongMatch.distance(target, a.durationMs), SongMatch.distance(target, b.durationMs)));
        Log.i(TAG, "search '" + keyword + "' -> " + hits.size() + " hit(s), "
                + result.size() + " match(es) in " + searchMs + "ms");
        return result;
    }
}
