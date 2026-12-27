package com.vkeys.music;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 本地听歌统计（基于最近播放记录，零服务器）与本周小结分享卡片绘制。 */
final class ListenStats {

    static final class Summary {
        int totalRecords;
        int weekPlays;
        int weekMinutes;
        final List<String[]> topSongs = new ArrayList<>(); // {title, artist, countText}
        final List<String[]> topArtists = new ArrayList<>();
        String topArtistLine = "";
        String rangeLabel = "";
    }

    private ListenStats() {
    }

    static Summary compute(Activity activity) {
        List<RecentStore.Entry> all = RecentStore.list(activity);
        Summary s = new Summary();
        s.totalRecords = all.size();
        long now = System.currentTimeMillis();
        long weekAgo = now - 7L * 24L * 3600L * 1000L;
        Map<String, Integer> songCount = new HashMap<>();
        Map<String, String[]> songMeta = new HashMap<>();
        Map<String, Integer> artistCount = new HashMap<>();
        Map<String, Integer> weekSongCount = new HashMap<>();
        for (RecentStore.Entry e : all) {
            if (e.playedAt >= weekAgo) {
                s.weekPlays++;
                s.weekMinutes += Math.max(0, e.durationSec) / 60;
                String key = e.title + "|" + e.artist;
                Integer old = weekSongCount.get(key);
                weekSongCount.put(key, old == null ? 1 : old + 1);
            }
            Integer old = songCount.get(e.title + "|" + e.artist);
            songCount.put(e.title + "|" + e.artist, old == null ? 1 : old + 1);
            songMeta.put(e.title + "|" + e.artist, new String[]{e.title, e.artist});
            String aKey = e.artist == null || e.artist.isEmpty() ? "未知歌手" : e.artist;
            Integer aOld = artistCount.get(aKey);
            artistCount.put(aKey, aOld == null ? 1 : aOld + 1);
        }
        s.rangeLabel = "近 7 天记录 · 本地统计样本 " + all.size() + " 条";

        List<Map.Entry<String, Integer>> ws = sortDesc(weekSongCount.isEmpty() ? songCount : weekSongCount);
        for (int i = 0; i < Math.min(5, ws.size()); i++) {
            String k = ws.get(i).getKey();
            String[] meta = songMeta.get(k);
            String title = meta != null ? meta[0] : k;
            String artist = meta != null ? meta[1] : "";
            s.topSongs.add(new String[]{title, artist, ws.get(i).getValue() + " 次"});
        }
        List<Map.Entry<String, Integer>> as = sortDesc(artistCount);
        for (int i = 0; i < Math.min(3, as.size()); i++) {
            s.topArtists.add(new String[]{as.get(i).getKey(), as.get(i).getValue() + " 次"});
        }
        if (!s.topArtists.isEmpty()) s.topArtistLine = s.topArtists.get(0)[0];
        return s;
    }

    private static List<Map.Entry<String, Integer>> sortDesc(Map<String, Integer> map) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>(map.entrySet());
        list.sort((a, b) -> b.getValue().compareTo(a.getValue()));
        return list;
    }

    static Bitmap renderCard(Activity activity, Summary s) {
        int W = 1080, H = 1520;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        int accent = ThemeColors.accent(activity);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, W, H, Color.rgb(26, 19, 54), Color.rgb(10, 13, 32), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(new RadialGradient(W * 0.5f, 160f, 680f, accent & 0x55FFFFFF, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(0xB8FFFFFF);
        p.setTextSize(26f);
        p.setLetterSpacing(0.15f);
        c.drawText("VKEYS MUSIC · 听歌小结", W / 2f, 110, p);
        p.setLetterSpacing(0f);

        p.setTypeface(Typeface.create("serif", Typeface.BOLD));
        p.setColor(0xFFFFE39A);
        p.setTextSize(64f);
        c.drawText("我的音乐时光报告", W / 2f, 205, p);

        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(26f);
        p.setColor(0xAAFFFFFF);
        c.drawText(s.rangeLabel, W / 2f, 258, p);

        // 三个核心数字卡
        String[] nums = {String.valueOf(s.weekPlays), String.valueOf(s.weekMinutes), s.topArtistLine.isEmpty() ? "—" : trim(s.topArtistLine, 5)};
        String[] labels = {"近 7 天播放（次）", "累计聆听时长（分）", "最爱歌手"};
        for (int i = 0; i < 3; i++) {
            float left = 60 + i * 324f;
            Paint card = new Paint(Paint.ANTI_ALIAS_FLAG);
            card.setColor(0x1AFFFFFF);
            c.drawRoundRect(new android.graphics.RectF(left, 300, left + 304, 470), 26, 26, card);
            p.setColor(Color.WHITE);
            p.setTextSize(nums[i].length() > 6 ? 34f : 56f);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            c.drawText(nums[i], left + 152, 385, p);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(23f);
            p.setColor(0xB8FFFFFF);
            c.drawText(labels[i], left + 152, 434, p);
        }

        // Top 5 单曲
        p.setTextAlign(Paint.Align.LEFT);
        p.setColor(0xFFFFD97A);
        p.setTextSize(30f);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        c.drawText("最常循环单曲 TOP 5", 72, 565, p);

        for (int i = 0; i < s.topSongs.size(); i++) {
            String[] row = s.topSongs.get(i);
            float y = 640 + i * 116f;
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(36f);
            p.setColor(i == 0 ? 0xFFFFD97A : 0x80FFFFFF);
            c.drawText(String.valueOf(i + 1), 76, y, p);

            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setColor(Color.WHITE);
            p.setTextSize(32f);
            c.drawText(ellipsize(p, row[0], 760f), 145, y, p);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(23f);
            p.setColor(0xA8FFFFFF);
            c.drawText(ellipsize(p, row[1], 760f), 145, y + 34, p);

            p.setTextAlign(Paint.Align.RIGHT);
            p.setTextSize(24f);
            p.setColor(accent | 0xFF000000);
            p.setColor(0xFFFFD97A);
            c.drawText(row[2], W - 72, y, p);
            p.setTextAlign(Paint.Align.LEFT);
        }

        // 最爱歌手行
        p.setColor(0xFFFFD97A);
        p.setTextSize(28f);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        c.drawText("常听歌手", 72, 1255, p);
        p.setTypeface(Typeface.DEFAULT);
        p.setColor(0xE8FFFFFF);
        p.setTextSize(26f);
        StringBuilder arts = new StringBuilder();
        for (int i = 0; i < s.topArtists.size(); i++) {
            if (i > 0) arts.append("   ·   ");
            arts.append(s.topArtists.get(i)[0]).append(" (").append(s.topArtists.get(i)[1]).append(")");
        }
        c.drawText(ellipsize(p, arts.toString(), 930f), 72, 1305, p);

        Paint lineP = new Paint();
        lineP.setColor(0x33FFFFFF);
        c.drawLine(72, 1360, W - 72, 1360, lineP);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(24f);
        p.setColor(0xB8FFFFFF);
        c.drawText("数据仅来自本机最近播放记录 · 由 VKeys 音乐生成", W / 2f, 1420, p);
        return bmp;
    }

    private static String trim(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    private static String ellipsize(Paint p, String s, float maxW) {
        if (s == null) return "";
        if (p.measureText(s) <= maxW) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (p.measureText(sb + "…") > maxW) break;
            sb.append(s.charAt(i));
        }
        return sb + "…";
    }
}
