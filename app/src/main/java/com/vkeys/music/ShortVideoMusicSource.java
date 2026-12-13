package com.vkeys.music;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * MV (short-video style) source through NetEase's public MV endpoints.
 *
 * <p>These are the cheap way to reach the "short video platform" class of content without any
 * signature: {@code xhd3s_ys1} style Douyin/Kuaishou web APIs demand {@code a_bogus} /
 * {@code __NS_sig3} signatures and a login cookie, and both answer 2483 / result=2 without them.
 * NetEase MVs, by contrast, are served with no cookie at all and expose their real duration.</p>
 *
 * <p><b>Every candidate must pass the 2-second rule before a URL is ever returned.</b> The MV
 * duration is compared twice: against the original track here, and again against the real media
 * duration in the router. MVs are frequently 30-60s cuts or 3-minute clips, so mismatches are
 * expected and are silently dropped rather than played out of sync with the lyrics.</p>
 */
public class ShortVideoMusicSource extends MusicSource {
    private static final String TAG = "VKeysMV";
    private static final String SEARCH = "https://music.163.com/api/cloudsearch/pc";
    private static final String DETAIL = "https://music.163.com/api/mv/detail";
    private static final String REFERER = "https://music.163.com/";
    private static final int MAX_CANDIDATES = 2;
    /** The last-resort pass probes one link anyway, so a single candidate is enough. */
    private static final int FALLBACK_CANDIDATES = 1;
    /** Marker returned as the primary link so the fallback pass knows not to probe it. */
    private static final String PENDING_FALLBACK = "mv:fallback";

    private final android.content.Context context;
    /** MV id actually served most recently, so a wrong-version report can ban that exact upload. */
    private volatile String servedMvId = "";

    /** The MV whose stream this source most recently handed to the player. */
    String lastServedMvId() {
        return servedMvId;
    }

    public ShortVideoMusicSource() {
        this(null);
    }

    public ShortVideoMusicSource(android.content.Context context) {
        super("mv", "短视频/MV 音源", "网易云 MV 曲库，2 秒时长强校验（短视频剪辑版一律丢弃）",
                false, false);
        this.context = context == null ? null : context.getApplicationContext();
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "短视频/MV 音源";
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("无时长匹配的 MV");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song.durationSec <= 0) throw new IOException("缺少原曲时长，跳过 MV");
        String keyword = SongMatch.searchKeyword(song.title, song.artist);
        String url = SEARCH + "?s=" + Http.encode(keyword) + "&type=1004&limit=20&offset=0";
        String cookie = context == null ? "" : CookieStore.cookie(context, CookieStore.NETEASE);
        JSONObject root = new JSONObject(Http.getJson(url, REFERER, cookie, 1600, 2400));
        JSONObject result = root.optJSONObject("result");
        JSONArray mvs = result == null ? null : result.optJSONArray("mvs");
        if (mvs == null || mvs.length() == 0) throw new IOException("MV 搜索无结果");

