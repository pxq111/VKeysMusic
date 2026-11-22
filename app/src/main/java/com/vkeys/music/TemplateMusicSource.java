package com.vkeys.music;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Generic public/custom source. The URL template may contain {mid}, {id}, {title},
 * {artist} and {album}. The endpoint may return:
 *   - a 302 redirect,
 *   - an audio stream (the API URL itself is then used as a proxy),
 *   - a plain URL,
 *   - JSON with url / data.url / data fields.
 */
public class TemplateMusicSource extends MusicSource {
    private final String template;
    private final String referer;

    public TemplateMusicSource(String id, String name, String description,
                               String template, String referer, boolean custom) {
        super(id, name, description, custom, false);
        this.template = template;
        this.referer = referer == null || referer.isEmpty() ? Http.QQ_REFERER : referer;
    }

    public String template() {
        return template;
    }

    @Override
    public String resolve(Song song) throws Exception {
        String requestUrl = expand(template, song);
        Http.Response response = Http.request(requestUrl, referer, false,
                3200, 4200, 512 * 1024);

        if (response.isRedirect()) {
            String location = Http.absolute(requestUrl, response.location);
            if (!location.isEmpty()) return location;
            throw new IOException("跳转地址为空");
        }
        if (!response.isOk()) {
            throw new IOException("HTTP " + response.code);
        }
        if (response.isAudio()) {
            // The public endpoint proxies the audio itself. MediaPlayer can stream this URL.
            return requestUrl;
        }

        String body = response.body == null ? "" : response.body.trim();
        if (body.isEmpty()) throw new IOException("源返回空内容");
        String parsed = extractUrl(body);
        if (parsed == null || parsed.trim().isEmpty()) {
            throw new IOException("源未返回播放地址");
        }
        return Http.absolute(requestUrl, parsed.trim());
    }

    private String extractUrl(String body) {
        String trimmed = body.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return trimmed;
        }
        if (trimmed.startsWith("{")) {
            try {
                JSONObject root = new JSONObject(trimmed);
                String direct = firstNonEmpty(root.optString("url"),
                        root.optString("location"), root.optString("src"));
                if (!direct.isEmpty()) return direct;
                Object data = root.opt("data");
                if (data instanceof JSONObject) {
                    JSONObject obj = (JSONObject) data;
                    direct = firstNonEmpty(obj.optString("url"), obj.optString("src"),
                            obj.optString("location"));
                    if (!direct.isEmpty()) return direct;
                } else if (data instanceof String) {
                    String text = ((String) data).trim();
                    if (text.startsWith("http")) return text;
                }
            } catch (Exception ignored) {
                return null;
            }
        }
        if (trimmed.startsWith("[")) {
            try {
                JSONArray array = new JSONArray(trimmed);
                if (array.length() > 0) {
                    Object first = array.opt(0);
                    if (first instanceof JSONObject) {
                        return ((JSONObject) first).optString("url");
                    }
                    if (first instanceof String) return (String) first;
                }
            } catch (Exception ignored) {
                return null;
            }
        }
        int httpIndex = trimmed.indexOf("http://");
        if (httpIndex < 0) httpIndex = trimmed.indexOf("https://");
        if (httpIndex >= 0) {
            String tail = trimmed.substring(httpIndex).trim();
            int end = tail.indexOf('\n');
            if (end > 0) tail = tail.substring(0, end);
            return tail.replace("\\/", "/").replace("\"", "").trim();
        }
        return null;
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty() && !"null".equals(value)) {
                return value.trim();
            }
        }
        return "";
    }

    public static String expand(String template, Song song) {
        return template
                .replace("{mid}", enc(song.mid))
                .replace("{id}", enc(song.id))
                .replace("{title}", enc(song.title))
                .replace("{artist}", enc(song.artist))
                .replace("{album}", enc(song.album));
    }

    private static String enc(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return "";
        }
    }
}
