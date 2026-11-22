package com.vkeys.music;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class Playlist {
    public final String id;
    public final String name;
    public final String cover;
    public final long savedAt;
    public final List<Song> songs;

    public Playlist(String id, String name, String cover, long savedAt, List<Song> songs) {
        this.id = id == null ? "" : id;
        this.name = name == null ? "未命名歌单" : name;
        this.cover = cover == null ? "" : cover;
        this.savedAt = savedAt;
        this.songs = songs == null ? new ArrayList<Song>() : new ArrayList<>(songs);
    }

    public JSONObject toJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("id", id);
            root.put("name", name);
            root.put("cover", cover);
            root.put("savedAt", savedAt);
            JSONArray array = new JSONArray();
            for (Song song : songs) array.put(song.toJson());
            root.put("songs", array);
        } catch (Exception ignored) {
        }
        return root;
    }

    public static Playlist fromJson(JSONObject root) {
        if (root == null) return null;
        List<Song> songs = new ArrayList<>();
        JSONArray array = root.optJSONArray("songs");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                Song song = Song.fromJson(array.optJSONObject(i));
                if (song != null) songs.add(song);
            }
        }
        return new Playlist(root.optString("id"), root.optString("name"),
                root.optString("cover"), root.optLong("savedAt"), songs);
    }
}
