package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Chart feeds for the home screen's "热门推荐" rail.
 *
 * <p>Primary feed is QQ Music's public toplist endpoint ({@code topid=26}, 热歌榜). It is
 * unauthenticated and returns everything the router needs — normalised title, singer, album,
 * cover and the real {@code interval} — so a chart tap can go straight into
 * {@link SourceRepository} like any searched song.</p>
 *
 * <p>If QQ is unavailable, NetEase's 热歌榜 playlist is used. NetEase ids are not QQ mids, so the
 * resulting songs carry a synthetic {@code chart_<id>} mid: the sources that match by
 * title/artist (GDStudio, Meting, MV, Bilibili) work normally, while the QQ-mid-only sources
 * simply fail fast and are skipped.</p>
 */
public final class ChartService {
    private static final String TAG = "VKeysChart";
    private static final String QQ_TOPLIST =
            "https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg";
    private static final String NETEASE_PLAYLIST =
            "https://music.163.com/api/playlist/detail?id=3778678";
    private static final String QQ_REFERER = "https://y.qq.com/";
    private static final String NE_REFERER = "https://music.163.com/";
    /** QQ Music 热歌榜. */
    private static final int TOP_ID = 26;
    private static final int LIMIT = 20;

    private ChartService() {
    }

    private static volatile List<Song> memoryCache;
    private static volatile long memoryCacheAt;
    private static final long MEMORY_TTL_MS = 10L * 60L * 1000L;

    /** Chart songs with 10-minute in-memory cache so Splash preload is reused by home feed. */
    static List<Song> hotSongs() {
        List<Song> cached = memoryCache;
        if (cached != null && !cached.isEmpty()
                && System.currentTimeMillis() - memoryCacheAt < MEMORY_TTL_MS) {
            return cached;
        }
        List<Song> songs = fromQq();
        if (songs.isEmpty()) {
            Log.i(TAG, "QQ toplist unavailable, falling back to NetEase");
            songs = fromNetease();
        }
        if (!songs.isEmpty()) {
            memoryCache = new java.util.ArrayList<>(songs);
            memoryCacheAt = System.currentTimeMillis();
        }
        return songs;
    }

    private static List<Song> fromQq() {
        List<Song> songs = new ArrayList<>();
        String url = QQ_TOPLIST + "?topid=" + TOP_ID + "&format=json&page=detail&tpl=3&type=top"
                + "&song_begin=0&song_num=" + LIMIT;
        try {
            String body = Http.getJson(url, QQ_REFERER, "", 3500, 4500);
            JSONObject root = new JSONObject(body);
            if (root.optInt("code", -1) != 0) return songs;
            JSONArray list = root.optJSONArray("songlist");
            if (list == null) return songs;
            for (int i = 0; i < list.length() && songs.size() < LIMIT; i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                JSONObject data = item.optJSONObject("data");
                if (data == null) continue;
                String mid = Song.str(data, "songmid");
                String title = Song.str(data, "songname");
                if (mid.isEmpty() || title.isEmpty()) continue;
                String artists = singers(data.optJSONArray("singer"));
                String album = Song.str(data, "albumname");
                String albumMid = Song.str(data, "albummid");
                int seconds = data.optInt("interval", 0);
                // albumMid travels with the song so the cover is rebuilt by Song itself, at the
                // size each surface needs, instead of being frozen to one hard-coded URL here.
                songs.add(new Song(Song.str(data, "songid"), mid, title, artists, album,
                        albumMid, "", "", seconds));
            }
            Log.i(TAG, "QQ toplist -> " + songs.size() + " songs");
        } catch (Exception e) {
            Log.w(TAG, "QQ toplist failed: " + e.getMessage());
        }
        return songs;
    }

    private static List<Song> fromNetease() {
        List<Song> songs = new ArrayList<>();
        try {
            String body = Http.getJson(NETEASE_PLAYLIST, NE_REFERER, "", 3500, 4500);
            JSONObject root = new JSONObject(body);
            JSONObject result = root.optJSONObject("result");
            JSONArray tracks = result == null ? null : result.optJSONArray("tracks");
            if (tracks == null) return songs;
            // NetEase pid order approximates the chart ranking.
            for (int i = 0; i < tracks.length() && songs.size() < LIMIT; i++) {
                JSONObject track = tracks.optJSONObject(i);
                if (track == null) continue;
                String id = Song.str(track, "id");
                String title = Song.str(track, "name");
                if (id.isEmpty() || title.isEmpty()) continue;
                String artists = singers(track.optJSONArray("artists"));
                JSONObject albumObj = track.optJSONObject("album");
                String album = albumObj == null ? "" : Song.str(albumObj, "name");
                String cover = albumObj == null ? "" : Song.str(albumObj, "picUrl");
                int milliseconds = track.optInt("duration", 0);
                songs.add(new Song(id, "chart_" + id, title, artists, album, cover, "",
                        milliseconds / 1000));
            }
            Log.i(TAG, "NetEase toplist -> " + songs.size() + " songs");
        } catch (Exception e) {
            Log.w(TAG, "NetEase toplist failed: " + e.getMessage());
        }
        return songs;
    }

    private static String singers(JSONArray array) {
        if (array == null) return "";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject singer = array.optJSONObject(i);
            if (singer == null) continue;
            String name = Song.str(singer, "name");
            if (!name.isEmpty()) names.add(name);
        }
        return String.join(" / ", names);
    }
}
