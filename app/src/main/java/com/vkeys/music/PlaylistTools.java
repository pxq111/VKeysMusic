package com.vkeys.music;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Helpers for playlist share-token codec, share card drawing and BPM / sorting tools. */
final class PlaylistTools {
    static final String TOKEN_PREFIX = "VKS1:";

    static final class ShareData {
        String name = "";
        final List<Song> songs = new ArrayList<>();
    }

    static final class BpmStats {
        int total;
        int measured;
        float avgBpm;
        int slow, mid, fast, veryFast;
    }

    private PlaylistTools() {}

    static String encodeToken(String name, List<Song> tracks) throws Exception {
        JSONObject root = new JSONObject();
        root.put("n", name == null ? "分享歌单" : name);
        JSONArray arr = new JSONArray();
        int limit = Math.min(200, tracks.size());
        for (int i = 0; i < limit; i++) {
            Song s = tracks.get(i);
            if (s != null) arr.put(s.toJson());
        }
        root.put("t", arr);
        byte[] raw = root.toString().getBytes("UTF-8");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(bos);
        gz.write(raw);
        gz.close();
        return TOKEN_PREFIX + android.util.Base64.encodeToString(bos.toByteArray(),
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP);
    }

    static ShareData decodeToken(String input) throws Exception {
        if (input == null) throw new Exception("口令为空");
        int p = input.indexOf(TOKEN_PREFIX);
        if (p < 0) throw new Exception("没有找到 VKS1: 开头的口令，请确认完整复制");
        String tail = input.substring(p + TOKEN_PREFIX.length()).replaceAll("\\s+", "");
        // stop at characters outside Base64 URL-safe alphabet (e.g. trailing Chinese punctuation)
        int end = 0;
        while (end < tail.length()) {
            char c = tail.charAt(end);
            if (!(Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '=')) break;
            end++;
        }
        byte[] zipped = android.util.Base64.decode(tail.substring(0, end), android.util.Base64.URL_SAFE);
        ByteArrayInputStream bis = new ByteArrayInputStream(zipped);
        GZIPInputStream gz = new GZIPInputStream(bis);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = gz.read(buf)) > 0) out.write(buf, 0, n);
        gz.close();
        JSONObject root = new JSONObject(new String(out.toByteArray(), "UTF-8"));
        ShareData sd = new ShareData();
        sd.name = root.optString("n", "好友分享歌单");
        JSONArray arr = root.optJSONArray("t");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                Song s = Song.fromJson(arr.optJSONObject(i));
                if (s != null && !s.title.isEmpty()) sd.songs.add(s);
            }
        }
        if (sd.songs.isEmpty()) throw new Exception("口令里的曲目列表为空或已损坏");
        return sd;
    }

    static BpmStats computeBpm(android.content.Context ctx, List<Song> songs) {
        BpmStats st = new BpmStats();
        st.total = songs.size();
        float sum = 0f;
        for (Song s : songs) {
            AudioFeatureAnalyzer.Features f = AudioFeatureAnalyzer.peekCached(ctx, s);
            if (f != null && f.bpm > 0) {
                st.measured++;
                sum += f.bpm;
                if (f.bpm < 85) st.slow++;
                else if (f.bpm < 115) st.mid++;
                else if (f.bpm < 140) st.fast++;
                else st.veryFast++;
            }
        }
        st.avgBpm = st.measured > 0 ? sum / st.measured : 0f;
        return st;
    }

    static List<Song> sortByBpm(android.content.Context ctx, List<Song> input) {
        final Map<String, Float> bpmMap = new HashMap<>();
        for (Song s : input) {
            AudioFeatureAnalyzer.Features f = AudioFeatureAnalyzer.peekCached(ctx, s);
            if (f != null && f.bpm > 0) bpmMap.put(keyOf(s), f.bpm);
        }
        List<Song> out = new ArrayList<>(input);
        Collections.sort(out, (a, b) -> {
            float ba = bpmMap.containsKey(keyOf(a)) ? bpmMap.get(keyOf(a)) : 9999f;
            float bb = bpmMap.containsKey(keyOf(b)) ? bpmMap.get(keyOf(b)) : 9999f;
            if (ba != bb) return Float.compare(ba, bb);
            return keyOf(a).compareTo(keyOf(b));
        });
        return out;
    }

    static List<Song> sortByArtist(List<Song> input) {
        Map<String, List<Song>> groups = new LinkedHashMap<>();
        for (Song s : input) {
            String a = s.artist == null || s.artist.isEmpty() ? "未知歌手" : s.artist;
            List<Song> g = groups.get(a);
            if (g == null) { g = new ArrayList<>(); groups.put(a, g); }
            g.add(s);
        }
        List<String> keys = new ArrayList<>(groups.keySet());
        Collections.sort(keys, String.CASE_INSENSITIVE_ORDER);
        List<Song> out = new ArrayList<>();
        for (String k : keys) out.addAll(groups.get(k));
        return out;
    }

    static List<Song> shuffle(List<Song> input) {
        List<Song> out = new ArrayList<>(input);
        Collections.shuffle(out, new Random());
        return out;
    }

    static List<Song> dedupe(List<Song> input) {
        List<Song> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Song s : input) {
            String k = s.mid != null && !s.mid.isEmpty() ? "m:" + s.mid : "t:" + s.title + "|" + s.artist;
            if (seen.add(k)) out.add(s);
        }
        return out;
    }

    private static String keyOf(Song s) {
        String k = RouteCache.keyOf(s);
        return k == null || k.isEmpty() ? s.title + "|" + s.artist : k;
    }

    static Bitmap renderShareCard(android.app.Activity act, String name, List<Song> tracks) {
        Bitmap bmp = Bitmap.createBitmap(1080, 1440, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int accent = ThemeColors.accent(act);
        p.setShader(new LinearGradient(0, 0, 1080, 1440,
                new int[]{Color.rgb(24, 28, 48), Color.rgb(44, 36, 76), Color.rgb(18, 20, 34)},
                null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 1080, 1440, p);
        p.setShader(null);

        p.setColor(accent);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setColor(Color.argb(45, Color.red(accent), Color.green(accent), Color.blue(accent)));
        c.drawCircle(960, 140, 230, glow);

        p.setColor(accent); p.setTextSize(30);
        c.drawText("VKeys 音乐 · 私藏歌单分享", 72, 110, p);
        p.setColor(Color.WHITE);
        String title = name == null || name.isEmpty() ? "未命名歌单" : name;
        p.setTextSize(title.length() > 10 ? 56f : 68f);
        c.drawText(ellipsize(p, title, 936), 72, 205, p);
        p.setColor(Color.argb(185, 255, 255, 255)); p.setTextSize(28);
        c.drawText("共 " + tracks.size() + " 首曲目 · 口令与这张卡片一起发给你", 72, 262, p);

        int show = Math.min(12, tracks.size());
        float y = 355;
        for (int i = 0; i < show; i++) {
            Song s = tracks.get(i);
            p.setColor(accent); p.setTextSize(26);
            c.drawText(String.format(java.util.Locale.US, "%02d", i + 1), 72, y, p);
            p.setColor(Color.WHITE); p.setTextSize(31);
            String line = ellipsize(p, s.title, 620);
            c.drawText(line, 138, y, p);
            p.setColor(Color.argb(170, 255, 255, 255)); p.setTextSize(25);
            String artist = s.artist == null ? "" : s.artist;
            c.drawText(ellipsize(p, artist, 240), 1008 - p.measureText(ellipsize(p, artist, 240)), y, p);
            y += 66;
        }

        p.setColor(Color.argb(26, 255, 255, 255));
        c.drawRoundRect(new RectF(64, 1240, 1016, 1372), 24, 24, p);
        p.setColor(Color.WHITE); p.setTextSize(26);
        c.drawText("好友导入：VKeys 首页 → 我的歌单 → 新建歌单", 92, 1296, p);
        p.setColor(Color.argb(180, 255, 255, 255)); p.setTextSize(24);
        c.drawText("→ 点底部「粘贴好友分享口令 ›」粘贴口令即可一键还原", 92, 1340, p);
        return bmp;
    }

    private static String ellipsize(Paint p, String s, float maxW) {
        if (s == null) return "";
        if (p.measureText(s) <= maxW) return s;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (p.measureText(b.toString() + "…") > maxW) break;
            b.append(s.charAt(i));
        }
        return b.toString() + "…";
    }
}
