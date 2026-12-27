package com.vkeys.music;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 听歌识曲网络层：腾讯 QQ 音乐（原声 fpType=5 / 哼唱 fpType=4）→ 酷狗 fingerprint → AudD 兜底。
 *
 * <p>输入是 {@link RecognizeActivity} 用 AudioRecord 直录的 8000Hz / 16bit / 单声道裸 PCM，
 * 腾讯与酷狗都直接吃这个格式；AudD 兜底时给它包一层标准 WAV 头。三路均免密钥，
 * 用户自填的 AudD Key 只在最后一路生效。</p>
 */
final class SongRecognizer {
    static final class Match {
        final String artist, title, album, timecode, engine;
        Match(String artist, String title, String album, String timecode, String engine) {
            this.artist = artist == null ? "" : artist.trim();
            this.title = title == null ? "" : title.trim();
            this.album = album == null ? "" : album.trim();
            this.timecode = timecode == null ? "" : timecode.trim();
            this.engine = engine == null ? "" : engine;
        }
        String query() { return (artist + " " + title).trim(); }
    }

    private static final String QQ_ENDPOINT = "https://c6.y.qq.com/youtu/humming/search";
    private static final String KG_ENDPOINT = "https://gateway.kugou.com/fingerprint.service/v1/music_trackid_mulit";
    private static final String KG_KEY = "OIlwieks28dk2k092lksi2UIkp";
    private static final int KG_APP_ID = 1005;
    private static final int KG_CLIENT_VER = 20489;

    private SongRecognizer() { }

    static Match recognize(File pcmFile, String token, String contentType) throws Exception {
        byte[] pcm = readAll(pcmFile);
        if (pcm.length < 8000 * 2 * 3) {
            throw new Exception("录音太短或没有采到声音，请靠近音源录满 8～10 秒再试");
        }
        // 静音检测：避免拿一段空气去白白请求
        if (rms(pcm) < 40) {
            throw new Exception("没听到明显的音乐声，请调大音量或靠近音箱再试一次");
        }

        Exception lastErr = null;

        // 1) 腾讯 QQ 音乐：原声识别优先，未命中再试哼唱/翻唱识别
        for (int fpType : new int[]{5, 4}) {
            try {
                Match m = qqRecognize(pcm, fpType);
                if (m != null) return m;
            } catch (Exception e) {
                lastErr = e;
            }
        }

        // 2) 酷狗 fingerprint：中文/ACG 曲库互补
        try {
            Match m = kugouRecognize(pcm);
            if (m != null) return m;
        } catch (Exception e) {
            lastErr = e;
        }

        // 3) AudD 兜底（公共 test token 每天 10 次，用户自填 Key 则走自己额度）
        try {
            Match m = auddRecognize(wavWrap(pcm), token);
            if (m != null) return m;
        } catch (Exception e) {
            lastErr = e;
        }

        String hint = lastErr == null ? "" : "（" + lastErr.getMessage() + "）";
        throw new Exception("三路识曲都没匹配到：可能是纯伴奏、现场改编或噪音偏大，建议靠近音箱录满 10 秒再试 " + hint);
    }

    // ---------------------------------------------------------------------------------
    // 腾讯 QQ 音乐
    // ---------------------------------------------------------------------------------

    private static Match qqRecognize(byte[] pcm, int fpType) throws Exception {
        long sessionId = System.currentTimeMillis();
        String url = QQ_ENDPOINT + "?sessionid=" + sessionId + "&recognizetype=1&fpType=" + fpType;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(16000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.connect();
            OutputStream os = conn.getOutputStream();
            os.write(Base64.encode(pcm, Base64.NO_WRAP));
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("腾讯识曲 HTTP " + code);
            String body = readString(code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream());
            JSONObject o = new JSONObject(body);
            if (o.optInt("status", 0) != 1) return null;
            JSONArray list = o.optJSONArray("songlist");
            if (list == null || list.length() == 0) return null;
            JSONObject first = list.getJSONObject(0);
            String title = decodeQqText(first.optString("songname", ""));
            String artist = decodeQqText(first.optString("singername", ""));
            String album = decodeQqText(first.optString("albumname", ""));
            if (title.isEmpty()) return null;
            return new Match(artist, title, album, "", fpType == 5 ? "QQ音乐 · 原声" : "QQ音乐 · 哼唱");
        } finally {
            conn.disconnect();
        }
    }

