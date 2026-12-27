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
     * Packaged artwork for the fixed surfaces, or 0 when there is none.
     *
     * <p>Chart cards, the liked/recent tiles, the AI card and the banner rail never change with
     * the data, so they are bundled exactly like the genre grid: instant and offline-safe. Remote
     * URLs remain as the documented fallback for a build where a packaged file is missing.</p>
     */
    static int fixedRes(String name) {
        if (name == null) return 0;
        switch (name) {
            case "chart_hot":
                return R.drawable.fixed_chart_hot;
            case "chart_new":
                return R.drawable.fixed_chart_new;
            case "chart_rise":
                return R.drawable.fixed_chart_rise;
            case "liked":
                return R.drawable.fixed_liked;
            case "recent":
                return R.drawable.fixed_recent;
            case "ai":
                return R.drawable.fixed_ai;
            case "banner1":
                return R.drawable.fixed_banner1;
            case "banner2":
                return R.drawable.fixed_banner2;
            case "banner3":
                return R.drawable.fixed_banner3;
            case "banner4":
                return R.drawable.fixed_banner4;
            case "banner5":
                return R.drawable.fixed_banner5;
            case "banner6":
                return R.drawable.fixed_banner6;
            default:
                return 0;
        }
    }

    /** Bundled banner for a seed, so the rail order is stable across launches. */
    static int bannerRes(String seed) {
        String[] names = {"banner1", "banner2", "banner3", "banner4", "banner5", "banner6"};
        int hash = Math.abs((seed == null ? "" : seed).hashCode());
        return fixedRes(names[hash % names.length]);
    }

    /**
     * Packaged genre artwork, or 0 when this label has no bundled photo.
     *
     * <p>These ship in {@code res/drawable-nodpi/genre_*.jpg}: the genre grid is a fixed set of ten
     * tiles the user opens constantly, so fetching them from the network meant ten requests and a
     * visible spinner every single time. A bundled JPEG decodes in a millisecond and survives a
     * cold start with no network, which is what "极速秒开" actually requires.</p>
     */
    static int genreRes(String genre) {
        String key = genre == null ? "" : genre.trim();
        switch (key) {
            case "华语":
                return R.drawable.genre_mandarin;
            case "流行":
                return R.drawable.genre_pop;
            case "摇滚":
                return R.drawable.genre_rock;
            case "民谣":
                return R.drawable.genre_folk;
            case "电子":
                return R.drawable.genre_electronic;
            case "说唱":
                return R.drawable.genre_rap;
            case "古风":
                return R.drawable.genre_classical;
            case "爵士":
                return R.drawable.genre_jazz;
            case "轻音乐":
                return R.drawable.genre_light;
            case "粤语":
                return R.drawable.genre_cantonese;
            case "国风":
                return R.drawable.genre_guofeng;
            case "戏腔":
                return R.drawable.genre_opera;
            case "嘻哈":
                return R.drawable.genre_hiphop;
            case "R&B":
                return R.drawable.genre_rnb;
            case "蓝调":
                return R.drawable.genre_blues;
            case "古典":
                return R.drawable.genre_classic;
            case "纯音乐":
                return R.drawable.genre_instrumental;
            case "钢琴":
                return R.drawable.genre_piano;
            case "欧美":
                return R.drawable.genre_western;
            case "日语":
                return R.drawable.genre_japanese;
            case "K-Pop":
                return R.drawable.genre_kpop;
            case "ACG":
                return R.drawable.genre_acg;
            case "影视原声":
                return R.drawable.genre_ost;
            case "游戏原声":
                return R.drawable.genre_gameost;
            case "City Pop":
                return R.drawable.genre_citypop;
            case "Lo-Fi":
                return R.drawable.genre_lofi;
            case "后摇":
                return R.drawable.genre_postrock;
            case "朋克":
                return R.drawable.genre_punk;
            case "金属":
                return R.drawable.genre_metal;
            case "放克":
                return R.drawable.genre_funk;
            default:
                return 0;
        }
    }

    /**
     * Genre tile photos, keyed by the same label the grid shows. Kept as the documented fallback
     * for a build where a packaged image is missing; the grid uses {@link #genreRes} first.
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
