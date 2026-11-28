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
            entries = scanDirectory();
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
                // Prefer the real absolute path: MediaPlayer.setDataSource(path) is the fastest,
                // most reliable source type it has, and it is what the user expects ("it is
                // already a file, just open it"). The content URI is only a fallback for rows whose
                // data column is unavailable (some scoped-storage configurations).
                String dataPath = absolutePath(context, uri);
                String cover = findSidecarCover(context, name);
                if (dataPath != null && new File(dataPath).canRead()) {
                    result.add(build(context, Uri.fromFile(new File(dataPath)).toString(), name,
                            size, modified * 1000L, cover));
                } else {
                    result.add(build(context, uri.toString(), name, size, modified * 1000L, cover));
                }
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

    /**
     * Resolves the on-disk path of a Downloads row, or {@code null} when it cannot be read.
     *
     * <p>{@code _data} is the canonical column for this; on Android 10+ it is populated read-only
     * for files the app can already see. It is queried defensively because some ROMs gate it.</p>
     */
    private static String absolutePath(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DATA}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(MediaStore.MediaColumns.DATA);
                if (index >= 0) {
                    String path = cursor.getString(index);
                    if (path != null && !path.trim().isEmpty()) return path;
                }
            }
        } catch (Exception e) {
            Log.i(TAG, "no absolute path for " + uri + ": " + e.getMessage());
        }
        return null;
    }

    /** Pre-Q: the public Downloads directory is an ordinary readable path. */
    private static List<Entry> scanDirectory() {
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
            result.add(build(null, Uri.fromFile(file).toString(), file.getName(),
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
        // The sidecar artwork travels as the song's cover, so the row, the player and the mini
        // player all show the real album image instead of a generated placeholder.
        Song song = Song.fromLocalFile(uri, title,
                artist.isEmpty() ? "本地文件" : artist, durationSec, coverUri);
        return new Entry(song, uri, size, modifiedAt);
    }

    private static String value(Cursor cursor, String column) {
        int index = cursor.getColumnIndex(column);
        if (index < 0) return "";
        String text = cursor.getString(index);
        return text == null ? "" : text;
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
