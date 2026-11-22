package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Remembers songs the whole pool walked and found nothing for, so the next tap answers instead
 * of re-spending half a minute.
 *
 * <p>A song like 《我的对》 makes every source do real work — search, rank, mint links, step down
 * the quality ladder, run the trial rung, run the relaxed pass — before concluding there is
 * nothing. The answer cannot change within minutes, so asking again immediately is pure waiting.
 * This cache turns the second tap into a Toast.</p>
 *
 * <p>Three rules keep it honest:</p>
 * <ol>
 *   <li><b>Only a complete round is cached.</b> A round where every platform was unreachable says
 *       nothing about the song, so {@link FailureKind} marks it unclean and the router does not
 *       store it.</li>
 *   <li><b>Every new build gets a clean slate.</b> The key includes the version code, because a
 *       new release usually changes resolvers and the old verdict may no longer hold.</li>
 *   <li><b>The user can always override.</b> {@link #invalidate} clears one song's entry, which
 *       is what the "强制重试" button calls before re-discovering.</li>
 * </ol>
 */
public final class NegativeCache {
    private static final String TAG = "VKeysNegCache";
    private static final String PREFS = "negative_cache";
    private static final String KEY_ENTRIES = "entries";

    /** How long a "nothing found" verdict is trusted before a real retry is allowed. */
    static final long TTL_MS = 30 * 60 * 1000L;
    /** Bounded so a long session cannot grow the file without end. */
    private static final int MAX_ENTRIES = 200;

    private NegativeCache() {
    }

    static final class Entry {
        String key;
        String title;
        String artist;
        long at;
        /** How many sources reported cleanly "not in my catalogue" during the round. */
        int sourcesConsulted;

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("k", key);
                o.put("t", title);
                o.put("a", artist);
                o.put("at", at);
                o.put("n", sourcesConsulted);
            } catch (Exception ignored) {
            }
            return o;
        }

        static Entry fromJson(JSONObject o) {
            if (o == null) return null;
            Entry e = new Entry();
            e.key = o.optString("k", "");
            e.title = o.optString("t", "");
            e.artist = o.optString("a", "");
            e.at = o.optLong("at", 0L);
            e.sourcesConsulted = o.optInt("n", 0);
            return e.key.isEmpty() ? null : e;
        }
    }

    /**
     * Identity of the song for caching: normalised title + main artist, plus the build's version
     * code so an upgrade invalidates everything.
     */
    static String keyOf(Song song) {
        if (song == null) return "";
        String base = SongMatch.norm(song.title) + "|" + SongMatch.norm(SongMatch.mainArtist(song.artist));
        if (base.equals("|")) return "";
        return "v" + BuildConfig.VERSION_CODE + "|" + base;
    }

    /** {@code true} when a recent full round proved this song has nothing playable. */
    static boolean isCached(Context context, Song song) {
        String key = keyOf(song);
        if (key.isEmpty()) return false;
        Entry entry = find(context, key);
        if (entry == null) return false;
        if (System.currentTimeMillis() - entry.at > TTL_MS) {
            invalidate(context, song);
            return false;
        }
        return true;
    }

    /** Milliseconds until the entry expires, 0 when there is none. */
    static long remainingMs(Context context, Song song) {
        String key = keyOf(song);
        if (key.isEmpty()) return 0L;
        Entry entry = find(context, key);
        if (entry == null) return 0L;
        return Math.max(0L, TTL_MS - (System.currentTimeMillis() - entry.at));
    }

    /**
     * Stores the verdict for one song.
     *
     * @param sourcesConsulted how many sources said "not mine" — a low number after a round where
     *                         most platforms errored means the verdict is weak, and the caller
     *                         should not call this at all in that case
     */
    static void put(Context context, Song song, int sourcesConsulted) {
        String key = keyOf(song);
        if (key.isEmpty()) return;
        List<Entry> entries = all(context);
        entries.removeIf(existing -> existing.key.equals(key));
        Entry entry = new Entry();
        entry.key = key;
        entry.title = song.title;
        entry.artist = song.artist;
        entry.at = System.currentTimeMillis();
        entry.sourcesConsulted = sourcesConsulted;
        entries.add(entry);
        // Newest last; drop the oldest beyond the cap.
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
        save(context, entries);
        Log.i(TAG, "negative result cached for '" + song.title + "' ("
                + sourcesConsulted + " source(s) said no), TTL " + (TTL_MS / 60000) + "min");
    }

    /** Clears one song, so the next play walks the whole pool again. */
    static void invalidate(Context context, Song song) {
        String key = keyOf(song);
        if (key.isEmpty()) return;
        List<Entry> entries = all(context);
        boolean changed = entries.removeIf(existing -> existing.key.equals(key));
        if (changed) {
            save(context, entries);
            Log.i(TAG, "negative result cleared for '" + (song == null ? "" : song.title) + "'");
        }
    }

    static void clearAll(Context context) {
        prefs(context).edit().remove(KEY_ENTRIES).apply();
    }

    static int size(Context context) {
        return all(context).size();
    }

    private static Entry find(Context context, String key) {
        for (Entry entry : all(context)) {
            if (entry.key.equals(key)) return entry;
        }
        return null;
    }

    private static List<Entry> all(Context context) {
        List<Entry> entries = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY_ENTRIES, "[]");
            JSONArray array = new JSONArray(raw == null ? "[]" : raw);
            for (int i = 0; i < array.length(); i++) {
                Entry entry = Entry.fromJson(array.optJSONObject(i));
                if (entry != null) entries.add(entry);
            }
        } catch (Exception e) {
            Log.w(TAG, "load failed", e);
        }
        return entries;
    }

    private static void save(Context context, List<Entry> entries) {
        JSONArray array = new JSONArray();
        for (Entry entry : entries) array.put(entry.toJson());
        prefs(context).edit().putString(KEY_ENTRIES, array.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
