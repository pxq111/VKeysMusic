package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Resolved-URL cache: remembers which source produced a working stream for a song so the next
 * play starts instantly instead of re-walking the whole source pool.
 *
 * <p>Why it matters beyond speed: every miss re-issues a fresh search to GDStudio/Meting/B站, and
 * repeatedly hammering those endpoints is exactly what triggers rate limiting and risk control.
 * A hit costs zero upstream requests.</p>
 *
 * <p>Eviction is LFU-then-LRU as requested: when the store is full the entry with the fewest
 * plays goes first, and among equal play counts the least recently used one is dropped.</p>
 *
 * <p>Entries are also time-limited ({@link #TTL_MS}): a CDN token for these platforms is
 * short-lived, so a stale URL is not worth a doomed 403 round-trip. A failed cached play is
 * invalidated immediately regardless of age.</p>
 */
public final class RouteCache {
    private static final String TAG = "VKeysCache";
    private static final String PREFS = "route_cache";
    private static final String KEY_ENTRIES = "entries";
    /** Maximum number of cached songs. */
    private static final int MAX_ENTRIES = 500;
    /** Hard lifetime of a cached URL. */
    static final long TTL_MS = 2L * 60 * 60 * 1000;

    private RouteCache() {
    }

    /** One cached resolution. */
    static final class Entry {
        String key;
        String url;
        String sourceId;
        String sourceName;
        int plays;
        long lastUsed;
        long savedAt;

        boolean fresh() {
            return url != null && !url.isEmpty()
                    && System.currentTimeMillis() - savedAt < TTL_MS;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("key", key);
                o.put("url", url);
                o.put("sid", sourceId);
                o.put("sname", sourceName);
                o.put("plays", plays);
                o.put("used", lastUsed);
                o.put("at", savedAt);
            } catch (Exception ignored) {
            }
            return o;
        }

        static Entry fromJson(JSONObject o) {
            if (o == null) return null;
            Entry e = new Entry();
            e.key = o.optString("key", "");
            e.url = o.optString("url", "");
            e.sourceId = o.optString("sid", "");
            e.sourceName = o.optString("sname", "");
            e.plays = o.optInt("plays", 0);
            e.lastUsed = o.optLong("used", 0L);
            e.savedAt = o.optLong("at", 0L);
            return e.key.isEmpty() ? null : e;
        }
    }

    /** Stable cache key: the exact track identity, independent of the source pool. */
    static String keyOf(Song song) {
        if (song == null) return "";
        String id = !song.mid.isEmpty() ? song.mid : song.id;
        return (id + "|" + song.title).toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Returns a fresh cached entry for the song, or null.
     * The play counter is bumped on every hit so frequently played songs survive eviction.
     */
    static Entry lookup(Context context, Song song) {
        String key = keyOf(song);
        if (key.isEmpty()) return null;
        List<Entry> all = load(context);
        for (Entry entry : all) {
            if (!entry.key.equals(key)) continue;
            if (!entry.fresh()) {
                Log.i(TAG, "stale entry for " + key + ", ignoring");
                remove(context, key);
                return null;
            }
            entry.lastUsed = System.currentTimeMillis();
            entry.plays++;
            save(context, all);
            Log.i(TAG, "hit " + entry.sourceName + " plays=" + entry.plays + " for " + song.title);
            return entry;
        }
        return null;
    }

    /** Stores or refreshes the working URL for a song. */
    static void put(Context context, Song song, MusicSource source, String url) {
        String key = keyOf(song);
        if (key.isEmpty() || url == null || url.isEmpty() || source == null) return;
        List<Entry> all = load(context);
        Entry existing = null;
        for (Entry entry : all) {
            if (entry.key.equals(key)) {
                existing = entry;
                break;
            }
        }
        long now = System.currentTimeMillis();
        if (existing == null) {
            existing = new Entry();
            existing.key = key;
            existing.plays = 1;
            all.add(existing);
        }
        existing.url = url;
        existing.sourceId = source.id;
        existing.sourceName = source.name;
        existing.savedAt = now;
        existing.lastUsed = now;

        // Never cache the local proxy URL: its loopback port and token are per-process and die
        // with the service, so a replay tomorrow would point at a dead socket.
        if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) {
            Log.i(TAG, "skip caching proxy URL for " + song.title);
            save(context, all);
            return;
        }
        evict(all);
        save(context, all);
        Log.i(TAG, "stored " + source.name + " for " + song.title + " (" + all.size() + " entries)");
    }

    /** Drops a cache entry, e.g. after its URL failed to play. */
    static void remove(Context context, String key) {
        List<Entry> all = load(context);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).key.equals(key)) {
                all.remove(i);
                save(context, all);
                Log.i(TAG, "evicted failing entry " + key);
                return;
            }
        }
    }

    static void remove(Context context, Song song) {
        remove(context, keyOf(song));
    }

    /** Keeps the store within {@link #MAX_ENTRIES} using LFU then LRU. */
    private static void evict(List<Entry> all) {
        if (all.size() <= MAX_ENTRIES) return;
        Collections.sort(all, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                if (a.plays != b.plays) return Integer.compare(a.plays, b.plays);
                return Long.compare(a.lastUsed, b.lastUsed);
            }
        });
        int drop = all.size() - MAX_ENTRIES;
        for (int i = 0; i < drop; i++) {
            Log.i(TAG, "evict " + all.get(0).key + " plays=" + all.get(0).plays);
            all.remove(0);
        }
    }

    private static List<Entry> load(Context context) {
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
        prefs(context).edit().putString(KEY_ENTRIES, array.toString()).commit();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Exposed for the settings screen. */
    static int size(Context context) {
        return load(context).size();
    }

    static void clear(Context context) {
        prefs(context).edit().remove(KEY_ENTRIES).commit();
    }
}
