package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 酷我歌词：按歌名 + 歌手在酷我搜索到 rid，再向移动端歌词接口取时间轴，转成标准 LRC。
 *
 * <p>用于歌词竞速的“快源”：酷我接口通常比 QQ 歌词快，先拿到先展示；QQ 歌词随后到达时
 * 再和它比对，差别大就替换。任何一步失败都返回空字符串，不影响其它源。</p>
 */
final class KuwoLyrics {
    private static final String TAG = "VKeysKuwoLyrics";
    private static final String LYRIC_URL =
            "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=%s";
    private static final String REFERER = "https://m.kuwo.cn/";
    private static final int MAX_DISTANCE_MS = 12000;

    private KuwoLyrics() {
    }

    static String fetch(Song song) {
        if (song == null || song.title == null || song.title.trim().isEmpty()) return "";
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) return "";
        try {
            List<KuwoParser.Track> hits = KuwoParser.search(keyword);
            if (hits == null || hits.isEmpty()) return "";
            List<KuwoParser.Track> matched = new ArrayList<>();
            for (KuwoParser.Track track : hits) {
                int score = SongMatch.score(song, unescape(track.title), unescape(track.artist),
                        unescape(track.album), track.durationMs);
                if (score < SongMatch.THRESHOLD) continue;
                if (track.durationMs > 0
                        && SongMatch.distance(song, track.durationMs) > MAX_DISTANCE_MS) {
                    continue;
                }
                matched.add(track);
            }
            if (matched.isEmpty()) return "";
            matched.sort((a, b) -> Integer.compare(
                    SongMatch.distance(song, a.durationMs),
                    SongMatch.distance(song, b.durationMs)));
            for (int i = 0; i < Math.min(2, matched.size()); i++) {
                String lrc = fetchByRid(matched.get(i).rid);
                if (lrc != null && !lrc.trim().isEmpty()) return lrc;
            }
            return "";
        } catch (Exception e) {
            Log.w(TAG, "fetch failed for '" + song.title + "': " + e.getMessage());
            return "";
        }
    }

    private static String fetchByRid(String rid) {
        if (rid == null || rid.trim().isEmpty()) return "";
        try {
            String url = String.format(Locale.ROOT, LYRIC_URL, Http.encode(rid.trim()));
            String body = Http.getJson(url, REFERER, "", 2500, 3500);
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            if (data == null) return "";
            JSONArray list = data.optJSONArray("lrclist");
            if (list == null || list.length() == 0) return "";
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String text = Song.str(item, "lineLyric");
                String time = Song.str(item, "time");
                if (text == null || text.trim().isEmpty()) continue;
                long ms;
                try {
                    ms = Math.round(Double.parseDouble(time) * 1000.0);
                } catch (Exception e) {
                    continue;
                }
                out.append('[').append(stamp(ms)).append(']')
                        .append(text.trim()).append('\n');
            }
            return out.toString();
        } catch (Exception e) {
            Log.w(TAG, "lyric rid " + rid + " failed: " + e.getMessage());
            return "";
        }
    }

    /** Kuwo 搜索名里的 HTML 实体（如 {@code &nbsp;}）先还原，否则精确歌名比对会漏掉。 */
    private static String unescape(String value) {
        if (value == null) return "";
        return value.replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">");
    }

    private static String stamp(long ms) {
        if (ms < 0) ms = 0;
        int cs = (int) (ms / 10L);
        return String.format(Locale.ROOT, "%02d:%02d.%02d", cs / 6000, (cs % 6000) / 100,
                cs % 100);
    }
}