    /** 腾讯返回的歌名/歌手是 UTF-8 的 Base64；个别版本直接给明文，做兼容。 */
    private static String decodeQqText(String s) {
        if (s == null || s.isEmpty()) return "";
        try {
            byte[] b = Base64.decode(s, Base64.DEFAULT);
            String decoded = new String(b, StandardCharsets.UTF_8);
            if (!decoded.isEmpty() && !decoded.contains("\uFFFD")) return decoded.trim();
        } catch (Exception ignored) {
        }
        return s.trim();
    }

    // ---------------------------------------------------------------------------------
    // 酷狗 fingerprint（Android 签名：MD5(key + 排序参数 + PCM + key)）
    // ---------------------------------------------------------------------------------

    private static Match kugouRecognize(byte[] pcm) throws Exception {
        String dfid = "-";
        String midBig = new java.math.BigInteger(1, md5(dfid.getBytes(StandardCharsets.UTF_8))).toString();
        String uuid = hex(md5((dfid + midBig).getBytes(StandardCharsets.UTF_8)));
        long clienttime = System.currentTimeMillis() / 1000L;

        String[] names = {"appid", "area_code", "clienttime", "clientver", "dfid", "fpid",
                "include_unpublish", "mid", "multi_result", "useid", "uuid"};
        String[] values = {String.valueOf(KG_APP_ID), "1", String.valueOf(clienttime),
                String.valueOf(KG_CLIENT_VER), dfid, String.valueOf(System.currentTimeMillis()),
                "1", midBig, "1", "0", uuid};
        // 已按字典序排列，原样拼接即 sorted params
        StringBuilder paramsStr = new StringBuilder();
        StringBuilder query = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            paramsStr.append(names[i]).append('=').append(values[i]);
            if (i > 0) query.append('&');
            query.append(names[i]).append('=').append(encode(values[i]));
        }
        MessageDigest md = MessageDigest.getInstance("MD5");
        md.update(KG_KEY.getBytes(StandardCharsets.UTF_8));
        md.update(paramsStr.toString().getBytes(StandardCharsets.UTF_8));
        md.update(pcm);
        md.update(KG_KEY.getBytes(StandardCharsets.UTF_8));
        query.append("&signature=").append(hex(md.digest()));

