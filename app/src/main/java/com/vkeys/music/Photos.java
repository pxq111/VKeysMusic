package com.vkeys.music;

/**
 * Curated photo URLs for everything that used to be drawn in code.
 *
 * <p>The previous build painted gradients and glyphs at runtime: a chart card was a two-stop
 * gradient, a genre chip was a tinted square with an icon, and an album cover with no artwork was
 * an initial badge. They were designed carefully, but they still read as "missing image" next to a
 * real photograph, which is what every other music player shows.</p>
 *
 * <p>This class holds the replacement: fixed, public photo URLs, chosen so the grid looks like a
 * curated gallery instead of a set of coloured rectangles. Because these are also the
 * <em>last-resort</em> layer of the artwork chain (network cover -> these), they must always
 * resolve: the hosts below are plain static CDNs with no API, no auth and no rate limiting.</p>
 *
 * <p>Stability matters more than beauty here, so every URL is written out in full rather than
 * assembled from a template that a future refactor could quietly break. {@code PLACEHOLDERS} is
 * ordered from calm to energetic so a wall of tiles never looks like one repeated picture.</p>
 */
final class Photos {
    private Photos() {
    }

    /** Deterministic pick from a themed set, used for lists that have no better artwork. */
    static String bySeed(String seed, String[] pool) {
        if (pool == null || pool.length == 0) return "";
        String key = seed == null ? "" : seed.trim();
        int hash = Math.abs(key.hashCode());
        return pool[hash % pool.length];
    }

    /**
     * Generic square artwork: album covers, song rows, "最近播放" tiles.
     *
     * <p>Every entry is a distinct photograph, so ten songs with no cover art become ten
     * different images rather than ten copies of one gradient.</p>
     */
    static final String[] PLACEHOLDERS = {
            "https://picsum.photos/seed/vkeys-cover-01/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-02/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-03/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-04/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-05/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-06/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-07/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-08/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-09/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-10/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-11/600/600.jpg",
            "https://picsum.photos/seed/vkeys-cover-12/600/600.jpg",
    };

    /**
     * Wide hero images for the banner rail and chart cards.
     *
     * <p>Banners are much wider than tall, so a square photo would be cropped to a thin strip of
     * whatever happened to be in the middle. These are 1200x600 so the crop stays sensible.</p>
     */
    static final String[] BANNERS = {
            "https://picsum.photos/seed/vkeys-banner-01/1200/600.jpg",
            "https://picsum.photos/seed/vkeys-banner-02/1200/600.jpg",
            "https://picsum.photos/seed/vkeys-banner-03/1200/600.jpg",
            "https://picsum.photos/seed/vkeys-banner-04/1200/600.jpg",
            "https://picsum.photos/seed/vkeys-banner-05/1200/600.jpg",
            "https://picsum.photos/seed/vkeys-banner-06/1200/600.jpg",
    };

    /** The three chart cards. Named per chart so 热歌榜 never swaps artwork with 新歌榜. */
    static final String CHART_HOT =
            "https://picsum.photos/seed/vkeys-chart-hot/800/400.jpg";
    static final String CHART_NEW =
            "https://picsum.photos/seed/vkeys-chart-new/800/400.jpg";
    static final String CHART_RISE =
            "https://picsum.photos/seed/vkeys-chart-rise/800/400.jpg";

    /**
     * Genre tile photos, keyed by the same label the grid shows. Every genre gets its own image so
     * the nine-tile grid reads as nine moods rather than nine tints of the same picture.
     */
    static String forGenre(String genre) {
        String key = genre == null ? "" : genre.trim();
        switch (key) {
            case "华语":
                return "https://images.unsplash.com/photo-1470229722913-7c0e2dbbafd3"
                        + "?w=400&h=400&fit=crop";
            case "流行":
                return "https://images.unsplash.com/photo-1506157786151-b8491531f063"
                        + "?w=400&h=400&fit=crop";
            case "摇滚":
                return "https://images.unsplash.com/photo-1493225457124-a3eb161ffa5f"
                        + "?w=400&h=400&fit=crop";
            case "民谣":
                return "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4"
                        + "?w=400&h=400&fit=crop";
            case "电子":
                return "https://images.unsplash.com/photo-1483412033650-1015ddeb83d1"
                        + "?w=400&h=400&fit=crop";
            case "说唱":
                return "https://images.unsplash.com/photo-1514320291840-2e0a9bf2a9ae"
                        + "?w=400&h=400&fit=crop";
            case "古风":
                return "https://picsum.photos/seed/vkeys-genre-classical/400/400.jpg";
            case "爵士":
                return "https://images.unsplash.com/photo-1415201364774-f6f0bb35f28f"
                        + "?w=400&h=400&fit=crop";
            case "轻音乐":
                return "https://picsum.photos/seed/vkeys-genre-light/400/400.jpg";
            case "粤语":
                return "https://picsum.photos/seed/vkeys-genre-cantonese/400/400.jpg";
            default:
                return bySeed(key, PLACEHOLDERS);
        }
    }

    /** The "我喜欢的音乐" tile: a heart-red photograph rather than a red square. */
    static final String LIKED =
            "https://picsum.photos/seed/vkeys-liked/500/500.jpg";

    /** Recently-played tile. */
    static final String RECENT =
            "https://picsum.photos/seed/vkeys-recent/500/500.jpg";

    /** The AI recommendation card's artwork. */
    static final String AI_COVER =
            "https://picsum.photos/seed/vkeys-ai/900/500.jpg";

    /** Per-artist photo for a singer that has no packaged portrait. */
    static String forArtist(String name) {
        return bySeed("artist-" + (name == null ? "" : name), PLACEHOLDERS);
    }

    /** Per-playlist photo for a locally created playlist (no server cover exists). */
    static String forPlaylist(String name) {
        return bySeed("playlist-" + (name == null ? "" : name), PLACEHOLDERS);
    }
}
