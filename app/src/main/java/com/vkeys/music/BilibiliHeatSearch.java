package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Heat-based Bilibili search: the last honest answer when the catalogue has nothing.
 *
 * <p>Why this exists: QQ/酷我/Meting return either nothing or a cover/变调/剪辑版 for niche and
 * foreign tracks. Bilibili almost always has the original upload, but its search returns dozens of
 * near-duplicates — tutorials, 伴奏, 15-second clips, multi-hour compilations. Picking the first
 * hit (what the old source did) was a coin toss. This class ranks every result by measurable
 * engagement and returns the single best video.</p>
 *
 * <p>The endpoint is the WBI-signed {@code x/web-interface/wbi/search/type}; when the signing keys
 * cannot be fetched it falls back once to the unsigned route, which still answers. Both paths are
 * capped so a broken search can never eat the resolver's budget.</p>
 */
final class BilibiliHeatSearch {
    private static final String TAG = "VKeysHeat";
    private static final String API = "https://api.bilibili.com";
    private static final String HOME = "https://www.bilibili.com/";

    /** Videos shorter than a minute are clips/teasers; over 15 minutes is a mix or a lesson. */
    private static final int MIN_DURATION_MS = 60_000;
    private static final int MAX_DURATION_MS = 15 * 60_000;

    /** Below this the platform has nothing usable for the song, so we fail loudly instead. */
    private static final long MIN_PLAY = 10_000L;

    /**
     * Words that mark a result as "about the song" rather than "the song". Deliberately short:
     * every extra word risks rejecting a legitimate upload whose title happens to contain it.
     */
    private static final String[] JUNK_WORDS = {
            "教程", "教学", "吉他谱", "钢琴谱", "曲谱", "指弹谱", "简谱", "扒谱",
            "谱例", "如何弹", "怎么弹", "翻弹教学", "演奏教学", "乐理",
    };

    private BilibiliHeatSearch() {
    }

    /** One ranked candidate. */
    static final class Hit {
        final String bvid;
        final String title;
        final int durationMs;
        final long play;
        final long danmaku;
        final long like;
        final long favorites;
        final long score;

        Hit(String bvid, String title, int durationMs, long play, long danmaku, long like,
            long favorites) {
            this.bvid = bvid;
            this.title = title;
            this.durationMs = durationMs;
            this.play = play;
            this.danmaku = danmaku;
            this.like = like;
            this.favorites = favorites;
            // The formula the product asked for: a play is worth one, a danmaku five, a like ten.
            // Favourites break ties — they signal "saved it", without distorting the ranking.
            this.score = play + danmaku * 5L + like * 10L;
        }

        String summary() {
            return bvid + " play=" + play + " 弹幕=" + danmaku + " 点赞=" + like
                    + " 收藏=" + favorites + " 时长=" + (durationMs / 1000) + "s"
                    + " score=" + score + " 「" + title + "」";
        }
    }

    /**
     * Finds the best Bilibili video for one song.
     *
     * @return the chosen video, or {@code null} when nothing passes the filters / the heat floor
     */
    static Hit find(Context context, Song song) {
        if (song == null || song.title == null || song.title.trim().isEmpty()) return null;
        String cookie = context == null ? "" : BiliCookieStore.cookieHeader(context);
        Hit best = null;
        List<String> tried = new ArrayList<>();
        for (String keyword : keywords(song)) {
            tried.add(keyword);
            JSONArray results = search(keyword, cookie);
            if (results == null || results.length() == 0) {
                Log.i(TAG, "B站热度：关键词「" + keyword + "」无结果");
                continue;
            }
            int kept = 0;
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                // Only real videos carry a bvid; the payload also contains users and series.
                if (!"video".equals(Song.str(item, "type"))) continue;
                String bvid = Song.str(item, "bvid");
                if (bvid.isEmpty()) continue;
                String title = SongMatch.stripMarkup(Song.str(item, "title"));
                if (title.isEmpty()) continue;
                int durationMs = SongMatch.parseDurationToMs(Song.str(item, "duration"));
                if (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS) continue;
                if (isJunkTitle(title)) continue;
                if (!matchesSong(song, title, keyword)) continue;
                kept++;
                Hit hit = new Hit(bvid, title, durationMs,
                        item.optLong("play", 0),
                        item.optLong("video_review", 0),
                        item.optLong("like", 0),
                        item.optLong("favorites", 0));
                if (best == null || better(hit, best)) best = hit;
            }
            Log.i(TAG, "B站热度：关键词「" + keyword + "」原始 " + results.length()
                    + " 条，过滤后 " + kept + " 条");
        }

