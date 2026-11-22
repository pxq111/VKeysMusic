package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Thin, dependency-free client for the public VKeys endpoints plus two QQ Music fallbacks.
 *
 * VKeys' documented v2 search endpoint is /v2/music/tencent?word=...; the older
 * /search?key=... route currently answers 404. We therefore use the live route first and
 * fall back to QQ Music's unauthenticated web search if VKeys is unavailable.
 */
public final class ApiClient {
    private static final String TAG = "VKeysApi";
    private static final String VKEYS = "https://api.vkeys.cn";
    private static final String QQ_SEARCH =
            "https://c.y.qq.com/soso/fcgi-bin/client_search_cp";
    private static final String QQ_PLAYLIST =
            "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg";
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    /**
     * Rows per search request. QQ Music's web endpoint rejects anything above 60 with
     * "业务运行异常！num 必须在 1 到 60 之间", so this is the hard ceiling, not a preference.
     */
    private static final int SEARCH_LIMIT = 60;
    private static final int MAX_RESULTS = SEARCH_LIMIT;

    private ApiClient() {
    }

    public static List<Song> search(String keyword) throws ApiException {
        String query = keyword == null ? "" : keyword.trim();
        if (query.isEmpty()) throw new ApiException("请输入歌名");
        String encoded = urlEncode(query);

        String vkeysError = null;
        try {
            String url = VKEYS + "/v2/music/tencent?word=" + encoded + "&num=" + SEARCH_LIMIT;
            JSONObject root = new JSONObject(getText(url, null));
            int code = root.optInt("code", -1);
            if (code != 200) {
                throw new ApiException(messageOf(root, "VKeys 搜索失败"));
            }
            List<Song> songs = parseVKeysSearch(root.optJSONArray("data"));
            if (!songs.isEmpty()) return songs;
            vkeysError = "VKeys 未返回结果";
        } catch (Exception e) {
            vkeysError = e.getMessage();
            Log.w(TAG, "VKeys search failed, trying QQ fallback", e);
        }

        try {
            String url = QQ_SEARCH + "?p=1&n=" + SEARCH_LIMIT + "&w=" + encoded
                    + "&format=json&utf8=1&platform=yqq.json&needNewCode=0";
            JSONObject root = new JSONObject(getText(url, null));
            JSONObject data = root.optJSONObject("data");
            JSONObject songNode = data == null ? null : data.optJSONObject("song");
            List<Song> songs = parseQQSearch(songNode == null ? null : songNode.optJSONArray("list"));
            if (!songs.isEmpty()) return songs;
            throw new ApiException("没有找到相关歌曲");
        } catch (ApiException e) {
            throw new ApiException("搜索失败：" + shortMessage(vkeysError) + "；备用源：" + e.getMessage());
        } catch (Exception e) {
            throw new ApiException("搜索失败：" + shortMessage(vkeysError) + "；请检查网络");
        }
    }

    /**
     * Raw JSON GET used by source resolvers that do their own parsing. The returned text is the
     * untouched body; callers that face users must not surface upstream {@code message} fields.
     */
    public static String getJson(String url) throws IOException {
        return getText(url, null);
    }

    public static String getPlayUrl(String mid) throws ApiException {
        if (mid == null || mid.trim().isEmpty()) throw new ApiException("缺少歌曲 mid");
        String safeMid = urlEncode(mid.trim());
        // Never carry the upstream `message` (e.g. "系统运行错误") into the UI: it is a server
        // internal detail. Only the numeric code is kept, and only the last one is reported.
        int lastCode = Integer.MIN_VALUE;

        String[] endpoints = new String[]{
                VKEYS + "/v2/music/tencent/geturl?mid=" + safeMid + "&quality=8",
                VKEYS + "/v2/music/tencent?mid=" + safeMid + "&quality=8"
        };
        for (String endpoint : endpoints) {
            try {
                JSONObject root = new JSONObject(getText(endpoint, null));
                int code = root.optInt("code", -1);
                if (code != 200) {
                    lastCode = code;
                    Log.i(TAG, "geturl returned code " + code);
                    continue;
                }
                JSONObject data = root.optJSONObject("data");
                String playUrl = data == null ? "" : Song.str(data, "url");
                if (!playUrl.isEmpty()) return playUrl;
                lastCode = 200;
            } catch (Exception e) {
                Log.w(TAG, "geturl endpoint failed: " + endpoint, e);
            }
        }
        throw new ApiException(lastCode == 200
                ? "VKeys 无可播放地址"
                : "VKeys 无可播放地址" + (lastCode == Integer.MIN_VALUE ? "" : "（" + lastCode + "）"));
    }

