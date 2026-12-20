package com.vkeys.music;

import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 明明音乐（music.lzmhhh.com）音源 —— 通过资源嗅探其网页前端得到的真实接口。
 *
 * <p>栖弦脚本里调用的是老接口 {@code POST /api/music/url?type=qq&id=...}，现已返回
 * {@code 401 NEED_PASS}。嗅探 {@code music.lzmhhh.com} 的网页前端（App 2.0，bundle
 * {@code music-BQlxhOu3.js}）发现它真实流程是：</p>
 * <ol>
 *   <li>{@code GET /api/music-pass} → 服务端下发 {@code mm_pass} Cookie（7 天有效）；</li>
 *   <li>{@code POST /api/music/url}（form: id / type / name）带上该 Cookie → 返回
 *       {@code {"code":1,"data":"https://..."}} 真实直链；401 时刷新 Cookie 重试一次。</li>
 * </ol>
 *
 * <p>这与 {@link MusicSource} 的契约一致（歌曲 ID 换直链），所以作为独立音源接入竞速池。
 * 只实现 QQ 平台（type=qq），与 VKeys 的 QQ mid 对应；其他平台需要对应平台的 ID，
 * 当前 Song 没有，留给以后扩展。</p>
 */
public class LzmMusicSource extends MusicSource {
    private static final String TAG = "VKeysLzm";
    private static final String BASE = "https://music.lzmhhh.com";
    private static final String PASS_URL = BASE + "/api/music-pass";
    private static final String URL_API = BASE + "/api/music/url";
    private static final String REFERER = BASE + "/";
    private static final int CONNECT_MS = 2500;
    private static final int READ_MS = 5000;

    /** Process-lifetime mm_pass cookie; refreshed on 401 or when absent. */
    private static volatile String cookie = "";

    public LzmMusicSource() {
        super("lzm", "明明音乐",
                "music.lzmhhh.com 网页资源嗅探接口，QQ mid 换真实直链（需 mm_pass Cookie）",
                false, false);
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "明明音乐";
    }

    @Override
    public long firstAttemptTimeoutMs() {
        return 6000L;
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException(name + " 无可用直链");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song == null || song.mid == null || song.mid.trim().isEmpty()
                || song.mid.startsWith("bili:")) {
            throw new IOException("缺少 QQ mid");
        }
        String mid = song.mid.trim();
        String name = (song.title == null ? "" : song.title)
                + (song.artist == null || song.artist.isEmpty() ? "" : " - " + song.artist);
        String form = "id=" + Http.encode(mid) + "&type=qq&name=" + Http.encode(name);

        // First attempt with the cached cookie, then a forced refresh on 401 — same as the web app.
        for (int attempt = 0; attempt < 2; attempt++) {
            String useCookie = attempt == 0 ? cookie : refreshCookie();
            Http.Response response = postForm(URL_API, form, useCookie);
            if (response.code == 401) {
                Log.i(TAG, "NEED_PASS, refreshing mm_pass cookie (attempt " + attempt + ")");
                cookie = "";
                continue;
            }
            if (response.code < 200 || response.code >= 300) {
                throw new IOException("HTTP " + response.code);
            }
            JSONObject root = new JSONObject(response.body);
            if (root.optInt("code", -1) != 1) {
                throw new IOException("明明音乐无可用直链");
            }
            String direct = Song.str(root, "data");
            if (!isQqDirect(direct)) {
                Log.i(TAG, "invalid direct url for mid=" + mid);
                throw new IOException("明明音乐返回无效直链");
            }
            return java.util.Collections.singletonList(direct);
        }
        throw new IOException("明明音乐鉴权失败");
    }

    /** GET /api/music-pass and extract the mm_pass cookie from Set-Cookie. */
    private static String refreshCookie() throws IOException {
        Http.Response response = Http.request(PASS_URL, REFERER, true,
                CONNECT_MS, READ_MS, 256 * 1024);
        String setCookie = response.setCookie == null ? "" : response.setCookie;
        String mmPass = extractCookie(setCookie, "mm_pass");
        if (mmPass.isEmpty()) {
            throw new IOException("无法获取 mm_pass");
        }
        cookie = "mm_pass=" + mmPass;
        Log.i(TAG, "mm_pass refreshed, len=" + mmPass.length());
        return cookie;
    }

    /** Extract one cookie value from a Set-Cookie header (handles multiple headers). */
    private static String extractCookie(String header, String key) {
        if (header == null || header.isEmpty()) return "";
        String[] parts = header.split(";");
        for (String part : parts) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq > 0 && trimmed.substring(0, eq).trim().equals(key)) {
                return trimmed.substring(eq + 1).trim();
            }
        }
        return "";
    }

    /** Form POST that returns the raw response (including Set-Cookie / status code). */
    private static Http.Response postForm(String url, String form, String cookieValue)
            throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(READ_MS);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Referer", REFERER);
            if (cookieValue != null && !cookieValue.isEmpty()) {
                conn.setRequestProperty("Cookie", cookieValue);
            }
            byte[] payload = form.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String body = "";
            if (stream != null) {
                try {
                    byte[] buf = new byte[8192];
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                    int n;
                    while ((n = stream.read(buf)) != -1) {
                        baos.write(buf, 0, n);
                        if (baos.size() > 512 * 1024) break;
                    }
                    body = baos.toString(StandardCharsets.UTF_8.name());
                } finally {
                    stream.close();
                }
            }
            return new Http.Response(code, conn.getContentType(), conn.getHeaderField("Location"),
                    body, url, conn.getHeaderField("Set-Cookie"));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** QQ 音乐直链白名单，与栖弦/明明前端的 host 校验一致。 */
    private static boolean isQqDirect(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        return lower.contains("stream.qqmusic.qq.com") || lower.contains("qqmusic.qq.com")
                || lower.contains("tc.qq.com") || lower.contains("bdycdn.cn")
                || lower.contains("bdycdn.com");
    }
}
