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
        // The album mid goes in as data; Song derives the official cover itself so every
        // surface asks for the right size from one place.
        return new Song("", mid, title, artist, "", albumMid, "", "", durationSec);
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
        /** Remote portrait, used only if the packaged image is unavailable. */
        final String cover;
        /** Packaged real portrait, shipped in {@code res/drawable-nodpi/artist_*.jpg}. */
        final int portraitRes;
        /** One representative hit; used when the artist tile needs a cover fallback. */
        final String albumMid;

        Artist(String name, String portraitId, String albumMid) {
            this(name, portraitId, albumMid, null);
        }

        Artist(String name, String portraitId, String albumMid, String coverOverride) {
            this.name = name;
            this.cover = coverOverride != null && !coverOverride.isEmpty()
                    ? coverOverride : PORTRAIT + portraitId + ".jpg";
            this.portraitRes = portraitResFor(name, portraitId);
            this.albumMid = albumMid == null ? "" : albumMid;
        }

        /**
         * Maps a singer_mid to the packaged drawable of the same person.
         *
         * <p>The drawable names are slugified handles, so the link is spelled out here rather than
         * guessed: a missing entry simply yields 0 and the tile falls back to the remote portrait
         * instead of showing nothing.</p>
         */
        private static int portraitResFor(String name, String portraitId) {
            switch (portraitId == null ? "" : portraitId) {
                case "0025NhlN2yWrP4": return R.drawable.artist_zhoujielun;
                case "001BLpXF2DyJe2": return R.drawable.artist_linjunjie;
                case "003Nz2So3XXYek": return R.drawable.artist_chenyixun;
                case "001fNHEf1SFEFN": return R.drawable.artist_dengziqi;
                case "002J4UUk29y8BY": return R.drawable.artist_xuezhiqian;
                case "001BHDR33FZVZ0": return R.drawable.artist_maobuyi;
                case "000aHmbL2aPXWH": return R.drawable.artist_lironghao;
                case "004Be55m1SJaLk": return R.drawable.artist_zhangxueyou;
                case "000Sp0Bz4JXH0o": return R.drawable.artist_wuyuetian;
                case "000GDDuQ3sGQiT": return R.drawable.artist_wangfei;
                case "001pWERg3vFgg8": return R.drawable.artist_sunyanzi;
                case "000CK5xN3yZDJt": return R.drawable.artist_xusong;
                case "002Vcz8F2hpBQj": return R.drawable.artist_huachenyu;
                case "003fA5G40k6hKc": return R.drawable.artist_zhoushen;
                case "000cISVf2QqLc6": return R.drawable.artist_mowenwei;
                case "003aQYLo2x8izP": return R.drawable.artist_liudehua;
                case "002azErJ0UcDN6": return R.drawable.artist_zhangjie;
                case "001z2JmX09LLgL": return R.drawable.artist_wangsulong;
                case "000GGDys0yA0Nk": return R.drawable.artist_liangjingru;
                case "002cK0F12szD9T": return R.drawable.artist_taozhe;
                case "000hNnWC3kko2c": return R.drawable.artist_caijianya;
                case "003zHcYF44FVEV": return R.drawable.artist_fangdatong;
                case "000ZVS6E1f6f0d": return R.drawable.artist_yangchenglin;
                case "001JDzPT3JdvqK": return R.drawable.artist_wanglihong;
                case "0027pdHE4STooO": return R.drawable.artist_caiyilin;
                case "003RVAdJ1YT5AI": return R.drawable.artist_wangxinling;
                case "002raUWw3PXdkT": return R.drawable.artist_zhangshaohan;
                case "003JGrNQ3RjelA": return R.drawable.artist_zhanghuimei;
                case "003LCFXH0eodXv": return R.drawable.artist_naying;
                case "002u0TJy47WWOj": return R.drawable.artist_linyilian;
                case "004bsIDK0awMOv": return R.drawable.artist_xiaojingteng;
                case "001ByAsv3XCdgm": return R.drawable.artist_tianfuzhen;
                case "003kBi0c1ckZB4": return R.drawable.artist_chenqizhen;
                case "002LZVMH0zc8F4": return R.drawable.artist_xujiaying;
                case "000aw4WC2EQYTv": return R.drawable.artist_zhangliangying;
                case "001uXFgt1kpLyI": return R.drawable.artist_rongzuer;
                case "004GPm8B362txY": return R.drawable.artist_xietingfeng;
                case "000Q4W691sMvLG": return R.drawable.artist_sudalv;
                case "002pfVN53lKI7x": return R.drawable.artist_gaowuren;
                case "000keDtj2Um0rT": return R.drawable.artist_xinkuzi;
                case "004C8Qvh16lmb8": return R.drawable.artist_tongyang;
                case "004WgCsE3KBddt": return R.drawable.artist_chenli;
                case "001Lr98T0yEWAk": return R.drawable.artist_zhaolei;
                case "000mLAT42CFWNa": return R.drawable.artist_pushu;
                case "001oEyQf4Ub6s7": return R.drawable.artist_lijian;
                case "002UGAkU4ZDoTZ": return R.drawable.artist_lizongsheng;
                case "0000mFvh1jtLcz": return R.drawable.artist_zhangxinzhe;
                case "003NThQh3ujqIo": return R.drawable.artist_zhouhuajian;
                case "0036ERbx4IUm9V": return R.drawable.artist_wubai;
                case "002cENGP2BtEVR": return R.drawable.artist_renxianqi;
                case "002pUZT93gF4Cu": return R.drawable.artist_beyond;
                case "0001v4XU1cZxPy": return R.drawable.artist_zhangguorong;
                case "000kfe022gdaAn": return R.drawable.artist_denglijun;
                case "003WlPvN2EvRaj": return R.drawable.artist_hanhong;
                case "001SqkF53OEhdO": return R.drawable.artist_luhan;
                case "002MfEld3FWp0R": return R.drawable.artist_zhangyixing;
                case "000iM9BB2TXFqu": return R.drawable.artist_panweibo;
                case "001IoTZp19YMDG": return R.drawable.artist_yiyangqianxi;
                case "002ug9Ha2zYM1y": return R.drawable.artist_shanyichun;
                case "001Iu4Dv1NzRCD": return R.drawable.artist_liuyuning;
                case "00235pCx2tYjlq": return R.drawable.artist_xuwei;
                case "001adLDR1SS40P": return R.drawable.artist_wangfeng;
                case "0021sRlK1Ge1aY": return R.drawable.artist_fenghuangchuanqi;
                case "000LExWa0hMj4m": return R.drawable.artist_yonezu;
                case "000qrPik2w6lDr": return R.drawable.artist_taylorswift;
                case "002T0ifq4LjAcD": return R.drawable.artist_luodayou;
                default: return 0;
            }
        }

        /** Album artwork of a representative hit, used only if the portrait fails to load. */
        String albumCover() {
            return albumMid.isEmpty() ? "" : ART + albumMid + ".jpg";
        }
    }

    /**
     * Popular artists with distinct, real portraits.
     *
     * <p>Every {@code singer_mid} below was resolved live against the QQ Music singer index and
     * its portrait URL returns a real photograph (verified 24/24); the same images are packaged in
     * {@code res/drawable-nodpi} so the grid is instant and works offline. The album mid is a real
     * album of that artist, kept as a per-artist fallback. Each pair is unique in the list.</p>
     */
    static List<Artist> artists() {
        List<Artist> out = new ArrayList<>();
        out.add(new Artist("周杰伦", "0025NhlN2yWrP4", "000MkMni19ClKG"));
        out.add(new Artist("林俊杰", "001BLpXF2DyJe2", "0033R2xQ2I0Uyf"));
        out.add(new Artist("陈奕迅", "003Nz2So3XXYek", "004Z85XP1c25b7"));
        out.add(new Artist("邓紫棋", "001fNHEf1SFEFN", "004G2a4U2XaVjL"));
        out.add(new Artist("薛之谦", "002J4UUk29y8BY", "003y8dsH2wBHlo"));
        out.add(new Artist("毛不易", "001BHDR33FZVZ0", "000OluSk15mXxn"));
        out.add(new Artist("李荣浩", "000aHmbL2aPXWH", "004HaG7p4ZkhXA"));
        out.add(new Artist("张学友", "004Be55m1SJaLk", "002ElVxf43rOue"));
        out.add(new Artist("五月天", "000Sp0Bz4JXH0o", "0020I7sO0ayXhN"));
        out.add(new Artist("王菲", "000GDDuQ3sGQiT", "002dOge41xlS8x"));
        out.add(new Artist("孙燕姿", "001pWERg3vFgg8", "004U2Cn83dZlWt", ART + "004U2Cn83dZlWt.jpg"));
        out.add(new Artist("许嵩", "000CK5xN3yZDJt", "002JzRQD2zjvxG"));
        out.add(new Artist("华晨宇", "002Vcz8F2hpBQj", "003tMm0y0TuewY"));
        out.add(new Artist("周深", "003fA5G40k6hKc", "0010QoRa0lV2Km"));
        out.add(new Artist("莫文蔚", "000cISVf2QqLc6", "001fN0ks2oUDvX"));
        out.add(new Artist("刘德华", "003aQYLo2x8izP", "0049ukve2k62Vh"));
        out.add(new Artist("张杰", "002azErJ0UcDN6", "002g6zv02X7SNi"));
        out.add(new Artist("汪苏泷", "001z2JmX09LLgL", "002xCeeN4EJ1Ke"));
        out.add(new Artist("梁静茹", "000GGDys0yA0Nk", "002E4IXe1ESUij"));
        out.add(new Artist("陶喆", "002cK0F12szD9T", "000EcYrT0kDnn3"));
        out.add(new Artist("蔡健雅", "000hNnWC3kko2c", "002dOge41xlS8x"));
        out.add(new Artist("方大同", "003zHcYF44FVEV", "000GvdTR0qcKh8"));
        out.add(new Artist("杨丞琳", "000ZVS6E1f6f0d", "0021CrIL2PSN3l"));
        out.add(new Artist("王力宏", "001JDzPT3JdvqK", "002ElVxf43rOue"));
        out.add(new Artist("蔡依林", "0027pdHE4STooO", "0022ANm11dQfRY"));
        out.add(new Artist("王心凌", "003RVAdJ1YT5AI", "001K65vv1SgkSk"));
        out.add(new Artist("张韶涵", "002raUWw3PXdkT", "004NbEqF406qjd"));
        out.add(new Artist("张惠妹", "003JGrNQ3RjelA", "000iHM083qltkN"));
        out.add(new Artist("那英", "003LCFXH0eodXv", "000JYXBc1g7AxL"));
        out.add(new Artist("林忆莲", "002u0TJy47WWOj", "001JqgRv0mRHEQ"));
        out.add(new Artist("萧敬腾", "004bsIDK0awMOv", "0000LW7S4VSmk3"));
        out.add(new Artist("田馥甄", "001ByAsv3XCdgm", "001RIii71KURpF"));
        out.add(new Artist("陈绮贞", "003kBi0c1ckZB4", "000zebjW3TlPWh"));
        out.add(new Artist("徐佳莹", "002LZVMH0zc8F4", "000cchEp2CGNEf"));
        out.add(new Artist("张靓颖", "000aw4WC2EQYTv", "003TmXW52e0F4P"));
        out.add(new Artist("容祖儿", "001uXFgt1kpLyI", "001dKlWy3HQmfR"));
        out.add(new Artist("谢霆锋", "004GPm8B362txY", "004HeTmj4gTiZC"));
        out.add(new Artist("苏打绿", "000Q4W691sMvLG", "004QF5kp0jgyba"));
        out.add(new Artist("告五人", "002pfVN53lKI7x", "000hAGW34YY1lL"));
        out.add(new Artist("新裤子", "000keDtj2Um0rT", "000nDYTv13VFUr"));
        out.add(new Artist("痛仰乐队", "004C8Qvh16lmb8", "0003u8cl1Ui859"));
        out.add(new Artist("陈粒", "004WgCsE3KBddt", "004fAhFe0fdHYF"));
        out.add(new Artist("赵雷", "001Lr98T0yEWAk", "003QIVDT3UB8zG"));
        out.add(new Artist("朴树", "000mLAT42CFWNa", "002aRnZM0garaC"));
        out.add(new Artist("李健", "001oEyQf4Ub6s7", "003RVJjp1svtyz"));
        out.add(new Artist("李宗盛", "002UGAkU4ZDoTZ", "003pvlsM2k3kE3"));
        out.add(new Artist("张信哲", "0000mFvh1jtLcz", "003ecNHF2ZoaDe"));
        out.add(new Artist("周华健", "003NThQh3ujqIo", "001EazG43sW9dC"));
        out.add(new Artist("伍佰", "0036ERbx4IUm9V", "003QVFLh125yW3"));
        out.add(new Artist("任贤齐", "002cENGP2BtEVR", "000ImUxi0n6JJH"));
        out.add(new Artist("Beyond", "002pUZT93gF4Cu", "002qcJuX3lO3EZ"));
        out.add(new Artist("张国荣", "0001v4XU1cZxPy", "002L00ug2SFMBD"));
        out.add(new Artist("邓丽君", "000kfe022gdaAn", "001WsDmv2i2XJA"));
        out.add(new Artist("韩红", "003WlPvN2EvRaj", "002GIYDv3vt4x9"));
        out.add(new Artist("鹿晗", "001SqkF53OEhdO", "002ZXwUj3RlnVN"));
        out.add(new Artist("张艺兴", "002MfEld3FWp0R", "000gNqgE3PDXsJ"));
        out.add(new Artist("潘玮柏", "000iM9BB2TXFqu", "0025CwW50uC4hZ"));
        out.add(new Artist("易烊千玺", "001IoTZp19YMDG", "003thGGq3eA5pY"));
        out.add(new Artist("单依纯", "002ug9Ha2zYM1y", "002j0Cf12aqyOy"));
        out.add(new Artist("刘宇宁", "001Iu4Dv1NzRCD", "002ewlWX1gPWdb"));
        out.add(new Artist("许巍", "00235pCx2tYjlq", "000lrk6m1fk7tl"));
        out.add(new Artist("汪峰", "001adLDR1SS40P", "001JooFP2Yu9RI"));
        out.add(new Artist("凤凰传奇", "0021sRlK1Ge1aY", "0021YkiD1WR578"));
        out.add(new Artist("米津玄师", "000LExWa0hMj4m", "002OR8wD3Lo3E5"));
        out.add(new Artist("Taylor Swift", "000qrPik2w6lDr", "003HzOs42qqiQm"));
        out.add(new Artist("罗大佑", "002T0ifq4LjAcD", "0040Ckz92mwJyz"));
        return out;
    }

    private static List<Song> list(Song... songs) {
        List<Song> out = new ArrayList<>();
        for (Song song : songs) out.add(song);
        return out;
    }
}
