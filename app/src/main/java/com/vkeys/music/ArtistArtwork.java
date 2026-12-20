package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 歌手写真并发抓取：头像与背景分离，背景在一个短窗口内尽可能收集多张，做成写真集。
 *
 * <p>免 Cookie 的两个源并发跑，谁先返回就把图收进池子：</p>
 * <ol>
 *   <li><b>网易云</b> {@code /api/search/get/web?type=100} → 最多 5 个同名/相近歌手的 picUrl；</li>
 *   <li><b>QQ 音乐</b> {@code client_search_cp} → 多条歌曲的 singer mid 拼写真 URL。</li>
 * </ol>
 * <p>{@link #COLLECT_MS} 窗口内收集到的所有图都作为背景写真（去重），头像单独挑一张
 * （内置写真 → 精确匹配的网图 → 第一张）。内置 Curated 写真仍是零延迟最快路径。</p>
 */
final class ArtistArtwork {
    private static final String TAG = "VKeysArtistArt";
    /** 写真集收集窗口：0.5 秒内抢到的图都收进相册，超时就不再等慢源。 */
    private static final long COLLECT_MS = 500L;

    private ArtistArtwork() {
    }

    /** The artwork bundle for one artist: one avatar + a gallery of full-size backdrop URLs. */
    static final class Bundle {
        /** Packaged portrait resource for the avatar, or 0. */
        int avatarRes = 0;
        /** Remote avatar URL (used only when avatarRes == 0). */
        String avatarUrl = "";
        /** Full-size backdrop photos, never downscaled by the 512px cover cache. */
        final List<String> backdrops = new ArrayList<>();

        boolean hasBackdrops() {
            return !backdrops.isEmpty();
        }
    }

    /**
     * Resolves artwork for an artist. Local curated portrait is the instant avatar; the two
     * network sources race within {@link #COLLECT_MS} and every image found joins the gallery.
     */
    static Bundle fetch(String artistName, ExecutorService pool) {
        if (artistName == null || artistName.trim().isEmpty() || pool == null) return null;
        final String name = artistName.trim();
        Bundle bundle = new Bundle();

        // 1. Instant local avatar + its remote portrait as a first backdrop.
        Curated.Artist known = ArtistPages.findArtist(name);
        if (known != null) {
            if (known.portraitRes != 0) bundle.avatarRes = known.portraitRes;
            if (known.cover != null && !known.cover.isEmpty()) {
                bundle.backdrops.add(known.cover);
            }
        }

        // 2. Network race: two independent sources, collect everything that arrives in time.
        ExecutorCompletionService<List<Hit>> cs = new ExecutorCompletionService<>(pool);
        List<Future<List<Hit>>> futures = new ArrayList<>();
        futures.add(cs.submit(new NeteaseLookup(name)));
        futures.add(cs.submit(new QqLookup(name)));
        long deadline = System.currentTimeMillis() + COLLECT_MS;
        List<Hit> hits = new ArrayList<>();
        try {
            for (int i = 0; i < futures.size(); i++) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) break;
                Future<List<Hit>> f = cs.poll(remaining, TimeUnit.MILLISECONDS);
                if (f == null) break;
                List<Hit> got = f.get();
                if (got != null) hits.addAll(got);
            }
        } catch (Exception e) {
            Log.w(TAG, "artwork race failed: " + e.getMessage());
        } finally {
            for (Future<List<Hit>> f : futures) {
                if (!f.isDone()) f.cancel(true);
            }
        }

        // Exact-name matches first, then the rest, de-duplicated.
        Collections.sort(hits, (a, b) -> {
            if (a.exact != b.exact) return a.exact ? -1 : 1;
            return 0;
        });
        Set<String> seen = new LinkedHashSet<>();
        for (Hit hit : hits) {
            if (hit.url == null || hit.url.isEmpty()) continue;
            if (seen.add(hit.url)) bundle.backdrops.add(hit.url);
        }

        // Avatar: keep the curated one; otherwise take the first exact (or any) network image.
        if (bundle.avatarRes == 0 && !bundle.backdrops.isEmpty()) {
            bundle.avatarUrl = bundle.backdrops.get(0);
        }
        return bundle;
    }

    /** One image with a flag telling whether the artist name matched exactly. */
    private static final class Hit {
        final String url;
        final boolean exact;

        Hit(String url, boolean exact) {
            this.url = url;
            this.exact = exact;
        }
    }

    /** Netease artist search: up to five artists, each with a ready picUrl. */
    private static final class NeteaseLookup implements Callable<List<Hit>> {
        private final String name;

        NeteaseLookup(String name) {
            this.name = name;
        }

        @Override
        public List<Hit> call() throws Exception {
            String url = "https://music.163.com/api/search/get/web?s=" + Http.encode(name)
                    + "&type=100&limit=5&offset=0";
            String body = Http.getJson(url, "https://music.163.com/", null, 2500, 4500);
            JSONObject root = new JSONObject(body);
            JSONObject result = root.optJSONObject("result");
            JSONArray artists = result == null ? null : result.optJSONArray("artists");
            List<Hit> out = new ArrayList<>();
            if (artists == null) return out;
            for (int i = 0; i < artists.length(); i++) {
                JSONObject a = artists.optJSONObject(i);
                if (a == null) continue;
                String pic = Song.str(a, "picUrl");
                if (!pic.startsWith("http")) continue;
                boolean exact = ArtistPages.normalize(Song.str(a, "name"))
                        .equals(ArtistPages.normalize(name));
                out.add(new Hit(pic.replace("http://", "https://"), exact));
            }
            return out;
        }
    }

    /** QQ song search: each hit's singer mid builds the 800px portrait CDN URL. */
    private static final class QqLookup implements Callable<List<Hit>> {
        private final String name;

        QqLookup(String name) {
            this.name = name;
        }

        @Override
        public List<Hit> call() throws Exception {
            String url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w="
                    + Http.encode(name) + "&format=json&n=10&p=1";
            String body = Http.getJson(url, "https://y.qq.com/", null, 2500, 4500);
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            JSONObject songNode = data == null ? null : data.optJSONObject("song");
            JSONArray songs = songNode == null ? null : songNode.optJSONArray("list");
            List<Hit> out = new ArrayList<>();
            if (songs == null) return out;
            Set<String> mids = new LinkedHashSet<>();
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                JSONArray singers = song.optJSONArray("singer");
                if (singers == null || singers.length() == 0) continue;
                JSONObject singer = singers.optJSONObject(0);
                if (singer == null) continue;
                String mid = Song.str(singer, "mid");
                if (mid.isEmpty() || !mids.add(mid)) continue;
                boolean exact = ArtistPages.normalize(Song.str(singer, "name"))
                        .equals(ArtistPages.normalize(name));
                out.add(new Hit("https://y.qq.com/music/photo_new/T001R800x800M000"
                        + mid + ".jpg", exact));
            }
            return out;
        }
    }
}
