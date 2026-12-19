package com.vkeys.music;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reads the songs this app downloaded into {@code Download/VKeys/}.
 *
 * <p>That folder is the one {@link AudioDownloader} writes to, so "本地音乐" is literally "the
 * songs you saved from this app". Two lookup paths exist because Android changed where Downloads
 * live:</p>
 *
 * <ul>
 *   <li><b>Android 10+</b>: the files are rows in the {@code Downloads} media collection. Querying
 *       the media store is the only way to read them without asking for a legacy storage
 *       permission the app deliberately does not request.</li>
 *   <li><b>Below 10</b>: the files are ordinary files in the public Downloads directory, so a
 *       plain directory listing is enough.</li>
 * </ul>
 *
 * <p>Metadata is read with {@link MediaMetadataRetriever}, falling back to the file name (which is
 * written as {@code 歌名 - 歌手.扩展名}). A song whose metadata cannot be read is still listed: a
 * file the user can see in a file manager must not silently vanish from the list.</p>
 */
public final class LocalLibrary {
    private static final String TAG = "VKeysLocal";

    /** Folder inside the public Downloads collection. Matches {@link AudioDownloader#SUBDIR}. */
    public static final String SUBDIR = AudioDownloader.SUBDIR;

    private static final String[] AUDIO_EXTENSIONS = {
            ".mp3", ".m4a", ".aac", ".flac", ".ogg", ".wav", ".opus", ".wma",
    };

    private LocalLibrary() {
    }

    /** One file on disk, already turned into something the player and the UI understand. */
    public static final class Entry {
        public final Song song;
        /** {@code file://} or {@code content://} URI to hand to the player. */
        public final String uri;
        public final long sizeBytes;
        public final long modifiedAt;

        Entry(Song song, String uri, long sizeBytes, long modifiedAt) {
            this.song = song;
            this.uri = uri;
            this.sizeBytes = sizeBytes;
            this.modifiedAt = modifiedAt;
        }
    }

