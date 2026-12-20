package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * The executable source pool, ordered by product priority.
 *
 * <p>Every source in the pool is duration-strict: the router compares the real media duration
 * reported by {@code MediaPlayer} with the original track duration and rejects the source when
 * the difference exceeds the tolerance. Sources that match by name across platforms
 * (GDStudio/Meting) additionally rank their candidates by reported duration first.</p>
 *
 * <p>The custom JS plugin is stored for future extension only; it is not executed.</p>
 */
public class SourceRepository {
    private static final String PREFS = "sources";
    private static final String KEY_JS = "js_plugin";
    private static final String KEY_DISABLED = "disabled_sources";
    private final Context context;

    public SourceRepository(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * Full ordered pool, ignoring user toggles. Every source is duration-strict.
     *
     * <p>Order: Kuwo (primary) -> GDStudio -> Kugou -> Meting -> 短视频/MV -> Bilibili ->
     * VKeys (trial fallback).</p>
     *
     * <p>Kuwo leads since 3.3.0. Its own DES-signed gateway ({@link KuwoParser}) hands back a
     * direct m4a link with no aggregator in between, which is the most stable path available now
     * that the NetEase relays are throttled. Everything behind it keeps its previous relative
     * order, so a Kuwo failure just walks on to the next source.</p>
     *
     * <p>Bilibili stays in the pool as the second-to-last resort even though its stream CDN
     * currently answers HTTP 403 from this network: the pipeline (search, duration prefilter,
     * WBI-signed playurl) is correct, so it starts working again on its own once the block is
     * lifted. It can never waste the whole budget because every attempt is capped.</p>
     */
    public List<MusicSource> allSources() {
        List<MusicSource> sources = new ArrayList<>();
        // Primary: Kuwo's own encrypted gateway, direct m4a links.
        sources.add(new KuwoParserSource());
        // Extra: Kuwo's car-headunit low-privilege channel (user=0). In parallel with the
        // encrypted gateway above: it is the one that actually serves real audio for VIP tracks
        // (the watch source only hands back an 11-second placeholder). Both are duration-strict,
        // so a wrong/placeholder answer simply loses the race instead of playing a bad version.
        sources.add(new KuwoFreeSource());
        // User-supplied endpoints, when configured. They race alongside the built-ins rather than
        // replacing any of them: a dead custom API must never cost the user a song, and a working
        // one simply answers first. Each switched-on preset is its own source, so a slow or dead
        // one is skipped by the race instead of delaying the one that works.
        for (String presetId : CustomApiSource.storedPresetIds(context)) {
            ApiPresets.Preset preset = ApiPresets.byId(presetId);
            // Random-draw endpoints cannot match a requested song, so they never join the pool.
            if (preset != null && preset.isSearchable() && !preset.baseUrl.isEmpty()) {
                sources.add(new CustomApiSource(preset));
            }
        }
        String custom = CustomApiSource.storedBaseUrl(context);
        if (!custom.isEmpty()) {
            sources.add(new CustomApiSource(custom,
                    CustomApiSource.storedPresetDialect(context)));
        }
        // Video platform, promoted above the aggregators.
        //
        // Bilibili is the only source here that carries uploads the catalogue simply does not have
        // (live takes, foreign b-sides, covers), and its search now ranks by real engagement. It
        // used to sit second-to-last, which meant a song with no Kugou link fell through three
        // faster sources first and often ended in failure; the product call is that "has the song"
        // beats "answers quickly with the wrong version". Its own 6-second duration tolerance and
        // the heat-search preferred-bvid path keep it from hijacking songs the catalogue knows.
        sources.add(new BilibiliMusicSource(context));
        // Cross-platform NetEase single-track match; first fallback from 3.3.0 on.
        sources.add(new GdStudioMatchSource());
        // Kugou: broadest catalogue. Its search is unsigned and fast; the link step falls
        // through to Meting, so it costs at most one short timeout when unavailable.
        sources.add(new KugouMusicSource());
        // Fastest and broadest direct links: NetEase/Kugou/Kuwo through public Meting nodes.
        sources.add(new MetingSource(context));
        // Short-video / MV class, 2-second rule enforced before any URL is returned.
        sources.add(new ShortVideoMusicSource(context));
        // Exact QQ mid; may only yield a trial clip for paid tracks.
        sources.add(new VKeysMusicSource());
        // 栖弦 Dev1.1.2 蛊（橘子版）：洛雪社区音源的 Java 适配，走迟言接口换 QQ 真实直链。
        // 只在竞速中参与，失效时由其他音源接管，不影响已有播放路径。
        sources.add(new QixianSource());
        // 明明音乐：资源嗅探其网页前端得到的接口（mm_pass Cookie + /api/music/url），
        // 栖弦脚本里那个老接口已 NEED_PASS，这个是目前能用的替代。
        sources.add(new LzmMusicSource());
        return sources;
    }

    /** Kept for API compatibility: Bilibili is part of {@link #allSources()} again. */
    public MusicSource bilibiliSource() {
        return new BilibiliMusicSource(context);
    }

    /** Ordered pool honouring the user's per-source toggles. */
    public List<MusicSource> playbackSources() {
        List<MusicSource> sources = new ArrayList<>();
        String disabled = prefs().getString(KEY_DISABLED, "");
        for (MusicSource source : allSources()) {
            if (!disabled.isEmpty() && ("," + disabled + ",").contains("," + source.id + ",")) {
                continue;
            }
            sources.add(source);
        }
        return sources;
    }

    /**
     * Pool for one song.
     *
     * <p>A song carrying a heat-search winner leads with Bilibili. The resolver only records such a
     * winner after deciding that the catalogue's answer was missing or clearly the wrong version,
     * so letting 酷我 answer first would simply replay the problem the fallback just solved.</p>
     */
    public List<MusicSource> playbackSources(Song song) {
        List<MusicSource> sources = playbackSources();
        boolean biliSong = song != null && (song.mid.startsWith("bili:")
                || BilibiliMusicSource.hasPreferred(song));
        if (!biliSong) return sources;
        MusicSource bili = null;
        for (MusicSource source : sources) {
            if (source instanceof BilibiliMusicSource) {
                bili = source;
                break;
            }
        }
        if (bili != null) {
            sources.remove(bili);
            sources.add(0, bili);
        }
        return sources;
    }

    public boolean isEnabled(String id) {
        String disabled = prefs().getString(KEY_DISABLED, "");
        return disabled.isEmpty() || !("," + disabled + ",").contains("," + id + ",");
    }

    public void setEnabled(String id, boolean enabled) {
        String disabled = prefs().getString(KEY_DISABLED, "");
        List<String> ids = new ArrayList<>();
        for (String piece : disabled.split(",")) {
            String value = piece.trim();
            if (!value.isEmpty() && !value.equals(id)) ids.add(value);
        }
        if (!enabled) ids.add(id);
        prefs().edit().putString(KEY_DISABLED, String.join(",", ids)).commit();
    }

    public String customJsPlugin() {
        return prefs().getString(KEY_JS, "");
    }

    public void saveCustomJsPlugin(String value) {
        prefs().edit().putString(KEY_JS, value == null ? "" : value.trim()).commit();
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
