package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Favourited songs, persisted as a JSON array in {@link SharedPreferences}.
 *
 * <p>Deliberately not Room: this is a single small list of {@code songmid}s plus their display
 * fields, the same shape {@link PlaylistStore} and {@link RouteCache} already use. A database
 * would add an annotation processor and a schema migration path for no gain.</p>
 */
final class Favorites {
    private static final String PREFS = "favorites";
    private static final String KEY_SONGS = "favorite_songs";
    private static final int MAX_ENTRIES = 500;

    private Favorites() {
    }

    static final class Entry {
        final String mid;
        final String title;
        final String artist;
        final String cover;
        final int durationSec;

        Entry(String mid, String title, String artist, String cover, int durationSec) {
            this.mid = mid;
            this.title = title;
            this.artist = artist;
            this.cover = cover;
            this.durationSec = durationSec;
        }
    }

    /** Stable key so re-releases of the same song do not duplicate. */
    private static String keyOf(Song song) {
        if (song == null) return "";
        if (song.mid != null && !song.mid.trim().isEmpty()) return "mid:" + song.mid.trim();
        if (song.id != null && !song.id.trim().isEmpty()) return "id:" + song.id.trim();
        return "t:" + (song.title == null ? "" : song.title) + "|"
                + (song.artist == null ? "" : song.artist);
    }

    static boolean isFavorite(Context context, Song song) {
        if (context == null || song == null) return false;
        String target = keyOf(song);
        if (target.isEmpty()) return false;
        for (Entry entry : list(context)) {
            if (target.equals(midKey(entry))) return true;
        }
        return false;
    }

    private static String midKey(Entry entry) {
        if (entry.mid != null && !entry.mid.trim().isEmpty()) return "mid:" + entry.mid.trim();
        return "t:" + entry.title + "|" + entry.artist;
    }

    /** Adds or removes the song. Returns true when the song is a favourite afterwards. */
    static boolean toggle(Context context, Song song) {
        if (context == null || song == null) return false;
        String target = keyOf(song);
        if (target.isEmpty()) return false;

        List<Entry> entries = list(context);
        boolean removed = false;
        for (int i = 0; i < entries.size(); i++) {
            if (target.equals(midKey(entries.get(i)))) {
                entries.remove(i);
                removed = true;
                break;
            }
        }
        if (!removed) {
            if (entries.size() >= MAX_ENTRIES) entries.remove(entries.size() - 1);
            entries.add(0, new Entry(song.mid, song.title, song.artist, song.cover,
                    song.durationSec));
        }
        save(context, entries);
        return !removed;
    }

    static List<Entry> list(Context context) {
        List<Entry> entries = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY_SONGS, "");
            if (raw == null || raw.trim().isEmpty()) return entries;
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                entries.add(new Entry(
                        item.optString("mid", ""),
                        item.optString("title", ""),
                        item.optString("artist", ""),
                        item.optString("cover", ""),
                        item.optInt("duration", 0)));
            }
        } catch (Exception e) {
            android.util.Log.w("VKeysFavorites", "read failed: " + e.getMessage());
        }
        return entries;
    }

    private static void save(Context context, List<Entry> entries) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : entries) {
                JSONObject item = new JSONObject();
                item.put("mid", entry.mid == null ? "" : entry.mid);
                item.put("title", entry.title == null ? "" : entry.title);
                item.put("artist", entry.artist == null ? "" : entry.artist);
                item.put("cover", entry.cover == null ? "" : entry.cover);
                item.put("duration", entry.durationSec);
                array.put(item);
            }
            prefs(context).edit().putString(KEY_SONGS, array.toString()).apply();
        } catch (Exception e) {
            android.util.Log.w("VKeysFavorites", "write failed: " + e.getMessage());
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
