package com.vkeys.music;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Small HTTP helper for source resolvers. Audio responses are never downloaded here:
 * their final URL is handed to MediaPlayer, which streams them with the required headers.
 */
public final class Http {
    public static final String UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    /** PC 网页浏览器 UA：携带网页端 Cookie（如网易云 MUSIC_U）请求网页接口时必须使用电脑端标识。 */
    public static final String PC_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    public static final String QQ_REFERER = "https://y.qq.com/";
    public static final String BILI_REFERER = "https://www.bilibili.com/";

    private Http() {
    }

    public static Response request(String url, String referer, boolean followRedirects,
                                   int connectMs, int readMs, int maxBody) throws IOException {
        return request(url, referer, followRedirects, connectMs, readMs, maxBody, null, null);
    }

    public static Response request(String url, String referer, boolean followRedirects,
                                   int connectMs, int readMs, int maxBody,
                                   Map<String, String> extraHeaders) throws IOException {
        return request(url, referer, followRedirects, connectMs, readMs, maxBody, extraHeaders, null);
    }

    public static Response request(String url, String referer, boolean followRedirects,
                                   int connectMs, int readMs, int maxBody,
                                   Map<String, String> extraHeaders, String cookie) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(followRedirects);
            conn.setRequestProperty("User-Agent", url.contains("music.163.com") ? PC_UA : UA);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (referer != null && !referer.isEmpty()) {
                conn.setRequestProperty("Referer", referer);
            }
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }
            if (extraHeaders != null) {
                for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                    conn.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            int code = conn.getResponseCode();
            String type = conn.getContentType();
            String location = conn.getHeaderField("Location");
            String setCookie = conn.getHeaderField("Set-Cookie");
            if (isAudio(type)) {
                return new Response(code, type, location, "", url, setCookie);
            }
            InputStream stream = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String body = stream == null ? "" : readLimited(stream, maxBody);
            return new Response(code, type, location, body, url, setCookie);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static Response request(String url, String referer) throws IOException {
        return request(url, referer, false, 3500, 4200, 512 * 1024);
    }

    /**
     * JSON GET with the generous timeouts a music API needs. Returns the parsed body only;
     * the caller decides what a valid payload looks like.
     */
    public static String getJson(String url, String referer, String cookie,
                                 int connectMs, int readMs) throws IOException {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/json, text/plain, */*");
        Response response = request(url, referer, true, connectMs, readMs, 2 * 1024 * 1024,
                headers, cookie);
        if (!response.isOk()) throw new IOException("HTTP " + response.code);
        String body = response.body == null ? "" : response.body.trim();
        if (body.isEmpty()) throw new IOException("空响应");
        return body;
    }

    /** Form-encoded POST, used by Bilibili's status/detail endpoints. */
    public static String postForm(String url, String form, String referer, String cookie,
                                  int connectMs, int readMs) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", url.contains("music.163.com") ? PC_UA : UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (referer != null && !referer.isEmpty()) {
                conn.setRequestProperty("Referer", referer);
            }
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }
            byte[] payload = (form == null ? "" : form).getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream();
            String body = stream == null ? "" : readLimited(stream, 2 * 1024 * 1024);
            if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
            return body;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean isAudio(String contentType) {
        if (contentType == null) return false;
        String lower = contentType.toLowerCase();
        return lower.startsWith("audio/")
                || lower.contains("octet-stream")
                || lower.contains("mpegurl");
    }

    private static String readLimited(InputStream in, int maxBytes) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) {
                out.write(buffer, 0, n);
                if (out.size() >= maxBytes) break;
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    public static String absolute(String base, String location) {
        if (location == null || location.trim().isEmpty()) return "";
        String loc = location.trim();
        if (loc.startsWith("http://") || loc.startsWith("https://")) return loc;
        if (loc.startsWith("//")) return "https:" + loc;
        try {
            return new URL(new URL(base), loc).toString();
        } catch (Exception e) {
            return loc;
        }
    }

    public static String encode(String value) {
        try {
            // URLEncoder encodes a space as '+', which is only correct inside a form body.
            // Query values must use %20, otherwise the server sees literal plus signs.
            return java.net.URLEncoder.encode(value == null ? "" : value,
                    StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            return "";
        }
    }

    public static class Response {
        public final int code;
        public final String contentType;
        public final String location;
        public final String body;
        public final String url;
        public final String setCookie;

        public Response(int code, String contentType, String location, String body, String url) {
            this(code, contentType, location, body, url, "");
        }

        public Response(int code, String contentType, String location, String body, String url,
                        String setCookie) {
            this.code = code;
            this.contentType = contentType == null ? "" : contentType;
            this.location = location == null ? "" : location;
            this.body = body == null ? "" : body;
            this.url = url;
            this.setCookie = setCookie == null ? "" : setCookie;
        }

        public boolean isRedirect() {
            return code >= 300 && code < 400;
        }

        public boolean isOk() {
            return code >= 200 && code < 300;
        }

        public boolean isAudio() {
            return Http.isAudio(contentType);
        }
    }
}