        HttpURLConnection conn = (HttpURLConnection) new URL(KG_ENDPOINT + "?" + query).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(16000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("dfid", dfid);
            conn.setRequestProperty("mid", midBig);
            conn.setRequestProperty("clienttime", String.valueOf(clienttime));
            conn.setRequestProperty("kg-rc", "1");
            conn.setRequestProperty("kg-thash", "5d816a0");
            conn.setRequestProperty("kg-rec", "1");
            conn.setRequestProperty("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F");
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.connect();
            OutputStream os = conn.getOutputStream();
            os.write(pcm);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("酷狗识曲 HTTP " + code);
            String body = readString(conn.getInputStream());
            JSONObject o = new JSONObject(body);
            if (o.optInt("error_code", 1) != 0) return null;
            JSONArray arr = o.optJSONArray("data");
            if (arr == null || arr.length() == 0) return null;
            JSONObject item = arr.getJSONObject(0);
            String title = firstNonEmpty(item, "songname", "song_name", "filename");
            String artist = "";
            JSONArray authors = item.optJSONArray("authors");
            if (authors != null && authors.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < authors.length(); i++) {
                    JSONObject a = authors.optJSONObject(i);
                    if (a != null) {
                        String n = firstNonEmpty(a, "author_name", "name");
                        if (!n.isEmpty()) {
                            if (sb.length() > 0) sb.append('、');
                            sb.append(n);
                        }
                    }
                }
                artist = sb.toString();
            }
            if (artist.isEmpty()) artist = firstNonEmpty(item, "singername", "singer_name");
            String album = "";
            Object al = item.opt("album");
            if (al instanceof JSONArray && ((JSONArray) al).length() > 0) {
                JSONObject a0 = ((JSONArray) al).optJSONObject(0);
                if (a0 != null) album = firstNonEmpty(a0, "albumname", "album_name", "name");
            } else if (al instanceof JSONObject) {
                album = firstNonEmpty((JSONObject) al, "albumname", "album_name", "name");
            }
            if (album.isEmpty()) album = firstNonEmpty(item, "album_name");
            if (title.isEmpty()) return null;
            return new Match(artist, title, album, "", "酷狗 · 听歌识曲");
        } finally {
            conn.disconnect();
        }
    }

    private static String firstNonEmpty(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "").trim();
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    private static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static byte[] md5(byte[] data) throws Exception {
        return MessageDigest.getInstance("MD5").digest(data);
    }

    private static String hex(byte[] b) {
        char[] chars = "0123456789abcdef".toCharArray();
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            out[i * 2] = chars[(b[i] >> 4) & 0xF];
            out[i * 2 + 1] = chars[b[i] & 0xF];
        }
        return new String(out);
    }

    // ---------------------------------------------------------------------------------
    // AudD 兜底：把 8kHz PCM 包成 WAV
    // ---------------------------------------------------------------------------------

    private static byte[] wavWrap(byte[] pcm) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(pcm.length + 44);
        bos.write("RIFF".getBytes(StandardCharsets.US_ASCII));
        writeLe32(bos, 36 + pcm.length);
        bos.write("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
        writeLe32(bos, 16);
        writeLe16(bos, 1);          // PCM
        writeLe16(bos, 1);          // mono
        writeLe32(bos, 8000);       // sample rate
        writeLe32(bos, 8000 * 2);   // byte rate
        writeLe16(bos, 2);          // block align
        writeLe16(bos, 16);         // bits per sample
        bos.write("data".getBytes(StandardCharsets.US_ASCII));
        writeLe32(bos, pcm.length);
        bos.write(pcm);
        return bos.toByteArray();
    }

    private static void writeLe16(OutputStream os, int v) throws Exception {
        os.write(v & 0xFF); os.write((v >> 8) & 0xFF);
    }
    private static void writeLe32(OutputStream os, int v) throws Exception {
        os.write(v & 0xFF); os.write((v >> 8) & 0xFF); os.write((v >> 16) & 0xFF); os.write((v >> 24) & 0xFF);
    }

    private static Match auddRecognize(byte[] wav, String token) throws Exception {
        String boundary = "----VKeysRec" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL("https://api.audd.io/").openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.connect();

            DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
            String tk = token == null || token.trim().isEmpty() ? "test" : token.trim();
            writeField(dos, boundary, "api_token", tk);
            writeField(dos, boundary, "return", "timecode");
            dos.writeBytes("--" + boundary + "\r\n");
            dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"clip.wav\"\r\n");
            dos.writeBytes("Content-Type: audio/wav\r\n\r\n");
            dos.write(wav);
            dos.writeBytes("\r\n--" + boundary + "--\r\n");
            dos.flush();
            dos.close();

            int code = conn.getResponseCode();
            String body = readString(code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300 || body.isEmpty()) return null;
            JSONObject o = new JSONObject(body);
            if (!"success".equals(o.optString("status", ""))) return null;
            JSONObject res = o.optJSONObject("result");
            if (res == null) return null;
            String title = res.optString("title", "").trim();
            if (title.isEmpty()) return null;
            return new Match(res.optString("artist", ""), title, res.optString("album", ""),
                    res.optString("timecode", ""), token != null && !token.trim().isEmpty() ? "AudD · 自定义Key" : "AudD · 公共");
        } finally {
            conn.disconnect();
        }
    }

    private static void writeField(DataOutputStream dos, String boundary, String name, String value) throws Exception {
        dos.writeBytes("--" + boundary + "\r\n");
        dos.writeBytes("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n");
        byte[] utf8 = value.getBytes("UTF-8");
        dos.write(utf8, 0, utf8.length);
        dos.writeBytes("\r\n");
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream fis = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(f.length(), 8 * 1024 * 1024));
            byte[] b = new byte[16384];
            int n;
            while ((n = fis.read(b)) > 0) bos.write(b, 0, n);
            return bos.toByteArray();
        } finally {
            fis.close();
        }
    }

    private static String readString(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = is.read(b)) > 0) bos.write(b, 0, n);
        is.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static double rms(byte[] pcm) {
        long sum = 0;
        int count = Math.min(pcm.length / 2, 8000 * 2 * 6);
        for (int i = 0; i < count; i++) {
            int s = (pcm[i * 2] & 0xFF) | ((pcm[i * 2 + 1] & 0xFF) << 8);
            if (s >= 32768) s -= 65536;
            sum += (long) s * s;
        }
        return count == 0 ? 0 : Math.sqrt(sum / (double) count);
    }

    static String loadToken(android.content.Context ctx) {
        return ctx.getSharedPreferences("recognizer", android.content.Context.MODE_PRIVATE)
                .getString("audd_token", "");
    }

    static void saveToken(android.content.Context ctx, String token) {
        ctx.getSharedPreferences("recognizer", android.content.Context.MODE_PRIVATE)
                .edit().putString("audd_token", token == null ? "" : token.trim()).apply();
    }

    static String urlEncode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }
}
