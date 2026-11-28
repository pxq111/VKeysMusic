package com.vkeys.music;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Downloads the stream that is currently playing into {@code Download/VKeys/}.
 *
 * <p>Two engines, on purpose:</p>
 * <ul>
 *   <li><b>DownloadManager</b> is preferred whenever the stream can be fetched with plain HTTP
 *       headers. It survives the app being killed, shows progress in the notification shade (which
 *       is the feedback the user asked for) and writes into the public Downloads collection the
 *       way the OS intends.</li>
 *   <li><b>OkHttp</b> is the fallback for the cases DownloadManager cannot express on this
 *       Android version: a loopback URL (Bilibili is proxied through {@code 127.0.0.1}, and
 *       DownloadManager refuses or mangles loopback/subpath requests on some ROMs) or a header
 *       set the manager does not support. The file is then written by hand into the same folder
 *       through the media store.</li>
 * </ul>
 *
 * <p>Storage: Android 10+ uses the public {@code Download} collection, which needs no permission
 * at all. Pre-Q falls back to the classic {@code WRITE_EXTERNAL_STORAGE} write. Nothing here ever
 * touches app-private storage, so the file is visible in a file manager immediately.</p>
 */
public final class AudioDownloader {
    private static final String TAG = "VKeysDownload";
    public static final String SUBDIR = "VKeys";

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "vkeys-download");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private AudioDownloader() {
    }

    /** What happened, so the caller can phrase one Toast correctly. */
    public enum Result { QUEUED, SAVED, NO_STREAM, FAILED }

    public interface Callback {
        void onResult(Result result, String message);
    }

    /**
     * Starts a download for one prepared stream.
     *
     * @param url     the resolved, currently-playing stream URL
     * @param song    the song it belongs to (used for the file name)
     * @param headers the headers the stream needs (Referer, Cookie, Icy-MetaData ...)
     * @param hint    the source's own label for the container, e.g. "m4a" from the URL
     */
    public static void download(final Activity activity, final String url, final Song song,
                                final Map<String, String> headers, final Callback callback) {
        if (activity == null || song == null || url == null || url.trim().isEmpty()) {
            finish(callback, Result.NO_STREAM, "暂无可下载的音源");
            return;
        }
        final String cleanUrl = url.trim();
        final String fileName = fileNameFor(song, cleanUrl);
        final String mime = mimeFor(cleanUrl);
        Log.i(TAG, "download '" + song.title + "' -> " + fileName
                + " (" + mime + ") from " + shortUrl(cleanUrl));

        // The cover travels with the audio, under the same base name plus ".jpg". That pairing is
        // the whole reason a downloaded file can look like a real song later: local files carry no
        // embedded artwork (this app never rewrites containers), so LocalLibrary simply looks for
        // "歌名 - 歌手.jpg" beside "歌名 - 歌手.m4a". Best effort: a failed cover must never fail
        // the download itself.
        final String coverUrl = song.cover;
        final boolean wantCover = coverUrl != null && !coverUrl.trim().isEmpty();
        final String coverName = coverFileName(fileName);

        // A loopback URL means the stream lives behind LocalStreamProxy, which only exists in this
        // process; DownloadManager would fetch into a dead socket the moment the proxy moved.
        boolean loopback = cleanUrl.contains("127.0.0.1") || cleanUrl.contains("localhost");
        if (!loopback && canUseDownloadManager(activity)) {
            try {
                enqueueWithDownloadManager(activity, cleanUrl, fileName, mime, headers);
                // The manager runs out of process, so the cover is fetched here in parallel. It is
                // a small JPEG and lands long before the audio does, so by the time the user opens
                // 本地音乐 the pair is complete.
                if (wantCover) {
                    POOL.execute(() -> saveCover(activity, coverUrl.trim(), coverName));
                }
                finish(callback, Result.QUEUED, "已加入下载队列，请在通知栏查看");
                return;
            } catch (Exception e) {
                // Fall through to the manual path rather than failing the user's action.
                Log.w(TAG, "DownloadManager refused, falling back: " + e.getMessage());
            }
        }
        finish(callback, Result.QUEUED, "正在下载…");
        POOL.execute(() -> {
            String error = fetchToDownloads(activity, cleanUrl, fileName, mime, headers);
            if (error == null) {
                if (wantCover) saveCover(activity, coverUrl.trim(), coverName);
                finish(callback, Result.SAVED, "已保存到 Download/" + SUBDIR + "/" + fileName);
            } else {
                finish(callback, Result.FAILED, "下载失败，请尝试换源后重试");
                Log.w(TAG, "manual download failed: " + error);
            }
        });
    }

    // ---------------------------------------------------------------------------------
    // Cover sidecar
    // ---------------------------------------------------------------------------------

    /**
     * {@code 歌名 - 歌手.m4a} -> {@code 歌名 - 歌手.jpg}. Same base name, different extension: that
     * is the contract {@link LocalLibrary} relies on to find artwork for a downloaded file.
     */
    static String coverFileName(String audioFileName) {
        if (audioFileName == null) return "";
        int dot = audioFileName.lastIndexOf('.');
        String base = dot > 0 ? audioFileName.substring(0, dot) : audioFileName;
        return base + ".jpg";
    }

    /**
     * Downloads the album cover next to the audio file. Best effort by design.
     *
     * <p>Writing a picture <em>into</em> the M4A/MP3 container would need format-specific tag
     * surgery per container, which is exactly the kind of code that corrupts files. A sidecar JPEG
     * is a plain file copy: no parser, no risk, and every file manager shows it as the song's
     * artwork because it shares the name.</p>
     *
     * @return true when a cover file was written
     */
    static boolean saveCover(Context context, String coverUrl, String coverFileName) {
        if (coverUrl == null || coverUrl.isEmpty() || coverFileName == null
                || coverFileName.isEmpty()) {
            return false;
        }
        try {
            // The CDN answers the artwork to a normal image request; the stream headers are for the
            // audio host and some of them (Icy-MetaData) make an image request fail.
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                    new java.net.URL(coverUrl).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.setRequestProperty("Accept", "image/*");
            conn.setRequestProperty("Referer", Http.QQ_REFERER);
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) {
                Log.w(TAG, "cover HTTP " + conn.getResponseCode() + " for " + coverFileName);
                return false;
            }
            try (java.io.InputStream input = conn.getInputStream()) {
                String written = writeToDownloads(context, input, coverFileName, "image/jpeg");
                if (written != null) {
                    Log.w(TAG, "cover write failed: " + written);
                    return false;
                }
            } finally {
                conn.disconnect();
            }
            Log.i(TAG, "cover saved: " + coverFileName);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "cover download failed: " + e.getMessage());
            return false;
        }
    }

    // ---------------------------------------------------------------------------------
    // DownloadManager path
    // ---------------------------------------------------------------------------------

    private static boolean canUseDownloadManager(Context context) {
        // The loopback proxy only exists in-process, so the manager is never right for it.
        return context.checkSelfPermission(android.Manifest.permission.INTERNET)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private static void enqueueWithDownloadManager(Activity activity, String url, String fileName,
                                                   String mime, Map<String, String> headers) {
        DownloadManager manager =
                (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) throw new IllegalStateException("no DownloadManager");

        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
        request.setTitle(fileName);
        request.setDescription("VKeys 音乐");
        request.setMimeType(mime);
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setAllowedOverMetered(true);
        request.setAllowedOverRoaming(false);
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                SUBDIR + "/" + fileName);
        // Only the headers the stream actually needs; DownloadManager rejects a few of ours.
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                String key = header.getKey();
                if (key == null || header.getValue() == null) continue;
                String lower = key.toLowerCase(Locale.ROOT);
                if (lower.equals("cookie") || lower.equals("referer")
                        || lower.equals("user-agent") || lower.equals("origin")) {
                    try {
                        request.addRequestHeader(key, header.getValue());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        try {
            manager.enqueue(request);
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
        Log.i(TAG, "enqueued with DownloadManager: " + fileName);
    }

    // ---------------------------------------------------------------------------------
    // Manual path (loopback / manager refused)
    // ---------------------------------------------------------------------------------

    /**
     * Streams the URL into the public Downloads folder through the media store.
     *
     * @return null on success, or a short reason on failure
     */
    private static String fetchToDownloads(Context context, String url, String fileName,
                                           String mime, Map<String, String> headers) {
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
        Request.Builder builder = new Request.Builder().url(url).get();
        // The bytes behind the stream need the same identity as playback did, or the CDN answers
        // 403: this is the most common cause of a "download failed" on a link that plays fine.
        builder.header("User-Agent", Http.UA);
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() == null || header.getValue() == null) continue;
                try {
                    builder.header(header.getKey(), header.getValue());
                } catch (Exception ignored) {
                }
            }
        }
        try (Response response = client.newCall(builder.build()).execute()) {
            if (!response.isSuccessful()) return "HTTP " + response.code();
            ResponseBody body = response.body();
            if (body == null) return "empty body";
            try (InputStream input = body.byteStream()) {
                return writeToDownloads(context, input, fileName, mime);
            }
        } catch (Exception e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    private static String writeToDownloads(Context context, InputStream input, String fileName,
                                           String mime) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime);
            values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + SUBDIR);
            // IS_PENDING keeps the half-written file invisible to other apps and to the scanner.
            values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
            android.content.ContentResolver resolver = context.getContentResolver();
            Uri target = resolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (target == null) return "media store insert failed";
            try {
                try (java.io.OutputStream output = resolver.openOutputStream(target)) {
                    if (output == null) return "cannot open output";
                    copy(input, output);
                }
            } catch (Exception e) {
                // A half-written pending row would leave a ghost entry in Downloads; drop it.
                try {
                    resolver.delete(target, null, null);
                } catch (Exception ignored) {
                }
                return "write failed: " + e.getClass().getSimpleName()
                        + ": " + e.getMessage();
            }
            values.clear();
            values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(target, values, null, null);
            Log.i(TAG, "saved via media store: " + fileName);
            return null;
        }
        // Pre-Q: the legacy public folder plus the storage permission declared in the manifest.
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), SUBDIR);
        if (!dir.exists() && !dir.mkdirs()) return "cannot create " + dir;
        File file = new File(dir, fileName);
        try (java.io.OutputStream output = new FileOutputStream(file)) {
            copy(input, output);
        } catch (Exception e) {
            return "write failed: " + e.getMessage();
        }
        Log.i(TAG, "saved to " + file.getAbsolutePath());
        return null;
    }

    private static void copy(InputStream input, java.io.OutputStream output) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
        output.flush();
    }

    // ---------------------------------------------------------------------------------
    // Naming
    // ---------------------------------------------------------------------------------

    /**
     * {@code 歌名 - 歌手.m4a}, with everything the file system cannot hold stripped out.
     *
     * <p>The extension follows the stream: a Kuwo/AAC link is {@code .m4a}, a NetEase/Kugou mp3
     * link is {@code .mp3}. When the URL carries no extension the container is inferred from the
     * path the sources actually use, defaulting to m4a (the dominant format here).</p>
     */
    static String fileNameFor(Song song, String url) {
        String title = song == null ? "未命名" : song.title;
        String artist = song == null ? "" : SongMatch.mainArtist(song.artist);
        String base = artist.isEmpty() ? title : title + " - " + artist;
        base = sanitize(base);
        if (base.length() > 90) base = base.substring(0, 90).trim();
        if (base.isEmpty()) base = "VKeys-" + System.currentTimeMillis();
        return base + "." + extensionFor(url);
    }

    private static String sanitize(String value) {
        if (value == null) return "";
        // No path separators, no characters Windows/Android reject, no collapsing of spaces.
        String out = value.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", " ").trim();
        return out.replaceAll("\\s+", " ");
    }

    static String extensionFor(String url) {
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        int query = lower.indexOf('?');
        String path = query >= 0 ? lower.substring(0, query) : lower;
        if (path.endsWith(".mp3")) return "mp3";
        if (path.endsWith(".m4a")) return "m4a";
        if (path.endsWith(".aac")) return "aac";
        if (path.endsWith(".flac")) return "flac";
        if (path.endsWith(".ogg")) return "ogg";
        if (path.endsWith(".wav")) return "wav";
        // Signed CDN links often hide the extension behind a path segment (".../trackmedia/..").
        if (path.contains("trackmedia") || path.contains("m4a") || path.contains("aac")) {
            return "m4a";
        }
        return "mp3";
    }

    static String mimeFor(String url) {
        switch (extensionFor(url)) {
            case "m4a":
            case "aac":
                return "audio/mp4";
            case "flac":
                return "audio/flac";
            case "ogg":
                return "audio/ogg";
            case "wav":
                return "audio/wav";
            default:
                return "audio/mpeg";
        }
    }

    private static String shortUrl(String url) {
        return url.length() > 70 ? url.substring(0, 70) + "…" : url;
    }

    private static void finish(final Callback callback, final Result result, final String message) {
        if (callback == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(
                () -> callback.onResult(result, message));
    }
}
