package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 读取已登录哔哩哔哩账号的收藏夹（自建 + 收藏）及其视频，用于「从哔哩哔哩导入收藏夹」。
 *
 * <p>全部走 B 站公开 Web 接口，依赖 {@link BiliCookieStore} 里已保存的登录 Cookie
 * （SESSDATA / DedeUserID，来自平台账号授权或 B 站网页登录）。没有 Cookie 时直接提示先登录。</p>
 */
final class BiliPlaylistApi {
    private static final String TAG = "VKeysBiliFav";
    private static final String API = "https://api.bilibili.com";
    private static final String REFERER = "https://www.bilibili.com/";

    private BiliPlaylistApi() {
    }

    static final class Entry {
        String mediaId = "";
        String name = "";
        String cover = "";
        String creator = "";
        int count = 0;
        boolean collected = false;
    }

    /** 收藏夹列表项（含自建与收藏）。 */
    static List<Entry> listFolders(Context context) throws Exception {
        String cookie = cookie(context);
        if (cookie.isEmpty()) throw new IOException("请先在「平台账号授权」里登录哔哩哔哩");
        String mid = mid(context, cookie);
        List<Entry> out = new ArrayList<>();
        // 自建收藏夹
        readFolders(API + "/x/v3/fav/folder/created/list-all?up_mid=" + mid, cookie, out, false);
        // 收藏的（别人的）收藏夹
        try {
            readFolders(API + "/x/v3/fav/folder/collected/list?up_mid=" + mid + "&pn=1&ps=50",
                    cookie, out, true);
        } catch (Exception e) {
            Log.w(TAG, "collected folders failed: " + e.getMessage());
        }
        return out;
    }

    /** 某个收藏夹里的视频，最多取 max 首。 */
    static List<Song> listSongs(Context context, String mediaId, int max) throws Exception {
        String cookie = cookie(context);
        if (cookie.isEmpty()) throw new IOException("请先在「平台账号授权」里登录哔哩哔哩");
        List<Song> songs = new ArrayList<>();
        int page = 1;
        while (songs.size() < max && page <= 15) {
            String url = API + "/x/v3/fav/resource/list?media_id=" + mediaId
                    + "&pn=" + page + "&ps=20&platform=web&order=mtime";
            JSONObject root = new JSONObject(Http.getJson(url, REFERER, cookie, 5000, 8000));
            int code = root.optInt("code", -1);
            if (code != 0) {
                String msg = root.optString("message", "");
                if (code == -101 || code == -111) throw new IOException("哔哩哔哩登录已失效，请重新授权");
                throw new IOException("收藏夹读取失败（" + code + "）" + msg);
            }
            JSONObject data = root.optJSONObject("data");
            if (data == null) break;
            JSONArray medias = data.optJSONArray("medias");
            if (medias == null || medias.length() == 0) break;
            for (int i = 0; i < medias.length() && songs.size() < max; i++) {
                JSONObject m = medias.optJSONObject(i);
                if (m == null) continue;
                Song song = toSong(m);
                if (song != null) songs.add(song);
            }
            if (!data.optBoolean("has_more", false)) break;
            page++;
        }
        return songs;
    }

    private static void readFolders(String url, String cookie, List<Entry> out, boolean collected)
            throws Exception {
        JSONObject root = new JSONObject(Http.getJson(url, REFERER, cookie, 5000, 8000));
        int code = root.optInt("code", -1);
        if (code != 0) {
            String msg = root.optString("message", "");
            if (code == -101 || code == -111) throw new IOException("哔哩哔哩登录已失效，请重新授权");
            throw new IOException("收藏夹读取失败（" + code + "）" + msg);
        }
        JSONObject data = root.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("list");
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.optJSONObject(i);
            if (f == null) continue;
            String id = Song.str(f, "id");
            String title = Song.str(f, "title");
            if (id.isEmpty() || title.isEmpty()) continue;
            Entry e = new Entry();
            e.mediaId = id;
            e.name = title;
            e.count = f.optInt("media_count", 0);
            e.creator = Song.str(f, "upper");
            if (e.creator.isEmpty()) e.creator = Song.str(f, "uname");
            e.collected = collected;
            // 收藏夹封面：部分接口带 cover，没有则导入后取第一首的封面
            e.cover = Song.str(f, "cover");
            out.add(e);
        }
    }

    private static Song toSong(JSONObject m) {
        String bvid = Song.str(m, "bvid");
        String title = Song.str(m, "title");
        if (bvid.isEmpty() || title.isEmpty()) return null;
        if (title.contains("已失效") || title.contains("已删除")) return null;
        JSONObject upper = m.optJSONObject("upper");
        String artist = upper == null ? "" : Song.str(upper, "name");
        String cover = Song.str(m, "cover");
        if (cover.startsWith("//")) cover = "https:" + cover;
        int duration = m.optInt("duration", 0);
        String mid = "bili:" + bvid;
        return new Song(mid, mid, title, artist, "", "", cover, "B站", Math.max(0, duration));
    }

    private static String cookie(Context context) {
        if (context == null) return "";
        String raw = CookieStore.cookie(context, CookieStore.BILIBILI);
        if (raw != null && !raw.isEmpty()) {
            // 需要登录态：至少带 SESSDATA 或 DedeUserID
            if (raw.contains("SESSDATA=") || raw.contains("DedeUserID=")) return raw;
        }
        String sess = BiliCookieStore.sessData(context);
        if (sess != null && !sess.isEmpty()) return "SESSDATA=" + sess;
        return "";
    }

    private static String mid(Context context, String cookie) throws Exception {
        String fromCookie = CookieStore.field(cookie, "DedeUserID");
        if (fromCookie != null && fromCookie.matches("\\d+")) return fromCookie;
        String body = Http.getJson(API + "/x/web-interface/nav", REFERER, cookie, 5000, 8000);
        JSONObject root = new JSONObject(body);
        JSONObject data = root.optJSONObject("data");
        String mid = data == null ? "" : Song.str(data, "mid");
        if (mid.isEmpty() || "0".equals(mid)) {
            throw new IOException("哔哩哔哩登录已失效，请重新授权");
        }
        return mid;
    }
}
