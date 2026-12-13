package com.vkeys.music;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Immutable-ish song metadata used across the UI, the service and the API layer.
 * It deliberately contains no Android types so it can also be exercised by plain Java tests.
 */
public class Song {
    /** QQ Music album-art CDN. 300x300 is what every list, tile and mini player needs. */
    static final String QQ_ART_300 = "https://y.qq.com/music/photo_new/T002R300x300M000";
    /** Larger variant for the player page and the lock screen, where the art is full-width. */
    static final String QQ_ART_800 = "https://y.qq.com/music/photo_new/T002R800x800M000";

    public final String id;
    public final String mid;
    public final String title;
    public final String artist;
    public final String album;
    /** Kept verbatim so the cover URL can be rebuilt at any size, and never guessed. */
    public final String albumMid;
    public final String cover;
    public final String pay;
    public final int durationSec;

    public Song(String id, String mid, String title, String artist, String album,
                String cover, String pay, int durationSec) {
        this(id, mid, title, artist, album, "", cover, pay, durationSec);
    }

    public Song(String id, String mid, String title, String artist, String album,
                String albumMid, String cover, String pay, int durationSec) {
        this.id = safe(id);
        this.mid = safe(mid);
        this.title = safe(title);
        this.artist = safe(artist);
        this.album = safe(album);
        this.albumMid = safe(albumMid);
        // Every path funnels through here, so the official cover is the single source of truth:
        // whatever `cover` a source handed over, an album mid always wins because it is the only
        // one that is guaranteed to be the song's real artwork rather than an aggregator's
        // thumbnail (or a placeholder).
        this.cover = canonicalCover(this.albumMid, safe(cover));
        this.pay = safe(pay);
        this.durationSec = Math.max(0, durationSec);
    }

    /**
     * The one place a cover URL is decided.
     *
     * <p>An album mid produces the official QQ Music artwork, which is the same image the web
     * player shows and always exists for a catalogue track. Only when there is no album mid does
     * the source-provided URL survive, and even that is rejected when it is obviously not artwork
     * (an aggregator's square logo, an empty string). This is what makes the lists, the player,
     * the mini player and the notification agree on one picture per song.</p>
     */
    static String canonicalCover(String albumMid, String provided) {
        String fallback = provided == null ? "" : provided.trim();
        // A downloaded song's artwork is the sidecar JPEG beside it: a local URI, not a CDN URL.
        // It must survive this normalisation, otherwise every local file falls back to a
        // placeholder even though its real cover is sitting on disk.
        if (fallback.startsWith("file://") || fallback.startsWith("content://")) return fallback;
        String mid = albumMid == null ? "" : albumMid.trim();
        if (!mid.isEmpty()) return QQ_ART_300 + mid + ".jpg";
        if (fallback.isEmpty() || !fallback.startsWith("http")) return "";
        return fallback;
    }

    /** Same artwork at the size the player page and the lock screen need. */
    public String coverLarge() {
        if (!albumMid.isEmpty()) return QQ_ART_800 + albumMid + ".jpg";
        return cover;
    }

    /** True when this song's artwork came from an album mid, i.e. it is a real cover. */
    public boolean hasOfficialCover() {
        return !albumMid.isEmpty();
    }

    /**
     * {@code true} for a downloaded file. Such a song has no catalogue identity: there is nothing
     * to search for and nothing to resolve, the bytes are already on disk.
     */
    public boolean isLocalFile() {
        return mid.startsWith(LOCAL_MID_PREFIX)
                || id.startsWith("file://") || id.startsWith("content://")
                || id.startsWith("/");
    }

    /** {@code mid} of a local file; the URI the player must open lives in {@link #id}. */
    static final String LOCAL_MID_PREFIX = "local:";

    /**
     * The path or URI the player opens for a local file.
     *
     * <p>MediaPlayer accepts a plain absolute path as-is, which is the fastest source type it has:
     * no proxy, no headers, no HTTP. A {@code content://} URI (Android 10+ Downloads rows) goes
     * through the same call because {@code setDataSource(Context, Uri)} handles it.</p>
     */
    public String localPath() {
        String raw = id;
        if (mid.startsWith(LOCAL_MID_PREFIX)) raw = mid.substring(LOCAL_MID_PREFIX.length());
        if (raw.startsWith("file://")) return raw.substring("file://".length());
        return raw;
    }

