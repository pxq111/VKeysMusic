package com.vkeys.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The community endpoints that were measured to actually work, so the user never has to type a
 * URL by hand.
 *
 * <p>Every entry here was probed from this machine on 2026-11-29 (title+artist search, then the
 * link step, then a ranged GET of the link to confirm it streams {@code audio/mpeg}). Entries in
 * {@link #KNOWN_DEAD} were probed the same way and failed; they are listed so the settings page can
 * say <em>why</em> an address the user saw somewhere else is not offered, instead of silently
 * omitting it.</p>
 *
 * <h3>What "works" was allowed to mean</h3>
 *
 * <p>Only endpoints that can turn a <em>searched</em> song into a playable link. A few of the
 * listed services answer 200 and even return rich data, but cannot do that: Open Opus and
 * ListenBrainz are metadata services (no audio at all), AcousticBrainz is a discontinued dataset
 * that resets the connection. Advertising them as a music source would produce a source that
 * never plays anything.</p>
 */
public final class ApiPresets {

    /** Which request vocabulary an endpoint speaks; drives {@link CustomApiSource}'s dialogs. */
    public enum Dialect {
        /** GDStudio / 音乐台: {@code types=search&name=} then {@code types=url&id=}. */
        GDStudio,
        /** apizero-style: {@code action=search&keyword=} then {@code action=music_url&music_id=}. */
        Action,
        /** Meting: {@code server=&type=search&id=} then {@code server=&type=url&id=}. */
        Meting
    }

    /**
     * How a result can be obtained, which decides how many round trips a race may spend on it.
     *
     * <ul>
     *   <li>{@link #LINK} — search returns the playable URL itself. One call.</li>
     *   <li>{@link #SEARCH_THEN_LINK} — search returns ids, a second call mints the URL. Two calls.</li>
     *   <li>{@link #RANDOM_LINK} — no search at all; each call is a lottery for one random track,
     *       so it is never a race source and only ever feeds the "试试运气" button.</li>
     * </ul>
     */
    public enum Mode {
        LINK, SEARCH_THEN_LINK, RANDOM_LINK
    }

    /** One selectable preset. */
    public static final class Preset {
        public final String id;
        public final String name;
        public final String baseUrl;
        public final Dialect dialect;
        public final Mode mode;
        /** Short, honest one-liner shown under the name in the dropdown. */
        public final String summary;

        Preset(String id, String name, String baseUrl, Dialect dialect, Mode mode,
               String summary) {
            this.id = id;
            this.name = name;
            this.baseUrl = baseUrl;
            this.dialect = dialect;
            this.mode = mode;
            this.summary = summary;
        }

        public boolean isSearchable() {
            return mode != Mode.RANDOM_LINK;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private ApiPresets() {
    }

    /** Measured 2026-11-29: search 200 with hits, url step 200 with a link that streams mp3. */
    public static final List<Preset> ALL;

    static {
        List<Preset> list = new ArrayList<>();
        list.add(new Preset("gdstudio", "GD音乐台 · 网易云",
                "https://music-api.gdstudio.xyz/api.php", Dialect.GDStudio,
                Mode.SEARCH_THEN_LINK, "实测可用 · 搜索+直链 · 偶发 503 会自动重试"));
        list.add(new Preset("gdstudio_joox", "GD音乐台 · JOOX 港台",
                "https://music-api.gdstudio.xyz/api.php", Dialect.GDStudio, Mode.SEARCH_THEN_LINK,
                "实测可用 · 同一主机换港台曲库 · 与上面互补"));
        ALL = Collections.unmodifiableList(list);
    }

    /**
     * Endpoints that were probed and failed, with the measured reason. Shown in the dialog so a
     * user who saw one of these advertised elsewhere knows it is not this app's fault.
     */
    public static final String KNOWN_DEAD =
            "本轮实测挂掉 / 不可用（所以没放进下拉）：\n"
            + "• TuneHub api.tunefree.fun — 子域 DNS 无解析，/api/ 404（只有官网）\n"
            + "• wp_MusicApi iecoxe.top — 域名不解析\n"
            + "• Meting 2333332.xyz — 连上但 12~21s 无响应，超时\n"
            + "• 酷我听书 a.shengyue.xyz — 域名不解析\n"
            + "• apizero.cn/api — 404；站上只有付费网关 v1.apizero.cn（需 token）\n"
            + "• Open Opus / ListenBrainz — 200 有数据，但只是元数据服务，没有播放直链\n"
            + "• AcousticBrainz — 服务已停，连接被重置";

    /** Preset by id, or null. */
    public static Preset byId(String id) {
        if (id == null) return null;
        for (Preset preset : ALL) {
            if (preset.id.equals(id)) return preset;
        }
        return null;
    }

    /** The subset that may join the playback race: searchable, and with a usable base URL. */
    public static List<Preset> searchable() {
        List<Preset> list = new ArrayList<>();
        for (Preset preset : ALL) {
            if (preset.isSearchable() && !preset.baseUrl.isEmpty()) list.add(preset);
        }
        return list;
    }
}
