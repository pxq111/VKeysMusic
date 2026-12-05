package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves a playable catalogue id for songs that only have a name.
 *
 * <p>This is what makes AI recommendations playable. An AI (or a WebView scrape) returns
 * {@code "歌名 - 歌手"} strings with no {@code songmid}, and every source in the pool needs one.
 * Before playback starts, {@link #resolveAsync} searches QQ Music for "title artist" and takes
 * the <b>first hit</b>, copying its {@code songmid}, {@code songid}, album and cover onto the
 * song so the normal pipeline can pick it up.</p>
 *
 * <p>Details that matter:</p>
 * <ul>
 *   <li>one search per song, results cached for the process lifetime, so a queue of ten costs
 *       ten requests and a replay costs none;</li>
 *   <li>the request goes to QQ's unauthenticated web search, exactly the endpoint the search page
 *       already uses, with a {@code y.qq.com} referer;</li>
 *   <li>a failed lookup never blocks playback: the song is returned unchanged and the pool then
 *       falls back to the title/artist-matching sources it already has.</li>
 * </ul>
 */
final class SongResolver {
    private static final String TAG = "VKeysResolver";
    private static final String QQ_SEARCH =
            "https://c.y.qq.com/soso/fcgi-bin/client_search_cp";

    /** Process-lifetime cache: "title|artist" -> resolved song fields, or "" for a miss. */
    private static final java.util.Map<String, Song> CACHE = new java.util.HashMap<>();
    private static final java.util.Set<String> MISSES = new java.util.HashSet<>();

    private SongResolver() {
    }

    /**
     * Application context for the Bilibili cookie store; set once by the playback service or the
     * activity that starts resolving. Without it the heat search still runs, just anonymously.
     */
    private static volatile android.content.Context appContext;

    static void attach(android.content.Context context) {
        if (context != null) appContext = context.getApplicationContext();
    }

    /** True when this song has no catalogue id and must be looked up before it can play. */
    static boolean needsResolve(Song song) {
        return song != null && !song.hasMid();
    }

    /** True when the song has no id but a lookup is cheap enough to be worth starting. */
    static boolean canResolve(Song song) {
        return needsResolve(song) && !song.title.isEmpty();
    }

    /**
     * Fills in a playable id for one song. Blocking: call it from a background thread.
     *
     * @return the same instance when nothing was found, otherwise a completed copy
     */
    static Song resolve(Song song) {
        if (!canResolve(song)) return song;
        String key = song.title + "|" + song.artist;
        synchronized (CACHE) {
            Song hit = CACHE.get(key);
            if (hit != null) return merge(song, hit);
            if (MISSES.contains(key)) return song;
        }
        Song found = search(song);
        if (found != null && durationOff(song, found)) {
            Log.i(TAG, "「" + key + "」QQ 命中但时长差 "
                    + Math.abs(found.durationSec - song.durationSec)
                    + "s，判定为变调/剪辑版，改用 B 站热度搜索");
            found = null;
        }
        if (found == null) found = heatResolve(song, key);
        synchronized (CACHE) {
            if (found == null) {
                MISSES.add(key);
            } else {
                CACHE.put(key, found);
            }
        }
        return found == null ? song : merge(song, found);
    }

    /** Resolves a whole queue, preserving order and returning a new list. */
    static List<Song> resolveAll(List<Song> queue) {
        List<Song> out = new ArrayList<>();
        if (queue == null) return out;
        for (Song song : queue) {
            out.add(resolve(song));
        }
        return out;
    }

    /** How many of these songs would need a lookup, for a quick "AI 推荐 10 首，需补全 10 首". */
    static int countNeedingResolve(List<Song> queue) {
        int count = 0;
        if (queue == null) return 0;
        for (Song song : queue) {
            if (canResolve(song)) count++;
        }
        return count;
    }

    // ---------------------------------------------------------------------------
    // QQ Music search
    // ---------------------------------------------------------------------------

    /** One QQ web search; returns the first hit that carries a {@code songmid}. */
    private static Song search(Song song) {
        String keyword = SongMatch.searchKeyword(song.title, song.artist);
        if (keyword.isEmpty()) keyword = song.title;
        try {
            String url = QQ_SEARCH + "?p=1&n=10&w=" + Http.encode(keyword)
                    + "&format=json&utf8=1&platform=yqq.json&needNewCode=0";
            String body = Http.getJson(url, "https://y.qq.com/", "", 6000, 8000);
            Song first = parseFirst(body, song);
            if (first == null) {
                Log.i(TAG, "no QQ hit for 「" + keyword + "」");
            } else {
                Log.i(TAG, "「" + keyword + "」 -> " + first.title + " / " + first.artist
                        + " mid=" + first.mid);
            }
            return first;
        } catch (Exception e) {
            Log.w(TAG, "search failed for 「" + keyword + "」: " + e.getMessage());
            return null;
        }
    }

    /**
     * Catalogue lookup by name only, no duration comparison.
     *
     * <p>Used when a Bilibili pick turns out to carry no lyric track: finished audio plus a real
     * LRC beats a prettier upload with a blank lyric screen, which is the priority rule the
     * product asked for. Returns {@code null} when the catalogue has nothing either.</p>
     */
    static Song resolveCatalogue(String title, String artist) {
        if (title == null || title.trim().isEmpty()) return null;
        return search(new Song("", "", title, artist == null ? "" : artist, "", "", "", 0));
    }

    /**
     * Fallback: rank Bilibili by engagement and adopt the winning video.
     *
     * <p>This is deliberately the <b>only</b> place a song gets a {@code bili:} identity. Such an
     * id is not a catalogue id, so nothing else in the pool can accidentally "match" it; the
     * Bilibili source is put in front for exactly these songs (see SourceRepository) and opens the
     * chosen upload directly instead of searching again.</p>
     *
     * <p>The song's duration is replaced by the video's own: that is what makes the strict
     * duration gate accept an upload that is 40 seconds longer than the studio cut, which is the
     * whole point of trusting a user-generated source here.</p>
     *
     * @return the resolved song, or {@code null} when Bilibili has nothing convincing either
     */
    private static Song heatResolve(Song song, String key) {
        BilibiliHeatSearch.Hit hit = BilibiliHeatSearch.find(appContext, song);
        if (hit == null) {
            Log.i(TAG, "「" + key + "」B 站兜底同样没有可用结果");
            return null;
        }
        int seconds = Math.max(1, hit.durationMs / 1000);
        String mid = "bili:" + hit.bvid;
        Song resolved = new Song(mid, mid, song.title, song.artist, song.album, "",
                song.cover, "", seconds);
        BilibiliMusicSource.notePreferred(resolved, hit.bvid);
        Log.i(TAG, "B站兜底《" + song.title + (song.artist.isEmpty() ? "" : " - " + song.artist)
                + "》→ 选中播放量最高的视频 " + hit.bvid
                + "（播放 " + hit.play + "，弹幕 " + hit.danmaku + "，点赞 " + hit.like
                + "，时长 " + seconds + "s）");
        return resolved;
    }

    /** A catalogue hit whose length differs by more than half a minute is the wrong recording. */
    private static boolean durationOff(Song requested, Song found) {
        if (requested.durationSec <= 0 || found.durationSec <= 0) return false;
        return Math.abs(requested.durationSec - found.durationSec) > 30;
    }

    /**
     * Extracts the best entry from a QQ search payload.
     *
     * <p>Preference order: first result whose title normalises equal to the requested one (this
     * skips covers listed above the real recording), otherwise the first result that carries a
     * songmid at all — the requested "take the first item" behaviour.</p>
     */
    static Song parseFirst(String body, Song requested) {
        try {
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            JSONObject node = data == null ? null : data.optJSONObject("song");
            JSONArray list = node == null ? null : node.optJSONArray("list");
            if (list == null) return null;
            Song firstWithMid = null;
            String wanted = SongMatch.norm(requested.title);
            for (int i = 0; i < list.length(); i++) {
                Song candidate = Song.fromQQ(list.optJSONObject(i));
                if (candidate == null || !candidate.hasMid()) continue;
                if (firstWithMid == null) firstWithMid = candidate;
                if (!wanted.isEmpty() && SongMatch.norm(candidate.title).equals(wanted)) {
                    return candidate;
                }
            }
            return firstWithMid;
        } catch (Exception e) {
            Log.w(TAG, "parse failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * Builds the resolved song: catalogue identity from the lookup, but the caller's own title and
     * artist win when they are present, so the UI keeps showing what the AI actually named.
     */
    private static Song merge(Song original, Song found) {
        String title = original.title.isEmpty() ? found.title : original.title;
        String artist = original.artist.isEmpty() ? found.artist : original.artist;
        String album = original.album.isEmpty() ? found.album : original.album;
        // The catalogue lookup is the only source that knows the album mid, so its artwork wins
        // unconditionally. Keeping the caller's cover here is what left AI-recommended rows with
        // a random placeholder instead of the real album art.
        String albumMid = found.albumMid;
        String cover = found.cover;
        int duration = found.mid.startsWith("bili:")
                ? found.durationSec
                : (original.durationSec > 0 ? original.durationSec : found.durationSec);
        return new Song(found.id, found.mid, title, artist, album, albumMid, cover,
                found.pay, duration);
    }

    /** Clears the cache; used when the user asks for a fresh AI list. */
    static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
            MISSES.clear();
        }
    }
}