    /**
     * Absolute file path of a local source URL, or {@code null} when it is not a plain file.
     *
     * <p>Only a real path can go through {@code MediaPlayer.setDataSource(String)}; a
     * {@code content://} URI (an Android 10+ Downloads row) must stay a URI, so it returns null and
     * the caller keeps using the Uri overload.</p>
     */
    static String localPathOf(String url) {
        if (url == null || url.isEmpty()) return null;
        if (url.startsWith("content://")) return null;
        if (url.startsWith("http://") || url.startsWith("https://")) return null;
        if (url.startsWith("file://")) {
            try {
                return new java.net.URL(url).getPath();
            } catch (Exception e) {
                return url.substring("file://".length());
            }
        }
        return url.startsWith("/") ? url : null;
    }

    /**
     * Builds the playable identity of a file on disk.
     *
     * @param uri    {@code file://} or {@code content://}
     */
    static Song fromLocalFile(String uri, String title, String artist, int durationSec) {
        return fromLocalFile(uri, title, artist, durationSec, "");
    }

    /**
     * Builds a local song together with the sidecar cover the downloader saved beside it.
     *
     * @param coverUri the {@code 歌名 - 歌手.jpg} sitting next to the audio, or ""
     */
    static Song fromLocalFile(String uri, String title, String artist, int durationSec,
                              String coverUri) {
        // The URI goes in `id` because that is the field the service passes to MediaPlayer once it
        // recognises a local song; `mid` only carries the marker. The cover is kept as-is: it is a
        // local file URI, not a catalogue image.
        return new Song(uri, LOCAL_MID_PREFIX + uri, title, artist, "", "",
                coverUri == null ? "" : coverUri, "", durationSec);
    }

    /**
     * Overrides the artwork. Used for a local file whose sidecar cover was found after the object
     * was built, and for the player page which shows artwork even when the source had none.
     */
    Song withCover(String newCover) {
        return new Song(id, mid, title, artist, album, albumMid, newCover, pay, durationSec);
    }

    public boolean hasMid() {
        return !mid.isEmpty();
    }

    public String durationLabel() {
        if (durationSec <= 0) return "--:--";
        int m = durationSec / 60;
        int s = durationSec % 60;
        if (m >= 60) {
            int h = m / 60;
            m = m % 60;
            return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(java.util.Locale.US, "%02d:%02d", m, s);
    }

    public String metaLine() {
        StringBuilder sb = new StringBuilder();
        if (!artist.isEmpty()) sb.append(artist);
        if (!album.isEmpty()) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(album);
        }
        if (sb.length() == 0) sb.append("未知歌手");
        return sb.toString();
    }

    public String badgeLine() {
        List<String> bits = new ArrayList<>();
        if (!pay.isEmpty()) bits.add(pay);
        if (durationSec > 0) bits.add(durationLabel());
        if (bits.isEmpty()) bits.add("QQ 音乐");
        return String.join("  ·  ", bits);
    }

    public static Song fromVKeys(JSONObject o) {
        if (o == null) return null;
        String mid = str(o, "mid");
        if (mid.isEmpty()) mid = str(o, "songmid");
        String title = str(o, "song");
        if (title.isEmpty()) title = str(o, "title");
        String artist = str(o, "singer");
        if (artist.isEmpty()) artist = joinSingers(o.optJSONArray("singer_list"));
        String album = str(o, "album");
        if (album.isEmpty()) album = str(o, "albumname");
        String albumMid = str(o, "albummid");
        if (albumMid.isEmpty()) albumMid = str(o, "album_mid");
        String cover = str(o, "cover");
        String pay = str(o, "pay");
        int seconds = parseInterval(str(o, "interval"));
        if (seconds <= 0) seconds = parseInterval(str(o, "duration"));
        String id = str(o, "id");
        if (mid.isEmpty() && id.isEmpty()) return null;
        return new Song(id, mid, title, artist, album, albumMid, cover, pay, seconds);
    }

