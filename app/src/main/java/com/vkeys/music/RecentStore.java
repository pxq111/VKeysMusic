package com.vkeys.music;

import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Recently played songs, newest first.
 *
 * <p>Stored as a JSON array in {@link SharedPreferences}, the same shape the rest of the app uses
 * for small collections. Deliberately capped: a listening history is a convenience, not an
 * archive, and an unbounded list would grow the preference file without bound.</p>
 */
final class RecentStore {
    private static final String TAG = "VKeysRecent";
    private static final String PREFS = "recent_plays";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_ITEMS = 200;

    private RecentStore() {
    }

    static final class Entry {
        final String mid;
        final String id;
        final String title;
        final String artist;
        final String album;
        final String cover;
        final int durationSec;
        final long playedAt;

        Entry(String mid, String id, String title, String artist, String album, String cover,
              int durationSec, long playedAt) {
            this.mid = mid == null ? "" : mid;
            this.id = id == null ? "" : id;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.cover = cover == null ? "" : cover;
            this.durationSec = Math.max(0, durationSec);
            this.playedAt = playedAt;
        }

        Song asSong() {
            return new Song(id, mid, title, artist, album, cover, "", durationSec);
        }

        String key() {
            if (!mid.isEmpty()) return "mid:" + mid;
            if (!id.isEmpty()) return "id:" + id;
            return "t:" + title + "|" + artist;
        }
    }

    /**
     * Records a play. A song already in the list moves to the front instead of appearing twice,
     * which is what makes the page read as "recently played" rather than a raw event log.
     */
    static void record(android.content.Context context, Song song) {
        if (context == null || song == null || song.title.isEmpty()) return;
        String key = new Entry(song.mid, song.id, song.title, song.artist, song.album, song.cover,
                song.durationSec, 0L).key();
        List<Entry> entries = list(context);
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).key().equals(key)) {
                entries.remove(i);
                break;
            }
        }
        entries.add(0, new Entry(song.mid, song.id, song.title, song.artist, song.album,
                song.cover, song.durationSec, System.currentTimeMillis()));
        while (entries.size() > MAX_ITEMS) entries.remove(entries.size() - 1);
        save(context, entries);
    }

    static List<Entry> list(android.content.Context context) {
        List<Entry> entries = new ArrayList<>();
        if (context == null) return entries;
        try {
            String raw = prefs(context).getString(KEY_ITEMS, "");
            if (raw == null || raw.trim().isEmpty()) return entries;
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                entries.add(new Entry(
                        item.optString("mid", ""),
                        item.optString("id", ""),
                        item.optString("title", ""),
                        item.optString("artist", ""),
                        item.optString("album", ""),
                        item.optString("cover", ""),
                        item.optInt("duration", 0),
                        item.optLong("playedAt", 0L)));
            }
        } catch (Exception e) {
            Log.w(TAG, "read failed: " + e.getMessage());
        }
        return entries;
    }

    static void clear(android.content.Context context) {
        if (context == null) return;
        prefs(context).edit().remove(KEY_ITEMS).apply();
    }

    private static void save(android.content.Context context, List<Entry> entries) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : entries) {
                JSONObject item = new JSONObject();
                item.put("mid", entry.mid);
                item.put("id", entry.id);
                item.put("title", entry.title);
                item.put("artist", entry.artist);
                item.put("album", entry.album);
                item.put("cover", entry.cover);
                item.put("duration", entry.durationSec);
                item.put("playedAt", entry.playedAt);
                array.put(item);
            }
            prefs(context).edit().putString(KEY_ITEMS, array.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "write failed: " + e.getMessage());
        }
    }

    private static SharedPreferences prefs(android.content.Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE);
    }
}
