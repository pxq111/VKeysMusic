package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Kugou source using only <em>unauthenticated, unsigned</em> JSON endpoints.
 *
 * <p>Kugou's signed gateway (appid/signature/mid) is deliberately not implemented here: the
 * signature scheme rotates and hand-rolling it is a maintenance trap. What remains is the legacy
 * mobile search endpoint, which replies over plain HTTP with real {@code timelength} values in
 * milliseconds. That is enough to honour the strict-duration contract at search time.</p>
 *
 * <p>Playback URLs will therefore usually be unavailable. The source fails fast with a precise
 * reason instead of stalling the router; Kugou audio is still reachable through
 * {@link MetingSource}, which bridges {@code server=kugou}.</p>
 */
public class KugouMusicSource extends MusicSource {
    private static final String TAG = "VKeysKugou";
    private static final String SEARCH = "http://mobilecdn.kugou.com/api/v3/search/song";
    private static final String SONG_INFO = "http://m.kugou.com/app/i/getSongInfo.php";
    private static final String REFERER = "http://m.kugou.com/";
    private static final String MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1";
    private static final int MAX_CANDIDATES = 3;
    private static final int MAX_DISTANCE_MS = 12000;

    public KugouMusicSource() {
        super("kugou", "酷狗 搜索直连", "免签名搜索与时长校验，取链依赖 Meting 节点", false, false);
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("酷狗需签名取链，转由 Meting");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song.durationSec <= 0) throw new IOException("缺少原曲时长，跳过酷狗");
        List<Hash> hashes = search(song);
        if (hashes.isEmpty()) throw new IOException("酷狗无时长匹配结果");

        List<String> urls = new ArrayList<>();
        for (int i = 0; i < hashes.size() && urls.size() < MAX_CANDIDATES; i++) {
            Hash hash = hashes.get(i);
            String url = playUrl(hash.hash);
            if (!url.isEmpty()) {
                Log.i(TAG, "hit hash=" + hash.hash + " dur=" + hash.durationMs
                        + " title=" + hash.title);
                urls.add(url);
            }
        }
        if (urls.isEmpty()) throw new IOException("酷狗接口未返回直链（需签名）");
        return urls;
    }

    private List<Hash> search(Song song) {
        List<Hash> result = new ArrayList<>();
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        String url = SEARCH + "?format=json&page=1&pagesize=20&keyword=" + Http.encode(keyword);
        try {
            Http.Response response = Http.request(url, REFERER, true, 3000, 4000,
                    512 * 1024, null);
            if (!response.isOk()) return result;
            JSONObject root = new JSONObject(response.body);
            JSONObject data = root.optJSONObject("data");
            JSONArray info = data == null ? null : data.optJSONArray("info");
            if (info == null) return result;
            for (int i = 0; i < info.length(); i++) {
                JSONObject item = info.optJSONObject(i);
                if (item == null) continue;
                String hash = Song.str(item, "hash");
                String title = Song.str(item, "songname");
                String singers = Song.str(item, "singername");
                String album = Song.str(item, "album_name");
                int durationMs = item.optInt("duration", 0) * 1000;
                if (durationMs <= 0) durationMs = item.optInt("timelength", 0);
                if (hash.isEmpty() || durationMs <= 0) continue;
                if (SongMatch.score(song, title, singers, album, durationMs)
                        < SongMatch.THRESHOLD) {
                    continue;
                }
                int distance = SongMatch.distance(song, durationMs);
                if (distance > MAX_DISTANCE_MS) continue;
                Hash entry = new Hash();
                entry.hash = hash;
                entry.title = title;
                entry.durationMs = durationMs;
                entry.distance = distance;
                result.add(entry);
            }
            result.sort((a, b) -> Integer.compare(a.distance, b.distance));
            Log.i(TAG, "search '" + keyword + "' -> " + result.size() + " match(es)");
        } catch (Exception e) {
            Log.w(TAG, "search failed: " + e.getMessage());
        }
        return result;
    }

    /** Returns a streamable URL or an empty string. Never throws: failure is expected here. */
    private String playUrl(String hash) {
        String url = SONG_INFO + "?cmd=playInfo&hash=" + hash;
        try {
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            headers.put("User-Agent", MOBILE_UA);
            Http.Response response = Http.request(url, REFERER, true, 2500, 3000,
                    256 * 1024, headers);
            if (!response.isOk()) return "";
            JSONObject root = new JSONObject(response.body);
            String play = Song.str(root, "url");
            return play.startsWith("http") ? play : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static class Hash {
        String hash;
        String title;
        int durationMs;
        int distance;
    }
}
