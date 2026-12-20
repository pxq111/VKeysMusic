package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;

import java.util.Locale;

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

    /** 多人合唱（"A / B"）只取第一作者进主页，避免把两个人的名字当成一个歌手去搜图。 */
    static String cleanName(String rawName) {
        if (rawName == null) return "";
        String name = rawName.trim();
        int slash = name.indexOf('/');
        if (slash > 0) name = name.substring(0, slash).trim();
        int amp = name.indexOf('&');
        if (amp > 0) name = name.substring(0, amp).trim();
        return name;
    }

    /**
     * 匹配内置真实写真里的知名歌手。支持「周杰伦 / 费玉清」「G.E.M. 邓紫棋」这类写法：
     * 逐个歌手名做完整相等或后缀匹配，避免「王菲」误配到「王菲儿」。
     */
    static Curated.Artist findArtist(String name) {
        if (name == null) return null;
        String[] parts = name.split("[/、,，&]");
        for (Curated.Artist artist : Curated.artists()) {
            String key = normalize(artist.name);
            if (key.isEmpty()) continue;
            if (normalize(name).equals(key)) return artist;
            for (String part : parts) {
                String token = normalize(part);
                if (token.equals(key) || token.endsWith(key)) return artist;
            }
        }
        return null;
    }

    static String normalize(String value) {
        if (value == null) return "";
        return value.replace(" ", "").replace("　", "").toLowerCase(Locale.ROOT);
    }
}
