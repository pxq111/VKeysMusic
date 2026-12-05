package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * "Where did this song resolve from, and was it wrong?"
 *
 * <h3>What a rule is keyed on</h3>
 *
 * <p>A rule names one bad recording as precisely as the app can express it:</p>
 *
 * <pre>
 *   source id (e.g. "bilibili")  +  song title|artist  +  the track's own id (BVID / songmid)  +  URL
 * </pre>
 *
 * <p>The {@code source id} is part of the key only to say <em>which platform</em> produced the bad
 * track — never to ban the platform. A rule means "do not use this upload for this song"; the
 * platform stays fully available for every other song, and even for this song its <b>other</b>
 * uploads are still fair game unless the id/URL says otherwise. That distinction is the whole
 * reason this class exists separately from {@link SourceHealth}'s breaker: a breaker is about a
 * platform being unreachable, a rule is about one recording being the wrong one.</p>
 *
 * <h3>Why the id and URL matter</h3>
 *
 * <p>Title+artist alone is not precise enough on B站, where the same song title can cover a dozen
 * uploads and only one of them is the cover the user rejected. With {@code trackId} recorded, a
 * later search that surfaces a <em>different</em> BVID is not suppressed; with the URL recorded,
 * the exact stream the user objected to can never come back through a cache. Both are optional so
 * that rules created before they existed keep working.</p>
 */
public final class SourceBlacklist {
    private static final String TAG = "VKeysBlacklist";
    private static final String PREFS = "source_blacklist";
    private static final String KEY_ITEMS = "items";

    private SourceBlacklist() {
    }