    public static String getLyrics(String mid, String id) {
        String safeMid = urlEncode(mid == null ? "" : mid.trim());
        String safeId = urlEncode(id == null ? "" : id.trim());
        String[] endpoints = new String[]{
                VKEYS + "/v2/music/tencent/lyric?mid=" + safeMid,
                VKEYS + "/v2/music/tencent/lyric?id=" + safeId
        };
        for (String endpoint : endpoints) {
            try {
                JSONObject root = new JSONObject(getText(endpoint, null));
                if (root.optInt("code", -1) != 200) continue;
                JSONObject data = root.optJSONObject("data");
                if (data == null) continue;
                String lrc = Song.str(data, "lrc");
                if (lrc.isEmpty()) lrc = Song.str(data, "lyric");
                if (!lrc.isEmpty()) return lrc;
            } catch (Exception e) {
                Log.w(TAG, "lyric endpoint failed", e);
            }
        }
        return "";
    }

    /**
     * Broader lyric lookup used once audio is confirmed playing. QQ lyrics are occasionally
     * missing for a mid that drifted, in which case the cross-platform copy of the same track
     * usually still has them.
     */
    public static String getLyricsFallback(Song song) {
        if (song == null) return "";
        for (NeteaseSearch.Candidate candidate : NeteaseSearch.search(song)) {
            if (candidate.id.isEmpty()) continue;
            String url = "https://music.163.com/api/song/lyric?id=" + candidate.id + "&lv=1&kv=1&tv=-1";
            try {
                JSONObject root = new JSONObject(Http.getJson(url, "https://music.163.com/", "",
                        3000, 4000));
                JSONObject lrc = root.optJSONObject("lrc");
                String text = lrc == null ? "" : Song.str(lrc, "lyric");
                if (!text.trim().isEmpty()) return text;
            } catch (Exception e) {
                Log.w(TAG, "fallback lyric failed for " + candidate.id, e);
            }
        }
        return "";
    }

    public static Playlist importQqPlaylist(String playlistId, String cookie) throws ApiException {
        if (playlistId == null || !playlistId.matches("\\d{5,}")) {
            throw new ApiException("请填写有效的 QQ 歌单 ID 或链接");
        }
        // onlysong=0 returns the playlist name from cdlist[0]; some deployments also return a
        // flat top-level songlist, which the parser below supports as a fallback.
        String url = QQ_PLAYLIST + "?type=1&json=1&utf8=1&onlysong=0&disstid="
                + playlistId + "&format=json";
        String cleanCookie = "";
        if (cookie != null && !cookie.trim().isEmpty()) {
            // Avoid header injection; cookies must remain on a single line.
            cleanCookie = cookie.replace("\r", "").replace("\n", "").trim();
        }
        try {
            JSONObject root = new JSONObject(getText(url, cleanCookie));
            int code = root.optInt("code", -1);
            if (code != 0) {
                throw new ApiException("QQ 音乐返回错误（" + code + "），歌单可能需要登录");
            }
            JSONArray cdlist = root.optJSONArray("cdlist");
            JSONObject cd = cdlist != null && cdlist.length() > 0 ? cdlist.optJSONObject(0) : null;
            String name = cd == null ? "" : Song.str(cd, "dissname");
            if (name.isEmpty()) name = Song.str(root, "dissname");
            if (name.isEmpty()) name = "QQ 歌单 " + playlistId;
            JSONArray list = cd == null ? null : cd.optJSONArray("songlist");
            if (list == null) list = root.optJSONArray("songlist");
            if (list == null) {
                throw new ApiException("未读取到歌单，请确认歌单为公开状态或补充 Cookie");
            }
            List<Song> songs = new ArrayList<>();
            for (int i = 0; i < list.length() && songs.size() < 500; i++) {
                Song song = Song.fromQQ(list.optJSONObject(i));
                if (song != null) songs.add(song);
            }
            if (songs.isEmpty()) {
                throw new ApiException("歌单里没有可读取的歌曲，可能需要 Cookie 或该歌单已失效");
            }
            String cover = cd == null ? "" : Song.str(cd, "logo");
            if (cover.isEmpty()) cover = Song.str(cd == null ? new JSONObject() : cd, "cover");
            if (cover.isEmpty()) cover = songs.get(0).cover;
            return new Playlist(playlistId, name, cover, songs);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("导入失败：" + shortMessage(e.getMessage()));
        }
    }

