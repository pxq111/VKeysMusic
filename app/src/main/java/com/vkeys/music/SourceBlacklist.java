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
 * <p>Same-title matching across platforms cannot tell a male original from a female cover when
 * the duration happens to agree, so the user needs a way to say "not this one". Each report
 * blacklists the combination of the reported source and the song's title + artist, and clears the
 * cached URL for that song so the next play re-walks the pool with the offending source excluded.</p>
 *
 * <p>Keyed by song identity rather than globally by source, because a source that returns covers
 * for one song is often the only one with the original for another.</p>
 */
public final class SourceBlacklist {
    private static final String TAG = "VKeysBlacklist";
    private static final String PREFS = "source_blacklist";
    private static final String KEY_ITEMS = "items";

    private SourceBlacklist() {
    }

    /** One blacklist rule: source X is wrong for song S. */
    static final class Rule {
        String songKey;
        String sourceId;
        String sourceName;
        String wrongArtist;
        long at;

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("song", songKey);
                o.put("sid", sourceId);
                o.put("sname", sourceName);
                o.put("artist", wrongArtist);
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
            r.at = o.optLong("at", 0L);
            return r.songKey.isEmpty() || r.sourceId.isEmpty() ? null : r;
        }
    }

    /** Identifies the song independently of which source produced audio for it. */
    static String songKey(Song song) {
        if (song == null) return "";
        return SongMatch.norm(song.title) + "|" + SongMatch.norm(SongMatch.mainArtist(song.artist));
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

    /** Source ids that must be skipped for this song. */
    static java.util.Set<String> blockedSources(Context context, Song song) {
        java.util.Set<String> blocked = new java.util.HashSet<>();
        String key = songKey(song);
        if (key.isEmpty()) return blocked;
        for (Rule rule : all(context)) {
            if (rule.songKey.equals(key)) blocked.add(rule.sourceId);
        }
        return blocked;
    }

    static void add(Context context, Song song, MusicSource source, String wrongArtist) {
        String key = songKey(song);
        if (key.isEmpty() || source == null) return;
        List<Rule> rules = all(context);
        for (Rule rule : rules) {
            if (rule.songKey.equals(key) && rule.sourceId.equals(source.id)) {
                rule.wrongArtist = wrongArtist;
                rule.at = System.currentTimeMillis();
                save(context, rules);
                return;
            }
        }
        Rule rule = new Rule();
        rule.songKey = key;
        rule.sourceId = source.id;
        rule.sourceName = source.name;
        rule.wrongArtist = wrongArtist == null ? "" : wrongArtist.trim();
        rule.at = System.currentTimeMillis();
        rules.add(rule);
        save(context, rules);
        Log.i(TAG, "blacklist " + source.name + " for " + song.title
                + " (wrong artist: " + rule.wrongArtist + ")");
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