    public static Song fromQQ(JSONObject o) {
        if (o == null) return null;
        String mid = str(o, "songmid");
        if (mid.isEmpty()) mid = str(o, "mid");
        String title = str(o, "songname");
        if (title.isEmpty()) title = str(o, "title");
        String artist = joinSingers(o.optJSONArray("singer"));
        if (artist.isEmpty()) artist = str(o, "singer");
        String album = str(o, "albumname");
        String albumMid = str(o, "albummid");
        int seconds = o.optInt("interval", 0);
        String id = str(o, "songid");
        if (mid.isEmpty() && id.isEmpty()) return null;
        // No cover URL is passed: the album mid is the authoritative artwork everywhere.
        return new Song(id, mid, title, artist, album, albumMid, "", "", seconds);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("mid", mid);
            o.put("title", title);
            o.put("artist", artist);
            o.put("album", album);
            o.put("albummid", albumMid);
            o.put("cover", cover);
            o.put("pay", pay);
            o.put("durationSec", durationSec);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static Song fromJson(JSONObject o) {
        if (o == null) return null;
        return new Song(o.optString("id"), o.optString("mid"), o.optString("title"),
                o.optString("artist"), o.optString("album"), o.optString("albummid"),
                o.optString("cover"), o.optString("pay"), o.optInt("durationSec", 0));
    }

    public static String encodeList(List<Song> songs) {
        JSONArray array = new JSONArray();
        if (songs != null) {
            for (Song song : songs) {
                if (song != null) array.put(song.toJson());
            }
        }
        return array.toString();
    }

    public static List<Song> decodeList(String raw) {
        List<Song> songs = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return songs;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                Song song = fromJson(array.optJSONObject(i));
                if (song != null) songs.add(song);
            }
        } catch (Exception ignored) {
        }
        return songs;
    }

    public static String joinSingers(JSONArray array) {
        if (array == null) return "";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String name = str(item, "name");
            if (name.isEmpty()) name = str(item, "title");
            if (!name.isEmpty()) names.add(name);
        }
        return String.join(" / ", names);
    }

    /**
     * Parses VKeys' human readable duration such as "4分29秒" or a plain seconds value.
     */
    public static int parseInterval(String value) {
        if (value == null) return 0;
        String v = value.trim();
        if (v.isEmpty()) return 0;
        try {
            if (v.matches("\\d+")) return Integer.parseInt(v);
        } catch (NumberFormatException ignored) {
            return 0;
        }
        int minutes = 0;
        int seconds = 0;
        java.util.regex.Matcher mm = java.util.regex.Pattern
                .compile("(\\d+)\\s*分").matcher(v);
        if (mm.find()) {
            try {
                minutes = Integer.parseInt(mm.group(1));
            } catch (NumberFormatException ignored) {
                minutes = 0;
            }
        }
        java.util.regex.Matcher ss = java.util.regex.Pattern
                .compile("(\\d+)\\s*秒").matcher(v);
        if (ss.find()) {
            try {
                seconds = Integer.parseInt(ss.group(1));
            } catch (NumberFormatException ignored) {
                seconds = 0;
            }
        }
        return minutes * 60 + seconds;
    }

    /**
     * The id that identifies the recording a source actually served, for a blacklist rule.
     *
     * <p>Deliberately source-aware: B站 is handed a search keyword and picks a video itself, so
     * the song's own {@code mid} says nothing about which upload was played — the source's own
     * last-served BVID does. Every other source resolves the song's catalogue id, so the song
     * carries it. Falling back to {@code mid} keeps the rule meaningful for anything unexpected.</p>
     */
    public static String trackIdForReport(MusicSource source, Song song) {
        if (source instanceof BilibiliMusicSource) {
            String served = ((BilibiliMusicSource) source).lastServedBvid();
            if (served != null && !served.isEmpty()) return served;
        }
        if (source instanceof ShortVideoMusicSource) {
            // The MV actually served is a NetEase MV id, unrelated to the song's catalogue mid.
            // Recording the song mid here made "报错换源" ban nothing and replay the same MV.
            String served = ((ShortVideoMusicSource) source).lastServedMvId();
            if (served != null && !served.isEmpty()) return served;
        }
        if (song == null) return "";
        return !song.mid.isEmpty() ? song.mid : (song.id == null ? "" : song.id);
    }

    public static String str(JSONObject o, String key) {
        String value = o.optString(key, "");
        if (value == null || "null".equalsIgnoreCase(value)) return "";
        return value.trim();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    @Override
    public String toString() {
        return title + " - " + artist;
    }
}