    /** One blacklist rule: this platform's specific recording is wrong for this song. */
    static final class Rule {
        String songKey;
        String sourceId;
        String sourceName;
        String wrongArtist;
        /** The track's own id on that platform (BVID, songmid), "" when unknown. */
        String trackId;
        /** The exact stream URL that was playing when the user complained, "" when unknown. */
        String url;
        long at;

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("song", songKey);
                o.put("sid", sourceId);
                o.put("sname", sourceName);
                o.put("artist", wrongArtist);
                o.put("tid", trackId);
                o.put("url", url);
                o.put("at", at);
            } catch (Exception ignored) {
            }
            return o;
        }

        static Rule fromJson(JSONObject o) {
            if (o == null) return null;
            Rule r = new Rule();
            r.songKey = o.optString("song", "");
            r.sourceId = o.optString("sid", "");
            r.sourceName = o.optString("sname", "");
            r.wrongArtist = o.optString("artist", "");
            r.trackId = o.optString("tid", "");
            r.url = o.optString("url", "");
            r.at = o.optLong("at", 0L);
            return r.songKey.isEmpty() || r.sourceId.isEmpty() ? null : r;
        }

        /** Human summary for the settings page. */
        String describe() {
            StringBuilder sb = new StringBuilder(sourceName.isEmpty() ? sourceId : sourceName);
            sb.append(" × ").append(songKey.replace('|', ' '));
            if (!trackId.isEmpty()) sb.append(" [").append(trackId).append(']');
            if (!url.isEmpty()) {
                String shortUrl = url.length() > 40 ? url.substring(0, 40) + "…" : url;
                sb.append(" ").append(shortUrl);
            }
            return sb.toString();
        }
    }

    /** Identifies the song independently of which source produced audio for it. */
    static String songKey(Song song) {
        if (song == null) return "";
        return SongMatch.norm(song.title) + "|" + SongMatch.norm(SongMatch.mainArtist(song.artist));
    }

    /** The platform-side identity of the track: B站 BVID, QQ songmid, whatever the source uses. */
    static String trackIdOf(Song song) {
        if (song == null) return "";
        if (!song.mid.isEmpty()) return song.mid;
        return song.id == null ? "" : song.id;
    }

    static List<Rule> all(Context context) {
        List<Rule> rules = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY_ITEMS, "[]");
            JSONArray array = new JSONArray(raw == null ? "[]" : raw);
            for (int i = 0; i < array.length(); i++) {
                Rule rule = Rule.fromJson(array.optJSONObject(i));
                if (rule != null) rules.add(rule);
            }
        } catch (Exception e) {
            Log.w(TAG, "load failed", e);
        }
        return rules;
    }

    /**
     * Source ids that must be skipped for this song.
     *
     * <p>Deliberately narrow: the platform is skipped only when the rule has no recording identity
     * to be narrower with. A rule that names an upload ({@code trackId}) never blocks the platform
     * — the caller still asks the source, and the source's own result filtering drops that one
     * video. This is what keeps one rejected B站 upload from taking B站 offline.</p>
     */
    static java.util.Set<String> blockedSources(Context context, Song song) {
        java.util.Set<String> blocked = new java.util.HashSet<>();
        String key = songKey(song);
        if (key.isEmpty()) return blocked;
        for (Rule rule : all(context)) {
            if (!rule.songKey.equals(key)) continue;
            if (rule.trackId.isEmpty()) {
                // Legacy rule, written before per-upload identity was recorded: it can only be
                // expressed as "this platform, this song". Preserved so old rules keep their
                // meaning; new rules never take this path.
                blocked.add(rule.sourceId);
            }
            // A rule naming a specific upload does NOT block the platform: the caller still asks
            // the source, and the rejected video is filtered out of its results.
        }
        return blocked;
    }

    /**
     * True when the user specifically rejected this exact URL for this song.
     *
     * <p>Checked at stream-open time rather than at search time: the URL only exists once a
     * source has produced it, and it is the one thing that pins down "the recording I heard".</p>
     */
    static boolean isUrlBlocked(Context context, Song song, String url) {
        if (url == null || url.isEmpty()) return false;
        String key = songKey(song);
        if (key.isEmpty()) return false;
        for (Rule rule : all(context)) {
            if (!rule.songKey.equals(key)) continue;
            if (!rule.url.isEmpty() && rule.url.equals(url)) return true;
        }
        return false;
    }

    /**
     * True when this exact upload (platform track id) was rejected for this song.
     *
     * <p>Used by sources that can filter before spending a playurl round trip: a rejected BVID
     * does not need its stream requested at all.</p>
     */
    static boolean isTrackBlocked(Context context, String sourceId, Song song, String trackId) {
        if (trackId == null || trackId.isEmpty()) return false;
        String key = songKey(song);
        if (key.isEmpty()) return false;
        for (Rule rule : all(context)) {
            if (!rule.songKey.equals(key)) continue;
            if (!sourceId.equals(rule.sourceId)) continue;
            if (trackId.equals(rule.trackId)) return true;
        }
        return false;
    }

    /** Track ids this platform must not use for this song. */
    static java.util.Set<String> blockedTrackIds(Context context, String sourceId, Song song) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        String key = songKey(song);
        if (key.isEmpty()) return ids;
        for (Rule rule : all(context)) {
            if (!rule.songKey.equals(key)) continue;
            if (!sourceId.equals(rule.sourceId)) continue;
            if (!rule.trackId.isEmpty()) ids.add(rule.trackId);
        }
        return ids;
    }

    static void add(Context context, Song song, MusicSource source, String wrongArtist) {
        add(context, song, source, wrongArtist, "", "");
    }

    /**
     * Records one rejected recording.
     *
     * @param trackId the platform's id for the offending upload (BVID / songmid), "" if unknown
     * @param url     the stream that was playing, "" if unknown
     */
    static void add(Context context, Song song, MusicSource source, String wrongArtist,
                    String trackId, String url) {
        String key = songKey(song);
        if (key.isEmpty() || source == null) return;
        String tid = trackId == null ? "" : trackId.trim();
        String exactUrl = url == null ? "" : url.trim();
        List<Rule> rules = all(context);
        for (Rule rule : rules) {
            if (!rule.songKey.equals(key) || !rule.sourceId.equals(source.id)) continue;
            // Same rule already present: refresh it with the newly known id/url.
            if (rule.trackId.isEmpty() && !tid.isEmpty()) rule.trackId = tid;
            if (rule.url.isEmpty() && !exactUrl.isEmpty()) rule.url = exactUrl;
            rule.wrongArtist = wrongArtist;
            rule.at = System.currentTimeMillis();
            save(context, rules);
            Log.i(TAG, "blacklist updated: " + rule.describe());
            return;
        }
        Rule rule = new Rule();
        rule.songKey = key;
        rule.sourceId = source.id;
        rule.sourceName = source.name;
        rule.wrongArtist = wrongArtist == null ? "" : wrongArtist.trim();
        rule.trackId = tid;
        rule.url = exactUrl;
        rule.at = System.currentTimeMillis();
        rules.add(rule);
        save(context, rules);
        Log.i(TAG, "blacklist added: " + rule.describe());
    }

    static void remove(Context context, Song song) {
        String key = songKey(song);
        List<Rule> rules = all(context);
        List<Rule> kept = new ArrayList<>();
        for (Rule rule : rules) {
            if (!rule.songKey.equals(key)) kept.add(rule);
        }
        if (kept.size() != rules.size()) save(context, kept);
    }

    static void clear(Context context) {
        prefs(context).edit().remove(KEY_ITEMS).commit();
    }

    private static void save(Context context, List<Rule> rules) {
        JSONArray array = new JSONArray();
        for (Rule rule : rules) array.put(rule.toJson());
        prefs(context).edit().putString(KEY_ITEMS, array.toString()).commit();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
