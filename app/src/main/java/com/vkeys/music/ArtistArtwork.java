package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 歌手图片并发抓取：不依赖内置写真库，任意歌手都能拿到头像/背景。
 *
 * <p>两个免 Cookie 源并发跑，谁先返回有效图片 URL 就用谁：</p>
 * <ol>
 *   <li><b>网易云</b> {@code /api/search/get/web?type=100} → 直接给 {@code picUrl}；</li>
 *   <li><b>QQ 音乐</b> {@code client_search_cp} → 取第一条歌曲的 {@code singer[0].mid}，
 *       拼 {@code y.qq.com/music/photo_new/T001R800x800M000<mid>.jpg}。</li>
 * </ol>
 * <p>内置 Curated 写真仍作为最快路径先试（本地资源，零延迟），失败才走网络。</p>
 */
final class ArtistArtwork {
    private static final String TAG = "VKeysArtistArt";
    private static final int TIMEOUT_MS = 6000;

    private ArtistArtwork() {
    }

    /** One result: a direct image URL, or 0 for a packaged drawable. */
    static final class Art {
        final String url;
        final int resId;

        Art(String url, int resId) {
            this.url = url == null ? "" : url;
            this.resId = resId;
        }

        boolean valid() {
            return resId != 0 || !url.isEmpty();
        }
    }

    /**
     * Resolves the best artwork for an artist. Local curated portrait wins instantly; otherwise
     * the two network lookups race and the first valid image URL is returned.
     */
    static Art fetch(String artistName, ExecutorService pool) {
        if (artistName == null || artistName.trim().isEmpty() || pool == null) return null;
        final String name = artistName.trim();

        // 1. Instant local hit (no network at all).
        Curated.Artist known = ArtistPages.findArtist(name);
        if (known != null && known.portraitRes != 0) {
            return new Art("", known.portraitRes);
        }

        // 2. Network race: two independent sources, first valid result wins.
        ExecutorCompletionService<Art> cs = new ExecutorCompletionService<>(pool);
        List<Future<Art>> futures = new ArrayList<>();
        futures.add(cs.submit(new NeteaseLookup(name)));
        futures.add(cs.submit(new QqLookup(name)));
        try {
            for (int i = 0; i < futures.size(); i++) {
                Future<Art> f = cs.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS);
                if (f == null) break;
                Art art = f.get();
                if (art != null && art.valid()) {
                    cancelAll(futures);
                    return art;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "artwork race failed: " + e.getMessage());
        } finally {
            cancelAll(futures);
        }
        return null;
    }

    private static void cancelAll(List<Future<Art>> futures) {
        for (Future<Art> f : futures) {
            if (!f.isDone()) f.cancel(true);
        }
    }

    /** Netease artist search: type=100 returns artists with a ready picUrl. */
    private static final class NeteaseLookup implements Callable<Art> {
        private final String name;

        NeteaseLookup(String name) {
            this.name = name;
        }

        @Override
        public Art call() throws Exception {
            String url = "https://music.163.com/api/search/get/web?s=" + Http.encode(name)
                    + "&type=100&limit=5&offset=0";
            String body = Http.getJson(url, "https://music.163.com/", null, 2500, 4500);
            JSONObject root = new JSONObject(body);
            JSONObject result = root.optJSONObject("result");
            JSONArray artists = result == null ? null : result.optJSONArray("artists");
            if (artists == null) return null;
            // Prefer an exact name match; otherwise take the first artist with a picture.
            String fallback = "";
            for (int i = 0; i < artists.length(); i++) {
                JSONObject a = artists.optJSONObject(i);
                if (a == null) continue;
                String pic = Song.str(a, "picUrl");
                if (!pic.startsWith("http")) continue;
                String picUrl = pic.replace("http://", "https://");
                if (fallback.isEmpty()) fallback = picUrl;
                String artistName = Song.str(a, "name");
                if (ArtistPages.normalize(artistName).equals(ArtistPages.normalize(name))) {
                    return new Art(picUrl, 0);
                }
            }
            return fallback.isEmpty() ? null : new Art(fallback, 0);
        }
    }

    /** QQ song search: the first hit's singer mid builds the 800px portrait CDN URL. */
    private static final class QqLookup implements Callable<Art> {
        private final String name;

        QqLookup(String name) {
            this.name = name;
        }

        @Override
        public Art call() throws Exception {
            String url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w="
                    + Http.encode(name) + "&format=json&n=10&p=1";
            String body = Http.getJson(url, "https://y.qq.com/", null, 2500, 4500);
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            JSONObject songNode = data == null ? null : data.optJSONObject("song");
            JSONArray songs = songNode == null ? null : songNode.optJSONArray("list");
            if (songs == null) return null;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                JSONArray singers = song.optJSONArray("singer");
                if (singers == null || singers.length() == 0) continue;
                JSONObject singer = singers.optJSONObject(0);
                if (singer == null) continue;
                String singerName = Song.str(singer, "name");
                String mid = Song.str(singer, "mid");
                if (mid.isEmpty()) continue;
                String pic = "https://y.qq.com/music/photo_new/T001R800x800M000" + mid + ".jpg";
                if (ArtistPages.normalize(singerName).contains(ArtistPages.normalize(name))
                        || ArtistPages.normalize(name).contains(ArtistPages.normalize(singerName))) {
                    return new Art(pic, 0);
                }
                // No exact name match yet: keep the first as a fallback.
                if (i == 0) {
                    // continue looking for a better match, but remember this one
                    fallback = pic;
                }
            }
            return fallback == null ? null : new Art(fallback, 0);
        }

        private String fallback = null;
    }
}