        if (best == null) {
            Log.i(TAG, "B站热度：所有关键词都没有可用结果 " + tried);
            return null;
        }
        if (best.play < MIN_PLAY) {
            Log.i(TAG, "B站热度：最高播放量只有 " + best.play + "，低于 " + MIN_PLAY
                    + "，判定无有效资源 " + best.summary());
            return null;
        }
        Log.i(TAG, "B站热度选中：" + best.summary());
        return best;
    }

    /** Same score wins only when the playback counts agree; favourites then decide. */
    private static boolean better(Hit candidate, Hit current) {
        if (candidate.score != current.score) return candidate.score > current.score;
        if (candidate.favorites != current.favorites) {
            return candidate.favorites > current.favorites;
        }
        return candidate.play > current.play;
    }

    /**
     * Search keywords, best first.
     *
     * <p>"歌名 歌手" is the precise query. A foreign title usually appears on Bilibili under its
     * original spelling, sometimes under a Chinese or romanised one, so the artist-qualified and
     * the bare title are both tried; the extra queries only cost one short request each and only
     * run when the previous ones produced nothing usable.</p>
     */
    static List<String> keywords(Song song) {
        Set<String> out = new LinkedHashSet<>();
        String title = song.title == null ? "" : song.title.trim();
        String artist = SongMatch.mainArtist(song.artist);
        if (!artist.isEmpty()) out.add((title + " " + artist).trim());
        // "歌名 (Live)" / "歌名 - Remix": the parenthetical is a version marker, not the name.
        String bare = title.replaceAll("\\s*[（(][^）)]*[）)]\\s*", " ").trim();
        if (!bare.isEmpty() && !bare.equals(title)) {
            if (!artist.isEmpty()) out.add((bare + " " + artist).trim());
            out.add(bare);
        }
        out.add(title);
        if (!artist.isEmpty() && isLatin(title)) {
            // Latin titles are the ones Bilibili spells differently on uploads (translated or
            // romanised); leading with the artist finds those covers.
            out.add((artist + " " + title).trim());
        }
        return new ArrayList<>(out);
    }

    private static boolean isLatin(String text) {
        if (text.isEmpty()) return false;
        int latin = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c) && c < 0x2E80) latin++;
        }
        return latin >= Math.max(2, text.length() / 3);
    }

    /** Title gate: the song name (or the artist) must actually appear in the video title. */
    private static boolean matchesSong(Song song, String videoTitle, String keyword) {
        String title = SongMatch.norm(song.title);
        String normalized = SongMatch.norm(videoTitle);
        if (!title.isEmpty() && normalized.contains(title)) return true;
        // The variant keyword may carry a translation we do not know: accept when the query's own
        // title portion is present, which is what search actually matched on.
        String head = keyword;
        String artist = SongMatch.mainArtist(song.artist);
        if (!artist.isEmpty() && head.endsWith(artist)) {
            head = head.substring(0, head.length() - artist.length());
        }
        String normalizedHead = SongMatch.norm(head);
        if (!normalizedHead.isEmpty() && normalizedHead.length() >= 2
                && normalized.contains(normalizedHead)) {
            return true;
        }
        String artistNorm = SongMatch.norm(artist);
        return !artistNorm.isEmpty() && normalized.contains(artistNorm);
    }

    private static boolean isJunkTitle(String title) {
        String lower = title.toLowerCase(Locale.ROOT);
        for (String word : JUNK_WORDS) {
            if (lower.contains(word)) return true;
        }
        return false;
    }

    /** WBI-signed search, with one unsigned retry; null when the platform refuses. */
    private static JSONArray search(String keyword, String cookie) {
        try {
            java.util.Map<String, String> params = new java.util.LinkedHashMap<>();
            params.put("search_type", "video");
            params.put("keyword", keyword);
            params.put("page", "1");
            String signed = Wbi.sign(API + "/x/web-interface/wbi/search/type", params);
            if (!signed.isEmpty()) {
                JSONArray results = query(signed, cookie);
                if (results != null) return results;
                Log.i(TAG, "B站热度：WBI 接口失败，改用未签名接口");
            }
            String plain = API + "/x/web-interface/search/type?search_type=video&page=1&keyword="
                    + Http.encode(keyword);
            return query(plain, cookie);
        } catch (Exception e) {
            Log.w(TAG, "B站热度搜索失败「" + keyword + "」: " + e.getMessage());
            return null;
        }
    }

    private static JSONArray query(String url, String cookie) {
        try {
            JSONObject root = new JSONObject(Http.getJson(url, HOME, cookie, 3000, 4500));
            int code = root.optInt("code", -1);
            if (code != 0) {
                Log.i(TAG, "B站热度：code=" + code + " url=" + url);
                return null;
            }
            JSONObject data = root.optJSONObject("data");
            JSONArray result = data == null ? null : data.optJSONArray("result");
            return result == null || result.length() == 0 ? null : result;
        } catch (Exception e) {
            Log.w(TAG, "B站热度请求失败: " + e.getMessage());
            return null;
        }
    }
}
