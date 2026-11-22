package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Durable cache of recommended songs with their catalogue ids already filled in.
 *
 * <p>Two jobs:</p>
 * <ol>
 *   <li>keep the last recommendation (with {@code songmid}s) on disk, so opening the AI page a
 *       second time is instant and does not repeat the search work;</li>
 *   <li>report completeness, so the page knows whether it may start playback directly or must
 *       show a "补全中" state first.</li>
 * </ol>
 *
 * <p>Stored as one JSON array in SharedPreferences, the same shape the rest of the app uses.</p>
 */
final class AiLibraryStore {
    private static final String TAG = "VKeysAiLibrary";
    private static final String PREFS = "ai_library";
    private static final String KEY_SONGS = "songs";
    private static final String KEY_SOURCE = "source";
    private static final String KEY_MESSAGE = "message";
    private static final String KEY_SIGNATURE = "signature";

    private AiLibraryStore() {
    }

    /** What is on disk: the list, where it came from and how many rows still lack a mid. */
    static final class Snapshot {
        final List<Song> songs;
        final String source;
        final String message;

        Snapshot(List<Song> songs, String source, String message) {
            this.songs = songs == null ? new ArrayList<>() : songs;
            this.source = source == null ? AiRecommender.SOURCE_AI : source;
            this.message = message == null ? "" : message;
        }

        boolean fromAi() {
            return AiRecommender.SOURCE_AI.equals(source);
        }

        int pending() {
            int count = 0;
            for (Song song : songs) {
                if (!song.hasMid()) count++;
            }
            return count;
        }

        boolean complete() {
            return !songs.isEmpty() && pending() == 0;
        }
    }

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The stored list, or {@code null} when nothing usable is saved. */
    static Snapshot load(Context context) {
        if (context == null) return null;
        try {
            String raw = prefs(context).getString(KEY_SONGS, "");
            if (raw == null || raw.trim().isEmpty()) return null;
            List<Song> songs = Song.decodeList(raw);
            if (songs.isEmpty()) return null;
            return new Snapshot(songs, prefs(context).getString(KEY_SOURCE,
                    AiRecommender.SOURCE_AI), prefs(context).getString(KEY_MESSAGE, ""));
        } catch (Exception e) {
            Log.w(TAG, "load failed: " + e.getMessage());
            return null;
        }
    }

    static void save(Context context, List<Song> songs, String source, String message) {
        if (context == null || songs == null || songs.isEmpty()) return;
        prefs(context).edit()
                .putString(KEY_SONGS, Song.encodeList(songs))
                .putString(KEY_SOURCE, source == null ? AiRecommender.SOURCE_AI : source)
                .putString(KEY_MESSAGE, message == null ? "" : message)
                .putString(KEY_SIGNATURE, AiRecommender.taste(context).signature())
                .apply();
    }

    /** True when the saved list was produced from a different listening history. */
    static boolean isStale(Context context) {
        if (context == null) return true;
        try {
            String stored = prefs(context).getString(KEY_SIGNATURE, "");
            return stored.isEmpty() || !stored.equals(AiRecommender.taste(context).signature());
        } catch (Exception e) {
            return true;
        }
    }

    static void clear(Context context) {
        if (context == null) return;
        prefs(context).edit().clear().apply();
    }

    /** Serialises one snapshot, used by the debug dump. */
    static JSONArray toJson(Snapshot snapshot) {
        JSONArray array = new JSONArray();
        if (snapshot == null) return array;
        for (Song song : snapshot.songs) {
            JSONObject item = song.toJson();
            if (item != null) array.put(item);
        }
        return array;
    }
}
