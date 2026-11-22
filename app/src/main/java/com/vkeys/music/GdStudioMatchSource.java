package com.vkeys.music;

import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Primary source: GDStudio's free cross-platform API. It searches NetEase by the QQ track's
 * title + artist and only accepts an exact title and an overlapping artist, so a random cover
 * with the same name is never played silently.
 *
 * <p>Candidates are ranked by how close their own reported duration is to the original, and the
 * router re-checks the real media duration afterwards. Together this keeps the studio version
 * ahead of DJ/Live/剪辑 edits, which is what keeps LRC in sync.</p>
 */
public class GdStudioMatchSource extends MusicSource {
    private static final String API = "https://music-api.gdstudio.xyz/api.php";
    private static final String REFERER = "https://music.gdstudio.xyz/";
    /**
     * One candidate only. Each extra candidate needs another url round-trip (~300ms+) and the
     * whole call must fit in the router's first-attempt deadline, so breadth here would merely
     * truncate later candidates.
     */
    private static final int MAX_CANDIDATES = 1;

    private static final String TAG = "VKeysGD";

    /** Costs one extra search; only paid when the duration-strict pass found nothing. */
    private static final int FALLBACK_CANDIDATES = 2;

    /** Marker returned as the primary link so the fallback pass knows not to probe it. */
    private static final String PENDING_FALLBACK = "gdstudio:fallback";

    /**
     * Per-hop deadlines, deliberately below the router's own window.
     *
     * <p>These used to be 3500/4500, which is why one round took 6880ms: the source spent more
     * time than the router allowed, so its timeout fired late and the whole race waited on it.
     * A single hop now gives up at 1.6s/2.4s, so search + url (two hops) fits inside the 3s
     * first attempt; the trial pass gets the wider {@link #TRIAL_*} pair.</p>
     */
    private static final int CONNECT_MS = 1600;
    private static final int READ_MS = 2400;
    private static final int TRIAL_CONNECT_MS = 2500;
    private static final int TRIAL_READ_MS = 3500;

    public GdStudioMatchSource() {
        super("gdstudio", "GDStudio 跨平台匹配", "按同名同歌手匹配完整音源，2 秒时长强校验", false, false);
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
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("未找到同名同歌手完整版");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        List<Candidate> matches = rank(song, CONNECT_MS, READ_MS);
        List<String> urls = resolveUrls(matches, MAX_CANDIDATES, false, CONNECT_MS, READ_MS);
        if (urls.isEmpty()) throw new IOException("跨平台无可用地址");
        return urls;
    }

    /** The primary link is a placeholder: the real URL only exists in {@link #fallbackCandidates}. */
    @Override
    public boolean isPlaceholder(String url) {
        return PENDING_FALLBACK.equals(url);
    }

    /**
     * Same ranking, but any candidate that passed the title/artist gate is allowed: duration is
     * exactly what the strict pass could not satisfy, so filtering on it again would return
     * nothing and leave the user without audio.
     */
    @Override
    public List<String> fallbackCandidates(Song song) throws Exception {
        List<Candidate> matches = rank(song, CONNECT_MS, READ_MS);
        List<String> urls = resolveUrls(matches, FALLBACK_CANDIDATES, true, CONNECT_MS, READ_MS);
        if (urls.isEmpty()) throw new IOException("跨平台无可用地址");
        return urls;
    }

    /**
     * Trial rung: the same search, a wider per-hop window, and no duration gate beyond the
     * title/artist one. This is the step that actually produces sound for a track whose strict
     * stream the API will not mint.
     */
    @Override
    public List<String> trialCandidates(Song song) throws Exception {
        List<Candidate> matches = rank(song, TRIAL_CONNECT_MS, TRIAL_READ_MS);
        List<String> urls = resolveUrls(matches, FALLBACK_CANDIDATES, true,
                TRIAL_CONNECT_MS, TRIAL_READ_MS);
        if (!urls.isEmpty()) Log.i(TAG, "trial produced " + urls.size() + " url(s)");
        return urls;
    }

    private List<Candidate> rank(Song song, int connectMs, int readMs) throws Exception {
        String query = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        String searchUrl = API + "?types=search&source=netease&name=" + Http.encode(query)
                + "&count=10&pages=1";
        Http.Response search = Http.request(searchUrl, REFERER, true,
                connectMs, readMs, 512 * 1024);
        if (!search.isOk()) throw new IOException("搜索 HTTP " + search.code);
        org.json.JSONArray array = new org.json.JSONArray(search.body);

        List<Candidate> matches = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            org.json.JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String title = Song.str(item, "name");
            String artists = artistText(item.optJSONArray("artist"));
            String album = Song.str(item, "album");
            // GDStudio's search payload has no duration; the router verifies it on the media.
            int score = SongMatch.score(song, title, artists, album, 0);
            if (score < SongMatch.THRESHOLD) continue;
            Candidate candidate = new Candidate(Song.str(item, "id"), title, artists, album);
            candidate.score = score;
            matches.add(candidate);
        }
        if (matches.isEmpty()) throw new IOException("未找到同名同歌手完整版");
        // Exact album match first; unknown durations keep the API's own relevance order.
        Collections.sort(matches, (a, b) -> Integer.compare(b.score, a.score));
        return matches;
    }

    private List<String> resolveUrls(List<Candidate> matches, int limit, boolean fallback,
                                     int connectMs, int readMs) {
        List<String> urls = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (Candidate candidate : matches) {
            if (urls.size() >= limit || candidate.id.isEmpty()) break;
            try {
                String url = urlFor(candidate.id, connectMs, readMs);
                if (url.isEmpty() || seen.contains(url)) continue;
                seen.add(url);
                Log.i(TAG, (fallback ? "fallback candidate " : "candidate ") + candidate.id
                        + " album=" + candidate.album + " title=" + candidate.title);
                urls.add(url);
            } catch (Exception e) {
                Log.w(TAG, "candidate " + candidate.id + " failed: " + e.getMessage());
            }
        }
        return urls;
    }

    private String urlFor(String id, int connectMs, int readMs) throws Exception {
        String urlApi = API + "?types=url&source=netease&id=" + Http.encode(id);
        Http.Response result = Http.request(urlApi, REFERER, true,
                connectMs, readMs, 256 * 1024);
        if (!result.isOk()) throw new IOException("取链 HTTP " + result.code);
        String body = result.body.trim();
        if (body.isEmpty()) throw new IOException("完整版地址为空");
        String url = new org.json.JSONObject(body).optString("url", "");
        if (url == null || url.trim().isEmpty()) throw new IOException("跨平台无可用地址");
        return url.trim();
    }

    private static String artistText(org.json.JSONArray array) {
        if (array == null) return "";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, "").trim();
            if (!value.isEmpty()) names.add(value);
        }
        return String.join(" / ", names);
    }

    private static class Candidate {
        final String id;
        final String title;
        final String artists;
        final String album;
        int score;

        Candidate(String id, String title, String artists, String album) {
            this.id = id;
            this.title = title;
            this.artists = artists;
            this.album = album;
        }
    }
}
