package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Discover feed backed by NetEase's public playlist endpoint.
 *
 * <p>Latency notes, learned the hard way: this endpoint answers in 1.5–4 s per playlist. Fetching
 * the curated ids one by one therefore took 15–30 s and the grid looked like it was hanging
 * forever. Three changes fix that:</p>
 * <ol>
 *   <li>requests run <b>in parallel</b>, so the grid is ready in roughly one request's time;</li>
 *   <li>every request carries a hard deadline ({@link #REQUEST_TIMEOUT_MS}) and the whole batch
 *       carries an even stricter one, so a hung socket can never leave the UI spinning;</li>
 *   <li>a partial result is always preferable to no result — whatever arrived is shown.</li>
 * </ol>
 *
 * <p>Playback is not resolved here. A NetEase track has no QQ {@code songmid}, so the contents
 * page shows the tracks as metadata and resolves each one only when the user actually taps it.
 * That keeps opening a playlist instant instead of waiting for dozens of searches.</p>
 */
final class DiscoverApi {
    private static final String TAG = "VKeysDiscover";

    /** Curated public playlist ids, stable and widely known collections. */
    private static final long[] PLAYLIST_IDS = {
            3778678L,   // 云音乐热歌榜
            3779629L,   // 云音乐新歌榜
            19723756L,  // 飙升榜
            2884035L,   // 原创歌曲榜
            991319590L, // 说唱榜
            5059633706L,// 治愈系
            5695413058L,// 经典老歌
            3778675L,   // 欧美
            // Scene playlists for the "精选歌单" tab.
            1544614542L, // 学习
            752712746L,  // 助眠
            654217976L,  // 运动
            2884042L,    // 通勤
            2887529L,    // 民谣
            19724743L    // 电子
    };

    /** Scene playlists shown first on the "精选歌单" tab, with a human label. */
    static final String[][] SCENES = {
            {"1544614542", "专注学习"},
            {"752712746", "安睡助眠"},
            {"654217976", "运动燃脂"},
            {"2884042", "通勤路上"},
            {"2887529", "民谣时光"},
            {"19724743", "电子脉冲"}
    };

    private static final String DETAIL =
            "https://music.163.com/api/playlist/detail?id=";
    private static final String REFERER = "https://music.163.com/";

    /** Per-request deadline. Generous for 4 s responses, tight enough to fail visibly. */
    private static final int REQUEST_TIMEOUT_MS = 8000;
    /** Whole-batch deadline: the grid must resolve or fail within this window. */
    private static final long BATCH_TIMEOUT_MS = 10000L;

    private DiscoverApi() {
    }

    /** One tile in the discover grid. */
    static final class Playlist {
        final String id;
        final String name;
        final String cover;
        final int trackCount;
        final String creator;

        Playlist(String id, String name, String cover, int trackCount, String creator) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.cover = cover == null ? "" : cover;
            this.trackCount = trackCount;
            this.creator = creator == null ? "" : creator;
        }
    }

    /**
     * Fetches the curated playlists in parallel with a hard deadline.
     *
     * @return whatever resolved before the deadline; empty only when every request failed
     */
    static List<Playlist> load() {
        List<Playlist> out = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(PLAYLIST_IDS.length);
        List<Future<Playlist>> futures = new ArrayList<>();
        try {
            for (final long id : PLAYLIST_IDS) {
                futures.add(pool.submit(new Callable<Playlist>() {
                    @Override
                    public Playlist call() {
                        return fetchOne(id);
                    }
                }));
            }
            long deadline = System.currentTimeMillis() + BATCH_TIMEOUT_MS;
            for (Future<Playlist> future : futures) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) break;
                try {
                    Playlist playlist = future.get(remaining, TimeUnit.MILLISECONDS);
                    if (playlist != null && !playlist.name.isEmpty()) out.add(playlist);
                } catch (TimeoutException e) {
                    future.cancel(true);
                    Log.w(TAG, "playlist request timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    Log.w(TAG, "playlist request failed: " + e.getCause());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        Log.i(TAG, "loaded " + out.size() + "/" + PLAYLIST_IDS.length + " playlists");
        return out;
    }

    private static Playlist fetchOne(long id) {
        try {
            String body = Http.getJson(DETAIL + id, REFERER, "", REQUEST_TIMEOUT_MS,
                    REQUEST_TIMEOUT_MS);
            JSONObject root = new JSONObject(body);
            JSONObject result = root.optJSONObject("result");
            if (result == null) return null;
            String name = result.optString("name", "");
            String cover = result.optString("coverImgUrl", "");
            if (cover.isEmpty()) cover = result.optString("picUrl", "");
            int tracks = result.optInt("trackCount", 0);
            String creator = "";
            JSONObject user = result.optJSONObject("creator");
            if (user != null) creator = user.optString("nickname", "");
            return new Playlist(String.valueOf(id), name, cover, tracks, creator);
        } catch (Exception e) {
            Log.w(TAG, "playlist " + id + " failed: " + e.getMessage());
            return null;
        }
    }

    /** A track row; {@code qqMid} is filled in lazily when the user plays it. */
    static final class Track {
        final String title;
        final String artist;
        final String album;
        final String cover;
        final int durationSec;

        Track(String title, String artist, String album, String cover, int durationSec) {
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.cover = cover == null ? "" : cover;
            this.durationSec = Math.max(0, durationSec);
        }

        /** Behaves like a pure-display Song so the existing list adapter can render it. */
        Song asSong() {
            return new Song("", "", title, artist, album, cover, "", durationSec);
        }
    }

    /** Album cover of the playlist, used as the per-track fallback artwork. */
    static String coverOf(String body) {
        try {
            JSONObject result = new JSONObject(body).optJSONObject("result");
            return result == null ? "" : result.optString("coverImgUrl", "");
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Fetches an explicit set of playlist ids in parallel with the same deadline discipline as
     * {@link #load()}. Used by the chart and scene tabs so they can request exactly what they
     * display instead of re-fetching the whole curated set.
     */
    static List<Playlist> loadIds(String[][] idAndLabel) {
        List<Playlist> out = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, idAndLabel.length));
        List<Future<Playlist>> futures = new ArrayList<>();
        try {
            for (final String[] pair : idAndLabel) {
                futures.add(pool.submit(new Callable<Playlist>() {
                    @Override
                    public Playlist call() {
                        Playlist playlist = fetchOne(Long.parseLong(pair[0]));
                        // The curated label wins over the provider's own name for scene lists.
                        if (playlist != null && pair.length > 1 && !pair[1].isEmpty()) {
                            return new Playlist(playlist.id, pair[1], playlist.cover,
                                    playlist.trackCount, playlist.creator);
                        }
                        return playlist;
                    }
                }));
            }
            long deadline = System.currentTimeMillis() + BATCH_TIMEOUT_MS;
            for (Future<Playlist> future : futures) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) break;
                try {
                    Playlist playlist = future.get(remaining, TimeUnit.MILLISECONDS);
                    if (playlist != null) out.add(playlist);
                } catch (TimeoutException e) {
                    future.cancel(true);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException e) {
                    Log.w(TAG, "playlist request failed: " + e.getCause());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    /**
     * Playlist tracks, metadata only, bounded by a hard deadline. An empty list means the
     * request failed or the playlist is gone; the caller shows an explicit error state.
     */
    static List<Track> tracks(String playlistId) {
        List<Track> out = new ArrayList<>();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<String> future = pool.submit(new Callable<String>() {
            @Override
            public String call() throws Exception {
                return Http.getJson(DETAIL + playlistId, REFERER, "", REQUEST_TIMEOUT_MS,
                        REQUEST_TIMEOUT_MS);
            }
        });
        try {
            String body = future.get(BATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            String playlistCover = coverOf(body);
            JSONObject result = new JSONObject(body).optJSONObject("result");
            if (result == null) return out;
            JSONArray tracks = result.optJSONArray("tracks");
            if (tracks == null) return out;
            for (int i = 0; i < tracks.length(); i++) {
                JSONObject track = tracks.optJSONObject(i);
                if (track == null) continue;
                String title = track.optString("name", "");
                if (title.isEmpty()) continue;
                String artist = "";
                JSONArray artists = track.optJSONArray("artists");
                StringBuilder names = new StringBuilder();
                if (artists != null) {
                    for (int a = 0; a < artists.length(); a++) {
                        JSONObject node = artists.optJSONObject(a);
                        if (node == null) continue;
                        String value = node.optString("name", "");
                        if (value.isEmpty()) continue;
                        if (names.length() > 0) names.append(" / ");
                        names.append(value);
                    }
                    artist = names.toString();
                }
                String album = "";
                JSONObject albumNode = track.optJSONObject("album");
                if (albumNode != null) album = albumNode.optString("name", "");
                int durationSec = track.optInt("duration", 0) / 1000;
                out.add(new Track(title, artist, album, playlistCover, durationSec));
            }
        } catch (TimeoutException e) {
            future.cancel(true);
            Log.w(TAG, "tracks request timed out for " + playlistId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.w(TAG, "tracks failed for " + playlistId + ": " + e.getMessage());
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    /** A popular artist tile. */
    static final class Artist {
        final String name;
        final String cover;

        Artist(String name, String cover) {
            this.name = name == null ? "" : name;
            this.cover = cover == null ? "" : cover;
        }
    }

    /**
     * Popular artists, derived from the chart itself so no extra endpoint is needed: the singers
     * that appear most often in the hot list are the ones users are most likely to look for.
     * Artwork reuses the album cover of each artist's highest-ranked track.
     */
    static List<Artist> hotArtists() {
        List<Artist> out = new ArrayList<>();
        List<Track> tracks = tracks("3778678");
        List<String> names = new ArrayList<>();
        for (Track track : tracks) {
            // "A / B" means a collaboration; the first name is the lead artist.
            String lead = track.artist;
            int slash = lead.indexOf(" / ");
            if (slash > 0) lead = lead.substring(0, slash);
            lead = lead.trim();
            if (lead.isEmpty()) continue;
            if (names.contains(lead)) continue;
            names.add(lead);
            out.add(new Artist(lead, track.cover));
            if (out.size() >= 24) break;
        }
        return out;
    }

    /** Genre filters for the "分类曲风" tab: a label plus the keyword used to search it. */
    static final String[][] GENRES = {
            {"华语", "华语"},
            {"流行", "流行"},
            {"摇滚", "摇滚"},
            {"民谣", "民谣"},
            {"电子", "电子"},
            {"说唱", "说唱"},
            {"古风", "古风"},
            {"爵士", "爵士"},
            {"轻音乐", "轻音乐"},
            {"粤语", "粤语"},
            {"国风", "国风"},
            {"戏腔", "戏腔"},
            {"嘻哈", "嘻哈"},
            {"R&B", "R&B"},
            {"蓝调", "蓝调"},
            {"古典", "古典"},
            {"纯音乐", "纯音乐"},
            {"钢琴", "钢琴"},
            {"欧美", "欧美"},
            {"日语", "日语"},
            {"K-Pop", "K-Pop"},
            {"ACG", "ACG"},
            {"影视原声", "影视原声"},
            {"游戏原声", "游戏原声"},
            {"City Pop", "City Pop"},
            {"Lo-Fi", "Lo-Fi"},
            {"后摇", "后摇"},
            {"朋克", "朋克"},
            {"金属", "金属"},
            {"放克", "放克"}
    };
}