        int expectedMs = song.durationSec * 1000;
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < mvs.length(); i++) {
            JSONObject mv = mvs.optJSONObject(i);
            if (mv == null) continue;
            String id = Song.str(mv, "id");
            String name = Song.str(mv, "name");
            String artist = Song.str(mv, "artistName");
            int durationMs = mv.optInt("duration", 0);
            if (id.isEmpty() || !SongMatch.titleContained(song.title, name)) continue;
            if (SongMatch.score(song, SongMatch.stripQualifiers(song.title),
                    artist, "", durationMs) < SongMatch.THRESHOLD
                    && !artistOverlaps(song.artist, artist)) {
                continue;
            }
            // The 2-second rule, applied as early as possible.
            if (durationMs <= 0 || Math.abs(durationMs - expectedMs) > durationToleranceMs()) {
                Log.i(TAG, "skip mv " + id + " '" + name + "' dur=" + durationMs
                        + " expected=" + expectedMs + " delta=" + Math.abs(durationMs - expectedMs));
                continue;
            }
            Hit hit = new Hit();
            hit.id = id;
            hit.name = name;
            hit.durationMs = durationMs;
            hits.add(hit);
        }
        if (hits.isEmpty()) throw new IOException("MV 无 2 秒内时长匹配");

        List<String> urls = new ArrayList<>();
        for (Hit hit : hits) {
            if (urls.size() >= MAX_CANDIDATES) break;
            try {
                String stream = streamUrl(hit.id, expectedMs, song);
                if (stream.isEmpty()) continue;
                Log.i(TAG, "candidate mv=" + hit.id + " dur=" + hit.durationMs + " '" + hit.name + "'");
                urls.add(stream);
            } catch (Exception e) {
                Log.w(TAG, "mv " + hit.id + " failed: " + e.getMessage());
            }
        }
        if (urls.isEmpty()) throw new IOException("MV 流获取失败");
        return urls;
    }

    @Override
    public boolean isPlaceholder(String url) {
        return PENDING_FALLBACK.equals(url);
    }

    /**
     * Relaxed pass: same MV search, but entries inside the 12-second identity window are
     * accepted regardless of the strict 2-second rule, closest duration first. The caller probes
     * each link and records how far off it is before playing it as an explicit preview.
     */
    @Override
    public List<String> fallbackCandidates(Song song) throws Exception {
        if (song.durationSec <= 0) throw new IOException("缺少原曲时长，跳过 MV");
        String keyword = SongMatch.searchKeyword(song.title, song.artist);
        String url = SEARCH + "?s=" + Http.encode(keyword) + "&type=1004&limit=20&offset=0";
        String cookie = context == null ? "" : CookieStore.cookie(context, CookieStore.NETEASE);
        JSONObject root = new JSONObject(Http.getJson(url, REFERER, cookie, 1600, 2400));
        JSONObject result = root.optJSONObject("result");
        JSONArray mvs = result == null ? null : result.optJSONArray("mvs");
        if (mvs == null || mvs.length() == 0) throw new IOException("MV 搜索无结果");

        int expectedMs = song.durationSec * 1000;
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < mvs.length(); i++) {
            JSONObject mv = mvs.optJSONObject(i);
            if (mv == null) continue;
            String id = Song.str(mv, "id");
            String name = Song.str(mv, "name");
            String artist = Song.str(mv, "artistName");
            int durationMs = mv.optInt("duration", 0);
            if (id.isEmpty() || !SongMatch.titleContained(song.title, name)) continue;
            if (SongMatch.score(song, SongMatch.stripQualifiers(song.title),
                    artist, "", durationMs) < SongMatch.THRESHOLD
                    && !artistOverlaps(song.artist, artist)) {
                continue;
            }
            // Anything further away than the identity window is a different recording, not a
            // differently timed take of this one, so it is not worth offering even as a preview.
            if (durationMs <= 0
                    || Math.abs(durationMs - expectedMs) > SongMatch.IDENTITY_LIMIT_MS) {
                continue;
            }
            Hit hit = new Hit();
            hit.id = id;
            hit.name = name;
            hit.durationMs = durationMs;
            hits.add(hit);
        }
        if (hits.isEmpty()) throw new IOException("MV 无可辨识结果");
        hits.sort((a, b) -> Integer.compare(Math.abs(a.durationMs - expectedMs),
                Math.abs(b.durationMs - expectedMs)));

        List<String> urls = new ArrayList<>();
        for (Hit hit : hits) {
            if (urls.size() >= FALLBACK_CANDIDATES) break;
            try {
                // expectedMs is deliberately not passed on: the detail re-check would reject
                // exactly the out-of-tolerance clips this pass exists to offer.
                String stream = streamUrl(hit.id, 0, song);
                if (stream.isEmpty()) continue;
                Log.i(TAG, "fallback mv=" + hit.id + " dur=" + hit.durationMs
                        + " delta=" + Math.abs(hit.durationMs - expectedMs) + " '" + hit.name + "'");
                urls.add(stream);
            } catch (Exception e) {
                Log.w(TAG, "fallback mv " + hit.id + " failed: " + e.getMessage());
            }
        }
        return urls;
    }

    private String streamUrl(String mvId, int expectedMs, Song song) throws Exception {
        // A previously rejected MV must not be served again. Without this, "报错换源" on an MV
        // recorded the QQ song id instead of the NetEase MV id, so the same video kept coming back.
        java.util.Set<String> blocked = context == null ? java.util.Collections.emptySet()
                : SourceBlacklist.blockedTrackIds(context, id, song);
        if (blocked.contains(mvId)) {
            Log.i(TAG, "skip blocked mv=" + mvId);
            return "";
        }
        String url = DETAIL + "?id=" + mvId + "&type=mp4&r=" + System.currentTimeMillis();
        JSONObject root = new JSONObject(Http.getJson(url, REFERER, "", 1600, 2400));
        JSONObject data = root.optJSONObject("data");
        if (data == null) return "";
        // Re-check against the authoritative duration in the detail payload.
        int durationMs = data.optInt("duration", 0);
        if (durationMs > 0 && expectedMs > 0
                && Math.abs(durationMs - expectedMs) > durationToleranceMs()) {
            Log.i(TAG, "skip mv " + mvId + " detail dur=" + durationMs + " (changed)");
            return "";
        }
        JSONObject brs = data.optJSONObject("brs");
        if (brs == null) return "";
        // Prefer the smallest bitrate: this is background audio, not video we display.
        String chosen = Song.str(brs, "240");
        if (chosen.isEmpty()) chosen = Song.str(brs, "480");
        if (chosen.isEmpty()) chosen = Song.str(brs, "720");
        if (chosen.isEmpty()) chosen = Song.str(brs, "1080");
        if (!chosen.isEmpty()) servedMvId = mvId;
        return chosen;
    }

    private static boolean artistOverlaps(String target, String candidate) {
        if (candidate == null || candidate.isEmpty()) return false;
        String haystack = SongMatch.norm(candidate);
        for (String artist : SongMatch.splitArtists(target)) {
            if (!artist.isEmpty() && haystack.contains(SongMatch.norm(artist))) return true;
        }
        return false;
    }

    private static class Hit {
        String id;
        String name;
        int durationMs;
    }
}
