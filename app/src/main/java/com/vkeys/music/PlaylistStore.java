package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * SharedPreferences-backed JSON playlist store. Writes use commit() so a force-stop cannot lose
 * data.
 *
 * <p>Two kinds of entries live here:</p>
 * <ul>
 *   <li><b>local playlists</b> created on this device - the original purpose of the store, and
 *       the only kind still read by the home page;</li>
 *   <li><b>imported QQ playlists</b> ({@code qq_<id>}) that older builds wrote here.</li>
 * </ul>
 *
 * <p>A local playlist may legitimately be <b>empty</b> (it was just created), so reading never
 * drops it on the way in - only empty <i>imported</i> entries are filtered, exactly as before.
 * Callers that render a song list use {@link Playlist#songs} directly and show an empty state.</p>
 */
public class PlaylistStore {
    private static final String PREFS = "saved_playlists";
    private static final String KEY_ITEMS = "items";
    /** Local ids are prefixed so they can never collide with an imported {@code qq_} id. */
    public static final String LOCAL_ID_PREFIX = "local_";
    /** Playlists imported from an online account. Stored locally once imported. */
    public static final String IMPORTED_ID_PREFIX = "qq_";
    /** 从哔哩哔哩收藏夹导入的歌单。 */
    public static final String BILI_ID_PREFIX = "bili_";
    public static final String NETEASE_ID_PREFIX = "ne_";
    private final SharedPreferences prefs;

    public PlaylistStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Every playlist the user owns in this app, newest first.
     *
     * <p>Includes playlists imported from an online account, which carry a source id such as
     * {@code qq_<id>} instead of {@link #LOCAL_ID_PREFIX}. Filtering those out here is what made
     * an import look like it silently failed: the tracks were fetched, saved and toasted, then
     * never rendered. Once imported, a playlist is as local as any other: its songs are stored on
     * this device and playable without the network.</p>
     *
     * <p>Empty playlists are kept: a playlist the user just created has zero tracks until songs
     * are added, and hiding it would look like the creation silently failed.</p>
     */
    public synchronized List<Playlist> getAll() {
        List<Playlist> result = new ArrayList<>();
        for (Playlist playlist : readAll()) {
            if (isVisible(playlist.id)) result.add(playlist);
        }
        Collections.sort(result, new Comparator<Playlist>() {
            @Override
            public int compare(Playlist a, Playlist b) {
                return Long.compare(b.savedAt, a.savedAt);
            }
        });
        return result;
    }

    /**
     * {@code true} for anything the 我的歌单 grid should list: locally created playlists and
     * imported ones. Only ids saved by this app count, so a stale row written by an older build
     * cannot resurrect itself.
     */
    public boolean isVisible(String id) {
        return isLocal(id) || isImported(id);
    }

    /** Imported-from-account playlist ({@code qq_<id>} or {@code bili_<id>}). */
    public boolean isImported(String id) {
        return id != null
                && (id.startsWith(IMPORTED_ID_PREFIX) || id.startsWith(BILI_ID_PREFIX)
                    || id.startsWith(NETEASE_ID_PREFIX));
    }

    public boolean isLocal(String id) {
        return id != null && id.startsWith(LOCAL_ID_PREFIX);
    }

    /**
     * Creates an empty local playlist and returns it, or {@code null} when the name is blank.
     *
     * <p>The name is only trimmed, never rejected for duplicates: two lists called "跑步" are a
     * legitimate user choice.</p>
     */
    public synchronized Playlist create(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return null;
        if (clean.length() > 40) clean = clean.substring(0, 40);
        Playlist playlist = new Playlist(LOCAL_ID_PREFIX + UUID.randomUUID().toString(),
                clean, "", System.currentTimeMillis(), new ArrayList<Song>());
        List<Playlist> next = readAll();
        next.add(0, playlist);
        write(next);
        return playlist;
    }

    /** Appends a song to a local playlist; a song already in it is not duplicated. */
    public synchronized boolean addSong(String playlistId, Song song) {
        if (song == null || playlistId == null) return false;
        List<Playlist> all = readAll();
        for (int i = 0; i < all.size(); i++) {
            Playlist playlist = all.get(i);
            if (!playlistId.equals(playlist.id)) continue;
            for (Song existing : playlist.songs) {
                if (sameSong(existing, song)) return false;
            }
            List<Song> songs = new ArrayList<>(playlist.songs);
            songs.add(0, song);
            all.set(i, new Playlist(playlist.id, playlist.name,
                    songs.isEmpty() ? playlist.cover : songs.get(0).cover,
                    playlist.savedAt, songs));
            write(all);
            return true;
        }
        return false;
    }

    /** Removes one song from a local playlist. */
    public synchronized boolean removeSong(String playlistId, Song song) {
        if (song == null || playlistId == null) return false;
        List<Playlist> all = readAll();
        for (int i = 0; i < all.size(); i++) {
            Playlist playlist = all.get(i);
            if (!playlistId.equals(playlist.id)) continue;
            List<Song> songs = new ArrayList<>();
            boolean removed = false;
            for (Song existing : playlist.songs) {
                if (!removed && sameSong(existing, song)) {
                    removed = true;
                    continue;
                }
                songs.add(existing);
            }
            if (!removed) return false;
            all.set(i, new Playlist(playlist.id, playlist.name, playlist.cover,
                    playlist.savedAt, songs));
            write(all);
            return true;
        }
        return false;
    }

    /** Imported QQ playlists that older builds stored here; no longer shown on the home page. */
    public synchronized List<Playlist> getImported() {
        List<Playlist> result = new ArrayList<>();
        for (Playlist playlist : readAll()) {
            if (!isLocal(playlist.id) && !playlist.songs.isEmpty()) result.add(playlist);
        }
        return result;
    }

    /** Replaces a playlist with the same external id, otherwise inserts it at the top. */
    public synchronized void save(Playlist playlist) {
        if (playlist == null) return;
        if (!isLocal(playlist.id) && playlist.songs.isEmpty()) return;
        List<Playlist> current = readAll();
        List<Playlist> next = new ArrayList<>();
        next.add(playlist);
        for (Playlist item : current) {
            if (!item.id.equals(playlist.id)) next.add(item);
        }
        write(next);
    }

    public synchronized Playlist find(String id) {
        if (id == null) return null;
        for (Playlist playlist : readAll()) {
            if (id.equals(playlist.id)) return playlist;
        }
        return null;
    }

    public synchronized void delete(String id) {
        List<Playlist> next = new ArrayList<>();
        for (Playlist playlist : readAll()) {
            if (!playlist.id.equals(id)) next.add(playlist);
        }
        write(next);
    }

    /** Raw read: every stored entry, including empty local playlists. */
    private List<Playlist> readAll() {
        List<Playlist> result = new ArrayList<>();
        String raw = prefs.getString(KEY_ITEMS, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                Playlist playlist = Playlist.fromJson(array.optJSONObject(i));
                if (playlist != null && !playlist.id.isEmpty()) result.add(playlist);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private void write(List<Playlist> playlists) {
        JSONArray array = new JSONArray();
        for (Playlist playlist : playlists) array.put(playlist.toJson());
        prefs.edit().putString(KEY_ITEMS, array.toString()).commit();
    }

    private static boolean sameSong(Song a, Song b) {
        if (a == null || b == null) return false;
        if (!a.mid.isEmpty() || !b.mid.isEmpty()) return a.mid.equals(b.mid);
        return a.title.equals(b.title) && a.artist.equals(b.artist);
    }
}
