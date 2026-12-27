package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 平台授权资料缓存：拉取已授权账号的昵称与头像 URL，缓存于本地并通知「我的」页与授权页刷新。
 *
 * <p>展示规则：取 {@link CookieStore#earliestLoggedInPlatform}（最早有效授权的平台）的资料；
 * 一个平台都没真正登录时由调用方保持原有默认 UI。</p>
 */
final class AccountProfile {
    private static final String TAG = "AccountProfile";
    private static final String PREFS = "account_profiles";
    private static final long TTL_MS = 12L * 60L * 60L * 1000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final List<Runnable> LISTENERS = new ArrayList<>();

    static final class Profile {
        final String nickname;
        final String avatarUrl;
        final String platform;

        Profile(String nickname, String avatarUrl, String platform) {
            this.nickname = nickname;
            this.avatarUrl = avatarUrl;
            this.platform = platform;
        }
    }

    private AccountProfile() {
    }

    static String platformLabel(String platform) {
        if (CookieStore.BILIBILI.equals(platform)) return "B站";
        if (CookieStore.NETEASE.equals(platform)) return "网易云音乐";
        if (CookieStore.TENCENT.equals(platform)) return "QQ音乐";
        return platform;
    }

    static void addListener(Runnable r) {
        synchronized (LISTENERS) {
            if (!LISTENERS.contains(r)) LISTENERS.add(r);
        }
    }

    static void removeListener(Runnable r) {
        synchronized (LISTENERS) {
            LISTENERS.remove(r);
        }
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            List<Runnable> copy;
            synchronized (LISTENERS) {
                copy = new ArrayList<>(LISTENERS);
            }
            for (Runnable r : copy) {
                try { r.run(); } catch (Throwable ignored) {}
            }
        });
    }

    static Profile getCached(Context context, String platform) {
        if (context == null || platform == null) return null;
        try {
            SharedPreferences sp = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString(platform, "");
            if (raw.isEmpty()) return null;
            JSONObject o = new JSONObject(raw);
            String nick = o.optString("nickname", "");
            String avatar = o.optString("avatar", "");
            if (nick.isEmpty() && avatar.isEmpty()) return null;
            return new Profile(nick, avatar, platform);
        } catch (Exception e) {
            return null;
        }
    }

    private static void saveCached(Context context, String platform, String nick, String avatar) {
        try {
            JSONObject o = new JSONObject();
            o.put("nickname", nick == null ? "" : nick);
            o.put("avatar", avatar == null ? "" : avatar);
            o.put("ts", System.currentTimeMillis());
            context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(platform, o.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** 后台拉取所有当前有效登录平台的资料（缓存过期才联网），完成后通知监听者刷新 UI。 */
    static void refreshAsync(Context context, boolean force) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        String[] platforms = {CookieStore.BILIBILI, CookieStore.NETEASE, CookieStore.TENCENT};
        final List<String> todo = new ArrayList<>();
        for (String p : platforms) {
            if (!CookieStore.isLoggedIn(app, p)) continue;
            if (!force && isFresh(app, p)) continue;
            todo.add(p);
        }
        if (todo.isEmpty()) return;
        for (final String p : todo) {
            POOL.execute(() -> {
                try {
                    fetchOne(app, p);
                } catch (Exception e) {
                    Log.w(TAG, "fetch profile failed " + p + ": " + e.getMessage());
                }
            });
        }
    }

    private static boolean isFresh(Context context, String platform) {
        String raw = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(platform, "");
        if (raw.isEmpty()) return false;
        try {
            JSONObject o = new JSONObject(raw);
            long ts = o.optLong("ts", 0L);
            return o.optString("nickname", "").length() > 0
                    && System.currentTimeMillis() - ts < TTL_MS;
        } catch (Exception e) {
            return false;
        }
    }

    private static void fetchOne(Context app, String platform) throws Exception {
        String cookie = CookieStore.cookie(app, platform);
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json, text/plain, */*");
        headers.put("User-Agent", Http.PC_UA);
        if (CookieStore.BILIBILI.equals(platform)) {
            Http.Response r = Http.request("https://api.bilibili.com/x/web-interface/nav",
                    "https://www.bilibili.com/", true, 5000, 6000, 256 * 1024, headers, cookie);
            JSONObject root = new JSONObject(r.body.trim());
            JSONObject data = root.optJSONObject("data");
            if (data != null && data.optInt("code", root.optInt("code", 0)) == 0
                    && (data.optBoolean("isLogin", true) || !data.optString("uname", "").isEmpty())) {
                String nick = data.optString("uname", "");
                String face = data.optString("face", "");
                if (!nick.isEmpty()) {
                    saveCached(app, platform, nick, face);
                    notifyListeners();
                }
            }
            return;
        }
        if (CookieStore.NETEASE.equals(platform)) {
            Http.Response r = Http.request("https://music.163.com/api/nuser/account/get",
                    "https://music.163.com/", true, 5000, 6000, 256 * 1024, headers, cookie);
            JSONObject root = new JSONObject(r.body.trim());
            JSONObject profile = root.optJSONObject("profile");
            if (profile != null) {
                String nick = profile.optString("nickname", "");
                String avatar = profile.optString("avatarUrl", "");
                if (!nick.isEmpty()) {
                    saveCached(app, platform, nick, avatar);
                    notifyListeners();
                }
            }
            return;
        }
        if (CookieStore.TENCENT.equals(platform)) {
            String uin = QqPlaylistApi.resolveUin(app);
            if (uin == null || uin.isEmpty() || "0".equals(uin)) uin = CookieStore.field(cookie, "uin");
            String nick = fetchQqNick(uin, cookie, headers);
            if (nick.isEmpty()) {
                Profile prev = getCached(app, platform);
                nick = prev != null && !prev.nickname.isEmpty() ? prev.nickname : "QQ 音乐用户";
            }
            String avatar = uin.matches("\\d+")
                    ? "https://q1.qlogo.cn/g?b=qq&nk=" + uin + "&s=140" : "";
            saveCached(app, platform, nick, avatar);
            notifyListeners();
        }
    }

    private static String fetchQqNick(String uin, String cookie, Map<String, String> headers) {
        if (uin == null || uin.isEmpty()) return "";
        try {
            String payload = "{\"comm\":{\"ct\":24},\"userinfo\":{\"module\":\"userInfo.BaseUserInfoServer\","
                    + "\"method\":\"get_user_info\",\"param\":{\"vec_uin\":[\"" + uin + "\"]}}}";
            String url = "https://u.y.qq.com/cgi-bin/musicu.fcg?format=json&data="
                    + URLEncoder.encode(payload, "UTF-8");
            Http.Response r = Http.request(url, "https://y.qq.com/", true, 4500, 5000,
                    256 * 1024, headers, cookie);
            JSONObject root = new JSONObject(r.body.trim());
            JSONObject userinfo = root.optJSONObject("userinfo");
            JSONObject data = userinfo == null ? null : userinfo.optJSONObject("data");
            JSONObject map = data == null ? null : data.optJSONObject("map_userinfo");
            if (map == null) return "";
            JSONObject entry = map.optJSONObject(uin);
            if (entry == null) {
                java.util.Iterator<String> it = map.keys();
                if (it.hasNext()) entry = map.optJSONObject(it.next());
            }
            if (entry == null) return "";
            String nick = entry.optString("nick", "");
            if (nick.isEmpty()) return "";
            try {
                byte[] decoded = Base64.decode(nick, Base64.DEFAULT);
                String text = new String(decoded, StandardCharsets.UTF_8).trim();
                if (!text.isEmpty()) return text;
            } catch (Exception ignored) {
            }
            return nick;
        } catch (Exception e) {
            return "";
        }
    }
}
