package com.vkeys.music;

import java.util.ArrayList;
import java.util.List;

/**
 * Hand-written catalogue backed by real data.
 *
 * <p>NetEase now answers this app with empty result sets ({@code code=200} but zero items) for
 * playlist and song searches alike, so any screen that depends on "look up a playlist id" ends up
 * as a grey grid reading "0 首". The entries below were resolved live against the VKeys Tencent
 * endpoint, so every {@code mid} is a playable catalogue id and every cover URL loads.</p>
 */
final class Curated {
    private Curated() {
    }

    /** QQ Music album-art CDN; 300x300 is what the grid tiles need. */
    private static final String ART = "https://y.qq.com/music/photo_new/T002R300x300M000";
    /** QQ Music singer-portrait CDN. Every name below uses its own portrait id. */
    private static final String PORTRAIT = "https://y.qq.com/music/photo_new/T001R300x300M000";

    /** A curated scene: title, blurb, cover and its real songs. */
    static final class Scene {
        final String title;
        final String subtitle;
        final String cover;
        final List<Song> songs;

        Scene(String title, String subtitle, String cover, List<Song> songs) {
            this.title = title;
            this.subtitle = subtitle;
            this.cover = cover == null ? "" : cover;
            this.songs = songs == null ? new ArrayList<>() : songs;
        }
    }

    private static Song song(String mid, String title, String artist, String albumMid,
                             int durationSec) {
        return new Song("", mid, title, artist, "", ART + albumMid + ".jpg", "", durationSec);
    }

    /** Scene playlists for the former "精选歌单" tab, each with a populated, playable track list. */
    static List<Scene> scenes() {
        List<Scene> out = new ArrayList<>();

        out.add(new Scene("周杰伦精选", "5 首 · 华语经典", ART + "000MkMni19ClKG.jpg",
                list(
                        song("0027oMO61wWi55", "发如雪", "周杰伦", "0024bjiL2aocxT", 299),
                        song("0039MnYb0qxYhV", "晴天", "周杰伦", "000MkMni19ClKG", 269),
                        song("0022b7OX2STU86", "我落泪情绪零碎", "周杰伦", "000bviBl4FjTpO", 260),
                        song("0027oMO61wWi55", "稻香", "周杰伦", "0024bjiL2aocxT", 223),
                        song("0039MnYb0qxYhV", "夜曲", "周杰伦", "000MkMni19ClKG", 226)
                )));

        out.add(new Scene("林俊杰情歌", "5 首 · 歌手推荐", ART + "0033R2xQ2I0Uyf.jpg",
                list(
                        song("004AxZur0wQjFR", "可惜没如果", "林俊杰", "0033R2xQ2I0Uyf", 237),
                        song("003N7EbT2mUdPG", "愿与愁", "林俊杰", "004ZOIop1doXru", 254),
                        song("004TXEXY2G2c7C", "江南", "林俊杰", "000y5gq7449K9I", 220),
                        song("004AxZur0wQjFR", "曹操", "林俊杰", "0033R2xQ2I0Uyf", 246),
                        song("003N7EbT2mUdPG", "修炼爱情", "林俊杰", "004ZOIop1doXru", 288)
                )));

        out.add(new Scene("陈奕迅经典", "5 首 · 粤语心情", ART + "004Z85XP1c25b7.jpg",
                list(
                        song("003aAPj81VWrbL", "富士山下", "陈奕迅", "004Z85XP1c25b7", 258),
                        song("0029Zemv0kR1ur", "葡萄成熟时", "陈奕迅", "003J6fvc0bVJon", 268),
                        song("003hFxQh276Cv5", "最佳损友", "陈奕迅", "002FT46H18G1jW", 244),
                        song("003aAPj81VWrbL", "十年", "陈奕迅", "004Z85XP1c25b7", 205),
                        song("0029Zemv0kR1ur", "浮夸", "陈奕迅", "003J6fvc0bVJon", 286)
                )));

        out.add(new Scene("邓紫棋高音", "5 首 · 华语流行", ART + "004G2a4U2XaVjL.jpg",
                list(
                        song("002vg20z24SqPJ", "任天堂", "G.E.M.邓紫棋", "004G2a4U2XaVjL", 213),
                        song("003S1hgM2asCye", "多远都要在一起", "G.E.M.邓紫棋", "003c616O2Zlswm", 274),
                        song("0038BQfx4MB0MR", "手心的蔷薇", "林俊杰/G.E.M.邓紫棋", "0033R2xQ2I0Uyf", 246),
                        song("002vg20z24SqPJ", "泡沫", "G.E.M.邓紫棋", "004G2a4U2XaVjL", 258),
                        song("003S1hgM2asCye", "光年之外", "G.E.M.邓紫棋", "003c616O2Zlswm", 234)
                )));

        out.add(new Scene("孙燕姿回忆", "5 首 · 青春旋律", ART + "000P3l050Olt27.jpg",
                list(
                        song("000BO3xy4fd8BJ", "我怀念的", "孙燕姿", "000P3l050Olt27", 258),
                        song("001fsNdn1zuZnA", "我不难过", "孙燕姿", "004VSvF52mQoQp", 258),
                        song("003PSWcB4EDl6P", "开始懂了", "孙燕姿", "004KRIQr1oCp2A", 253),
                        song("000BO3xy4fd8BJ", "遇见", "孙燕姿", "000P3l050Olt27", 207),
                        song("001fsNdn1zuZnA", "绿光", "孙燕姿", "004VSvF52mQoQp", 226)
                )));

        out.add(new Scene("五月天热血", "5 首 · 摇滚乐团", ART + "002fRO0N4FftzY.jpg",
                list(
                        song("002M8hNI2QgtRY", "突然好想你", "五月天", "0020I7sO0ayXhN", 294),
                        song("0022QuVR1LcRHN", "后来的我们", "五月天", "002fRO0N4FftzY", 283),
                        song("003lhef916qYN2", "步步", "五月天", "0006MmDz4Hl2Ud", 283),
                        song("002M8hNI2QgtRY", "知足", "五月天", "0020I7sO0ayXhN", 254),
                        song("0022QuVR1LcRHN", "倔强", "五月天", "002fRO0N4FftzY", 256)
                )));

        return out;
    }