    /** Every downloaded song, newest first. Never returns null; an empty list means "none yet". */
    public static List<Entry> scan(Context context) {
        if (context == null) return new ArrayList<>();
        List<Entry> entries;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            entries = scanMediaStore(context);
        } else {
            entries = scanDirectory(context);
        }
        Collections.sort(entries, (a, b) -> Long.compare(b.modifiedAt, a.modifiedAt));
        Log.i(TAG, "local library: " + entries.size() + " file(s) in Download/" + SUBDIR);
        return entries;
    }

    /**
     * Downloads collection, filtered to our own subfolder.
     *
     * <p>{@code RELATIVE_PATH} is stored with a trailing slash ({@code Download/VKeys/}); some
     * ROMs normalise it differently, so the filter checks the folder name rather than the exact
     * string. The {@code LIKE} is a pre-filter, the Java check is the truth.</p>
     */
    private static List<Entry> scanMediaStore(Context context) {
        List<Entry> result = new ArrayList<>();
        Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String[] projection = {
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_MODIFIED,
                MediaStore.Downloads.MIME_TYPE,
                MediaStore.Downloads.RELATIVE_PATH,
        };
        String selection = MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
        String[] args = {"%" + SUBDIR + "%"};
        try (Cursor cursor = context.getContentResolver().query(
                collection, projection, selection, args, null)) {
            if (cursor == null) return result;
            while (cursor.moveToNext()) {
                String name = value(cursor, MediaStore.Downloads.DISPLAY_NAME);
                String folder = value(cursor, MediaStore.Downloads.RELATIVE_PATH);
                if (!folder.contains(SUBDIR)) continue;
                if (!isAudioName(name)) continue;
                long id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID));
                long size = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE));
                long modified = cursor.getLong(
                        cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED));
                Uri uri = android.content.ContentUris.withAppendedId(collection, id);
                // Always the content URI. The absolute path in `_data` looks tempting (MediaPlayer
                // can open a path directly), but under scoped storage an app cannot read
                // Download/ by path at all: on the test device even `ls` of that folder returns
                // "Permission denied" for the app's own uid, while the media store row is owned by
                // the app and opens fine. Handing MediaPlayer the path therefore failed with a
                // player error for every downloaded song; the content URI is the supported route.
                String cover = findSidecarCover(context, name);
                result.add(build(context, uri.toString(), name, size, modified * 1000L, cover));
            }
        } catch (Exception e) {
            Log.w(TAG, "media store query failed: " + e.getMessage());
        }
        return result;
    }

    /**
     * Finds the sidecar cover for an audio row in the Downloads collection.
     *
     * <p>A downloaded song is stored as {@code 歌名 - 歌手.m4a} plus {@code 歌名 - 歌手.jpg}. The
     * collection is queried for the image by display name; the caller converts the returned
     * content URI into something {@link ImageLoader} can fetch.</p>
     *
     * @return a {@code content://} URI for the cover, or "" when there is none
     */
    private static String findSidecarCover(Context context, String audioDisplayName) {
        if (audioDisplayName == null || audioDisplayName.isEmpty()) return "";
        String coverName = AudioDownloader.coverFileName(audioDisplayName);
        if (coverName.isEmpty()) return "";
        String found = queryCover(context, coverName);
        if (!found.isEmpty()) return found;
        // A duplicate download is stored by DownloadManager as "歌名 - 歌手 (1).mp3" while its
        // cover kept the original name. Retry without the collision suffix so the pair still
        // matches instead of showing a placeholder.
        String plain = audioDisplayName.replaceFirst(" \\(\\d+\\)(\\.[^.]+)$", "$1");
        if (!plain.equals(audioDisplayName)) {
            return queryCover(context, AudioDownloader.coverFileName(plain));
        }
        return "";
    }

    /** One lookup for an exact sidecar file name inside our own Downloads subfolder. */
    private static String queryCover(Context context, String coverName) {
        if (coverName == null || coverName.isEmpty()) return "";
        try (Cursor cursor = context.getContentResolver().query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME,
                        MediaStore.Downloads.RELATIVE_PATH},
                MediaStore.Downloads.DISPLAY_NAME + " = ?", new String[]{coverName}, null)) {
            if (cursor == null) return "";
            while (cursor.moveToNext()) {
                String folder = value(cursor, MediaStore.Downloads.RELATIVE_PATH);
                if (!folder.contains(SUBDIR)) continue;
                long id = cursor.getLong(
                        cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID));
                return android.content.ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, id).toString();
            }
        } catch (Exception e) {
            Log.i(TAG, "sidecar cover lookup failed for " + coverName + ": " + e.getMessage());
        }
        return "";
    }

    /** Pre-Q: the public Downloads directory is an ordinary readable path. */
    private static List<Entry> scanDirectory(Context context) {
        List<Entry> result = new ArrayList<>();
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), SUBDIR);
        File[] files = dir.listFiles();
        if (files == null) return result;
        for (File file : files) {
            if (!file.isFile()) continue;
            if (!isAudioName(file.getName())) continue;
            // Pre-Q the artwork sits in the same folder as a plainly named file.
            File coverFile = new File(dir, AudioDownloader.coverFileName(file.getName()));
            String cover = coverFile.isFile()
                    ? Uri.fromFile(coverFile).toString() : "";
            result.add(build(context, Uri.fromFile(file).toString(), file.getName(),
                    file.length(), file.lastModified(), cover));
        }
        return result;
    }

    /**
     * Turns one file into an {@link Entry}.
     *
     * <p>Title/artist come from the tags when the file has them, otherwise from the name this app
     * wrote it under ({@code 歌名 - 歌手.ext}). Duration matters too: it feeds the progress bar
     * before the player is ready.</p>
     */
    private static Entry build(Context context, String uri, String fileName, long size,
                               long modifiedAt) {
        return build(context, uri, fileName, size, modifiedAt, "");
    }

    /**
     * Turns one file into an {@link Entry}.
     *
     * @param coverUri sidecar artwork for this file (the downloader writes {@code 歌名 - 歌手.jpg}
     *                 next to {@code 歌名 - 歌手.m4a}); "" when there is none
     */
    private static Entry build(Context context, String uri, String fileName, long size,
                               long modifiedAt, String coverUri) {
        String title = stripExtension(fileName);
        String artist = "";
        int durationSec = 0;
        String cover = coverUri == null ? "" : coverUri;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(uri.startsWith("content://") && context != null
                    ? context : null, Uri.parse(uri));
            String tagTitle = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_TITLE);
            String tagArtist = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String duration = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (tagTitle != null && !tagTitle.trim().isEmpty()) title = tagTitle.trim();
            if (tagArtist != null && !tagArtist.trim().isEmpty()) artist = tagArtist.trim();
            if (duration != null) {
                try {
                    durationSec = Integer.parseInt(duration.trim()) / 1000;
                } catch (NumberFormatException ignored) {
                }
            }
            // No sidecar JPEG: fall back to the artwork inside the container. Files brought from
            // elsewhere keep their album cover in the tags, never beside the audio, so without
            // this every such song showed a generated placeholder instead of its real cover.
            if (cover.isEmpty()) {
                cover = embeddedCover(context, retriever, fileName + "|" + size);
            }
        } catch (Exception e) {
            Log.w(TAG, "metadata unavailable for " + fileName + ": " + e.getMessage());
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
        if (artist.isEmpty()) {
            // "歌名 - 歌手.ext" is exactly what this app writes; recover the split from it.
            int dash = title.lastIndexOf(" - ");
            if (dash > 0) {
                artist = title.substring(dash + 3).trim();
                title = title.substring(0, dash).trim();
            }
        }
        // The artwork travels as the song's cover, so the row, the player and the mini player all
        // show the real album image instead of a generated placeholder.
        Song song = Song.fromLocalFile(uri, title,
                artist.isEmpty() ? "本地文件" : artist, durationSec, cover);
        return new Entry(song, uri, size, modifiedAt);
    }

    /**
     * Extracts the picture embedded in the audio container (ID3 APIC, FLAC picture).
     *
     * <p>The bytes are written once into the app cache and handed back as a {@code file://} URI,
     * because that is what {@link ImageLoader} and the media session already know how to read. The
     * cache name is derived from the file name and size, so a re-downloaded song refreshes its art
     * instead of showing the previous file's cover.</p>
     *
     * @return a {@code file://} URI, or "" when the file carries no artwork
     */
    private static String embeddedCover(Context context, MediaMetadataRetriever retriever,
                                        String key) {
        if (context == null || retriever == null) return "";
        try {
            byte[] picture = retriever.getEmbeddedPicture();
            if (picture == null || picture.length == 0) return "";
            File dir = new File(context.getCacheDir(), "local-art");
            if (!dir.isDirectory() && !dir.mkdirs()) return "";
            File out = new File(dir, Integer.toHexString((key == null ? "" : key).hashCode())
                    + ".img");
            if (out.isFile() && out.length() > 0) return Uri.fromFile(out).toString();
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(out)) {
                output.write(picture);
            }
            Log.i(TAG, "embedded cover extracted: " + key + " (" + picture.length + " bytes)");
            return Uri.fromFile(out).toString();
        } catch (Throwable e) {
            Log.i(TAG, "no embedded cover for " + key + ": " + e.getMessage());
            return "";
        }
    }

    private static String value(Cursor cursor, String column) {
        int index = cursor.getColumnIndex(column);
        if (index < 0) return "";
        String text = cursor.getString(index);
        return text == null ? "" : text;
    }

    /**
     * 删除一首本地歌曲文件及其同名封面。
     *
     * @return true 当音频确实被删掉；失败（文件不存在 / 被系统拒绝）返回 false
     */
    public static boolean delete(Context context, Entry entry) {
        if (context == null || entry == null) return false;
        boolean ok = deleteUri(context, entry.uri);
        if (ok && entry.song != null) {
            String cover = entry.song.cover;
            if (cover != null && !cover.isEmpty()) deleteUri(context, cover);
        }
        Log.i(TAG, "delete local " + entry.uri + " -> " + ok);
        return ok;
    }

    private static boolean deleteUri(Context context, String uri) {
        if (uri == null || uri.isEmpty()) return false;
        try {
            Uri u = Uri.parse(uri);
            String scheme = u.getScheme();
            if ("content".equals(scheme)) {
                return context.getContentResolver().delete(u, null, null) > 0;
            }
            if ("file".equals(scheme)) {
                File f = new File(u.getPath() == null ? "" : u.getPath());
                return f.isFile() && f.delete();
            }
            if (uri.startsWith("/")) {
                File f = new File(uri);
                return f.isFile() && f.delete();
            }
        } catch (Exception e) {
            Log.w(TAG, "delete failed for " + uri + ": " + e.getMessage());
        }
        return false;
    }

    static boolean isAudioName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        for (String ext : AUDIO_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    static String stripExtension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** {@code 12.3 MB} for the row's secondary text. */
    public static String sizeLabel(long bytes) {
        if (bytes <= 0) return "";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1) return String.format(java.util.Locale.ROOT, "%.1f MB", mb);
        return String.format(java.util.Locale.ROOT, "%d KB", Math.max(1, bytes / 1024));
    }
}
