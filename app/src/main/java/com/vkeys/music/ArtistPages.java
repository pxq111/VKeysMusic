package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 「点歌手」的统一入口：任意歌手都进入 QQ 音乐式歌手主页。
 *
 * <p>内置写真只对 24 位知名歌手有，但主页的背景/头像现在通过 {@link ArtistArtwork}
 * 并发从网易云/QQ 音乐抓取，所以不再需要把没有内置写真的歌手回落到普通搜索。</p>
 */
final class ArtistPages {
    private ArtistPages() {
    }

    static void open(Activity activity, String rawName) {
        if (activity == null) return;
        String name = cleanName(rawName);
        if (name.isEmpty()) return;
        Intent intent = new Intent(activity, ArtistActivity.class);
        intent.putExtra(ArtistActivity.EXTRA_ARTIST, name);
        activity.startActivity(intent);
    }

    /** 多人合唱（"A / B"）只取第一位作为整块点击的兜底；分段点击由 PlayerActivity 的 Span 处理。 */
    static String cleanName(String rawName) {
        String[] parts = split(rawName);
        return parts.length == 0 ? "" : parts[0];
    }

    /**
     * 把 "周杰伦 / 费玉清"、"A、B、C"、"A feat. B" 拆成独立歌手名。
     * 播放页作者栏用它生成可分别点击的 Span；斜杠两边点开的是不同歌手主页。
     */
    static String[] split(String rawName) {
        if (rawName == null) return new String[0];
        String[] chunks = rawName.split("\\s*(?:/|、|,|，|&|;|；|\\\\|feat\\.|ft\\.)\\s*",
                -1);
        java.util.List<String> out = new ArrayList<>();
        for (String chunk : chunks) {
            String value = chunk == null ? "" : chunk.trim();
            if (!value.isEmpty() && !value.equalsIgnoreCase("feat")) out.add(value);
        }
        return out.toArray(new String[0]);
    }

    /**
     * 严格判断两个名字是不是同一位歌手：只认"规范化后相等"或"去掉括号/常见英文前缀后相等"。
     *
     * <p>刻意<b>不</b>用 contains —— "王菲" 会误配到 "王菲儿"，"周深" 会误配到 "周深工作室"，
     * 这正是搜图抓到陌生人的根因。带前缀的写法（G.E.M.邓紫棋、邓紫棋(G.E.M.)）用
     * {@link #stripDecorations} 归一化后仍可命中。</p>
     */
    static boolean isSameArtist(String a, String b) {
        String na = normalize(a);
        String nb = normalize(b);
        if (na.isEmpty() || nb.isEmpty()) return false;
        if (na.equals(nb)) return true;
        String sa = stripDecorations(na);
        String sb = stripDecorations(nb);
        return !sa.isEmpty() && sa.equals(sb);
    }

    /** 去掉括号内容和常见英文署名前缀，其余字符原样保留（不做 contains 模糊化）。 */
    static String stripDecorations(String normalized) {
        if (normalized == null) return "";
        String s = normalized.replaceAll("[（(][^）)]*[）)]", "");
        String[] prefixes = {"g.e.m.", "feat.", "ft.", "vs.", "mc.", "dj."};
        boolean changed = true;
        while (changed) {
            changed = false;
            String lower = s.toLowerCase(Locale.ROOT);
            for (String prefix : prefixes) {
                if (lower.startsWith(prefix) && s.length() > prefix.length()) {
                    s = s.substring(prefix.length()).trim();
                    changed = true;
                    break;
                }
            }
        }
        return s;
    }

    /**
     * 匹配内置真实写真里的知名歌手。支持「周杰伦 / 费玉清」「G.E.M. 邓紫棋」这类写法：
     * 逐个歌手名做严格匹配，避免 "王菲" 误配到 "王菲儿"。
     */
    static Curated.Artist findArtist(String name) {
        if (name == null) return null;
        String[] parts = split(name);
        for (Curated.Artist artist : Curated.artists()) {
            String key = normalize(artist.name);
            if (key.isEmpty()) continue;
            if (isSameArtist(name, artist.name)) return artist;
            for (String part : parts) {
                if (isSameArtist(part, artist.name)) return artist;
            }
        }
        return null;
    }

    /** 规范化：去空格、全角空格、小写；标点保留，交由 stripDecorations 处理。 */
    static String normalize(String value) {
        if (value == null) return "";
        return value.replace(" ", "").replace("　", "").toLowerCase(Locale.ROOT);
    }
}
