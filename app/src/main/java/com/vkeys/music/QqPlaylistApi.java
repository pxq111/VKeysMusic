package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Lists the playlists belonging to a QQ Music account.
 *
 * <p>Backed by the {@code musicu.fcg} gateway call
 * {@code music.musicasset.PlaylistBaseRead / GetPlaylistByUin}. That route is the one the web
 * player itself uses and it works without login for public profiles; with the WebView-captured
 * cookies it returns the signed-in user's own created and collected lists, including private
 * ones.</p>
 *
 * <p>Each entry carries the {@code dirId} that {@link ApiClient#importQqPlaylist} needs as its
 * {@code disstid}, plus the display name and cover, so importing is a single tap.</p>
 */
public final class QqPlaylistApi {
    private static final String TAG = "VKeysQqPlaylist";
    private static final String MUSICU = "https://u.y.qq.com/cgi-bin/musicu.fcg";
    private static final String REFERER = "https://y.qq.com/";

    private QqPlaylistApi() {
    }

    /**
     * @param context may be null; when present the stored QQ cookie is attached
     * @param uin     QQ account number
     */
    static List<Entry> list(Context context, String uin) throws IOException {
        if (uin == null || !uin.matches("\\d{4,}")) {
            throw new IOException("缺少有效的 QQ 号，请先在「平台账号授权」里登录");
        }
        String payload = "{\"req_0\":{\"module\":\"music.musicasset.PlaylistBaseRead\","
                + "\"method\":\"GetPlaylistByUin\",\"param\":{\"uin\":\"" + uin + "\"}}}";
        String cookie = context == null ? "" : CookieStore.cookie(context, CookieStore.TENCENT);
        String url = MUSICU + "?format=json&data=" + Http.encode(payload);
        String body = Http.getJson(url, REFERER, cookie, 4000, 6000);

        List<Entry> result = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(body);
            JSONObject req = root.optJSONObject("req_0");
            if (req == null) throw new IOException("QQ 返回格式异常");
            int code = req.optInt("code", -1);
            if (code != 0) {
                Log.w(TAG, "req_0 code=" + code);
                throw new IOException("QQ 歌单接口返回 " + code);
            }
            JSONObject data = req.optJSONObject("data");
            JSONArray list = data == null ? null : data.optJSONArray("v_playlist");
            if (list == null) return result;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String dirId = Song.str(item, "dirId");
                // `tid` is the real playlist id used by the public detail API; `dirId` is only a
                // local folder index ("我喜欢" is 201) and passing it as disstid returns code -1.
                String dissId = Song.str(item, "tid");
                String name = Song.str(item, "dirName");
                if (dissId.isEmpty() || name.isEmpty()) continue;
                Entry entry = new Entry();
                entry.dissId = dissId;
                entry.name = name;
                entry.songCount = item.optInt("songNum", 0);
                entry.cover = Song.str(item, "bigpicUrl");
                if (entry.cover.isEmpty()) entry.cover = Song.str(item, "picUrl");
                entry.creator = Song.str(item, "nick");
                entry.desc = Song.str(item, "desc");
                // "我喜欢" is a virtual folder, but with the account cookie its tid resolves
                // through the same detail API, so it is exposed as its own featured entry.
                if ("201".equals(dirId) || "我喜欢".equals(name)) {
                    entry.name = "我喜欢";
                    entry.featured = true;
                    result.add(0, entry);
                    continue;
                }
                result.add(entry);
            }
            Log.i(TAG, "uin=" + uin + " -> " + result.size() + " playlists");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("QQ 歌单解析失败：" + e.getMessage());
        }
        return result;
    }

    /** Resolves the account number from whatever identity cookie the WebView captured. */
    static String resolveUin(Context context) {
        if (context == null) return "";
        String cookie = CookieStore.cookie(context, CookieStore.TENCENT);
        if (cookie.isEmpty()) return "";
        // QQ Music stores the account under several names depending on the login flow:
        // `uin` (plain), `p_uin` / `p_skey` (QQ space namespace) and `wxuin` for WeChat logins.
        String[] candidates = {"uin", "p_uin", "wxuin", "luin", "ptui_loginuin"};
        for (String name : candidates) {
            String value = CookieStore.field(cookie, name);
            if (value.isEmpty()) continue;
            // Values arrive URL-encoded or prefixed with an "o" (e.g. o0123456789).
            String digits = value.replaceAll("[^0-9]", "");
            if (digits.length() >= 5) return digits;
        }
        return "";
    }

    static final class Entry {
        String dissId;
        String name;
        int songCount;
        String cover;
        String creator;
        String desc;
        /** The account's "我喜欢" folder, rendered as a highlighted card. */
        boolean featured;
    }
}
