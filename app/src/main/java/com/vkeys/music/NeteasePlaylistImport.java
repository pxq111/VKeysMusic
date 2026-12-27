package com.vkeys.music;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 网易云歌单链接导入：解析链接中的歌单 id，拉取公开歌单曲目列表供保存到本地。 */
final class NeteasePlaylistImport {

    static final class Imported {
        final String id;
        final String title;
        final String cover;
        final List<Song> songs;

        Imported(String id, String title, String cover, List<Song> songs) {
            this.id = id;
            this.title = title;
            this.cover = cover;
            this.songs = songs;
        }
    }

    private NeteasePlaylistImport() {
    }

    static String extractId(String text) {
        if (text == null) return "";
        String t = text.trim();
        if (t.matches("\\d{5,}")) return t;
        Matcher m = Pattern.compile("[?&#]id=(\\d{4,})").matcher(t);
        if (m.find()) return m.group(1);
        Matcher m2 = Pattern.compile("playlist/(\\d{4,})").matcher(t);
        if (m2.find()) return m2.group(1);
        Matcher m3 = Pattern.compile("(?<!\\d)(\\d{6,})(?!\\d)").matcher(t);
        if (m3.find()) return m3.group(1);
        return "";
    }

    static Imported fetch(Context context, String input) throws Exception {
        String id = extractId(input);
        if (id.isEmpty()) throw new Exception("没有识别到歌单 ID，请粘贴形如 https://music.163.com/playlist?id=xxx 的链接");
        String url = "https://music.163.com/api/playlist/detail?id=" + id + "&n=100000&limit=100000";
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json, text/plain, */*");
        String cookie = context == null ? "" : CookieStore.cookie(context, CookieStore.NETEASE);
        Http.Response resp = Http.request(url, "https://music.163.com/", true, 6000, 9000,
                4 * 1024 * 1024, headers, cookie);
        if (resp.code < 200 || resp.code >= 300 || resp.body == null) {
            throw new Exception("网络请求失败（HTTP " + resp.code + "）");
        }
        JSONObject root = new JSONObject(resp.body.trim());
        int code = root.optInt("code", -1);
        JSONObject result = root.optJSONObject("result");
        if (result == null) result = root.optJSONObject("playlist");
        if (code != 200 || result == null) {
            throw new Exception("歌单读取失败（code=" + code + "，歌单可能设为私密或链接无效）");
        }
        String title = result.optString("name", "网易云导入歌单").trim();
        if (title.isEmpty()) title = "网易云导入歌单";
        String cover = result.optString("coverImgUrl", result.optString("picUrl", ""));
        JSONArray tracks = result.optJSONArray("tracks");
        List<Song> songs = new ArrayList<>();
        if (tracks != null) {
            for (int i = 0; i < tracks.length(); i++) {
                JSONObject tr = tracks.optJSONObject(i);
                if (tr == null) continue;
                String name = tr.optString("name", "").trim();
                if (name.isEmpty()) continue;
                String artist = joinArtists(tr.optJSONArray("artists"));
                if (artist.isEmpty()) artist = joinArtists(tr.optJSONArray("ar"));
                JSONObject al = tr.optJSONObject("album");
                if (al == null) al = tr.optJSONObject("al");
                String albumName = al == null ? "" : al.optString("name", "");
                String pic = al == null ? "" : al.optString("picUrl", "");
                int durSec = tr.optInt("duration", tr.optInt("dt", 0)) / 1000;
                // mid 留空：播放时由 SongResolver 按「歌名+歌手」在本机可用音源里解析，避免拿网易云数字 id 误当 QQ mid。
                songs.add(new Song("ne_" + tr.optString("id", String.valueOf(i)), "",
                        name, artist, albumName, "", pic, "", durSec));
            }
        }
        if (songs.isEmpty()) throw new Exception("这个歌单里没有读取到曲目");
        return new Imported(id, title, cover, songs);
    }

    private static String joinArtists(JSONArray arr) {
        if (arr == null || arr.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.optJSONObject(i);
            if (a == null) continue;
            String n = a.optString("name", "").trim();
            if (n.isEmpty()) continue;
            if (sb.length() > 0) sb.append("/");
            sb.append(n);
        }
        return sb.toString();
    }
}