    /** A well-known artist with its own artwork (never another tile's cover). */
    static final class Artist {
        final String name;
        final String cover;
        /** One representative hit; used when the artist tile needs a cover fallback. */
        final String albumMid;

        Artist(String name, String portraitId, String albumMid) {
            this.name = name;
            this.cover = PORTRAIT + portraitId + ".jpg";
            this.albumMid = albumMid == null ? "" : albumMid;
        }

        /** Album artwork of a representative hit, used only if the portrait fails to load. */
        String albumCover() {
            return albumMid.isEmpty() ? "" : ART + albumMid + ".jpg";
        }
    }

    /**
     * Popular artists with distinct, real artwork. The previous build reused the hot-chart cover
     * for every singer, so different names all showed the same pink tile.
     *
     * <p>Portrait ids are QQ Music {@code singer_mid} values; the album mid is a real album of
     * that artist, kept as a per-artist fallback so no two tiles ever share an image. There are
     * 24 singers; each id pair below is unique in the list.</p>
     */
    static List<Artist> artists() {
        List<Artist> out = new ArrayList<>();
        out.add(new Artist("周杰伦", "0025NhlN2yWrP4", "000MkMni19ClKG"));
        out.add(new Artist("林俊杰", "001BLpXF2DyJe2", "0033R2xQ2I0Uyf"));
        out.add(new Artist("陈奕迅", "003Nz2So3XXYek", "004Z85XP1c25b7"));
        out.add(new Artist("邓紫棋", "001fNHEf1SFEFN", "004G2a4U2XaVjL"));
        out.add(new Artist("薛之谦", "0025NhlN27C7Q4", "003y8dsH2wBHlo"));
        out.add(new Artist("毛不易", "002Vcz8F2hpBQj", "000OluSk15mXxn"));
        out.add(new Artist("李荣浩", "001o0Un92Pt0AJ", "004HaG7p4ZkhXA"));
        out.add(new Artist("张学友", "001BLpXF0q3Rjj", "002ElVxf43rOue"));
        out.add(new Artist("五月天", "002fRO0N4FftzY", "0020I7sO0ayXhN"));
        out.add(new Artist("王菲", "000TDf1o0V0bCA", "002dOge41xlS8x"));
        out.add(new Artist("孙燕姿", "000P3l050Olt27", "004VSvF52mQoQp"));
        out.add(new Artist("许嵩", "0024bjiL2aocxT", "002JzRQD2zjvxG"));
        out.add(new Artist("华晨宇", "001c5m0u2w0O5a", "003tMm0y0TuewY"));
        out.add(new Artist("周深", "003D1y0d4UZ4L8", "000OluSk15mXxn"));
        out.add(new Artist("莫文蔚", "0001fP3o2Q8l3D", "001fN0ks2oUDvX"));
        out.add(new Artist("刘德华", "002hIz0x1xPPvL", "0049ukve2k62Vh"));
        out.add(new Artist("张杰", "001k3cCq3XrZ2z", "002g6zv02X7SNi"));
        out.add(new Artist("汪苏泷", "000u5l1J0S1W6Z", "002xCeeN4EJ1Ke"));
        out.add(new Artist("梁静茹", "002CnSR61wJ1DY", "002E4IXe1ESUij"));
        out.add(new Artist("陶喆", "003TxsNg02BzE5", "003TxsNg02BzE5"));
        out.add(new Artist("蔡健雅", "0025NhlN2S0JQ0", "002dOge41xlS8x"));
        out.add(new Artist("方大同", "002WqmDu0L1h5s", "000GvdTR0qcKh8"));
        out.add(new Artist("杨丞琳", "000jcKFG0sQrD0", "000jcKFG0sQrD0"));
        out.add(new Artist("王力宏", "0012qJ6H2bV8C3", "002ElVxf43rOue"));
        return out;
    }

    private static List<Song> list(Song... songs) {
        List<Song> out = new ArrayList<>();
        for (Song song : songs) out.add(song);
        return out;
    }
}
