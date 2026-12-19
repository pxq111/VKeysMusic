package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;

import java.util.Locale;

/**
 * 「点歌手」的统一入口：内置写真里的知名歌手进入 QQ 音乐式歌手主页，其余走全网搜索。
 */
final class ArtistPages {
    private ArtistPages() {
    }

    static void open(Activity activity, String rawName) {
        if (activity == null) return;
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) return;
        Curated.Artist artist = findArtist(name);
        if (artist != null) {
            Intent intent = new Intent(activity, ArtistActivity.class);
            intent.putExtra(ArtistActivity.EXTRA_ARTIST, artist.name);
            activity.startActivity(intent);
        } else {
            Intent intent = new Intent(activity, SearchActivity.class);
            intent.putExtra(SearchActivity.EXTRA_QUERY, name);
            activity.startActivity(intent);
        }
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