    private static List<Song> parseVKeysSearch(JSONArray array) {
        List<Song> result = new ArrayList<>();
        if (array == null) return result;
        for (int i = 0; i < array.length() && result.size() < MAX_RESULTS; i++) {
            Song song = Song.fromVKeys(array.optJSONObject(i));
            // Playback needs a songmid; skip malformed entries that only have an internal id.
            if (song != null && song.hasMid()) result.add(song);
        }
        return result;
    }

    private static List<Song> parseQQSearch(JSONArray array) {
        List<Song> result = new ArrayList<>();
        if (array == null) return result;
        for (int i = 0; i < array.length() && result.size() < MAX_RESULTS; i++) {
            Song song = Song.fromQQ(array.optJSONObject(i));
            if (song != null) result.add(song);
        }
        return result;
    }

    private static String getText(String url, String cookie) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(16000);
                conn.setRequestMethod("GET");
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept", "application/json, text/plain, */*");
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (url.contains("y.qq.com")) {
                    conn.setRequestProperty("Referer", "https://y.qq.com/");
                    conn.setRequestProperty("Origin", "https://y.qq.com");
                }
                if (cookie != null && !cookie.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookie);
                }
                int status = conn.getResponseCode();
                InputStream stream = status >= 200 && status < 300
                        ? conn.getInputStream() : conn.getErrorStream();
                String body = stream == null ? "" : readAll(stream);
                if (status < 200 || status >= 300) {
                    throw new IOException("HTTP " + status + " " + shortMessage(body));
                }
                if (body == null || body.trim().isEmpty()) {
                    throw new IOException("服务器返回空内容");
                }
                return body;
            } catch (IOException e) {
                last = e;
                if (attempt == 0) {
                    try {
                        Thread.sleep(450);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw last == null ? new IOException("网络请求失败") : last;
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) {
                out.write(buffer, 0, n);
                if (out.size() > 4 * 1024 * 1024) throw new IOException("响应内容过大");
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static String urlEncode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return "";
        }
    }

    private static String messageOf(JSONObject root, String fallback) {
        String message = Song.str(root, "message");
        return message.isEmpty() ? fallback : message;
    }

    private static String shortMessage(String message) {
        if (message == null || message.trim().isEmpty()) return "未知错误";
        String clean = message.replace('\n', ' ').replace('\r', ' ').trim();
        return clean.length() > 140 ? clean.substring(0, 140) : clean;
    }

    public static class ApiException extends Exception {
        public ApiException(String message) {
            super(message);
        }
    }

    public static class Playlist {
        public final String sourceId;
        public final String name;
        public final String cover;
        public final List<Song> songs;

        public Playlist(String sourceId, String name, String cover, List<Song> songs) {
            this.sourceId = sourceId;
            this.name = name;
            this.cover = cover;
            this.songs = songs;
        }
    }
}
