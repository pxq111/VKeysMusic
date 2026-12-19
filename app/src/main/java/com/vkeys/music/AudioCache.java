package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地音频缓存：播放成功后把流写入应用私有目录，下次播放同一首歌直接读本地文件。
 *
 * <p>之前只有封面图有磁盘缓存，音频每次都要重新解析音源 + 连 CDN 缓冲，重开同一首歌会卡顿。
 * 现在按总预算 {@link #MAX_BYTES}（300MB，足够 30 首以上中等/高码率歌曲）做 LRU 淘汰：
 * 超出预算时删掉最久未使用的条目；单个文件超 {@link #MAX_ENTRY_BYTES} 的无损/视频流不缓存。</p>
 */
final class AudioCache {
    private static final String TAG = "VKeysAudioCache";
    private static final String DIR = "audio-cache";
    /** 缓存总预算：300MB ≈ 30 首左右 4 分钟 320kbps 歌曲。 */
    static final long MAX_BYTES = 300L * 1024L * 1024L;
    /** 单文件上限；超出的多为 FLAC/视频流，占用太大不缓存。 */
    private static final long MAX_ENTRY_BYTES = 30L * 1024L * 1024L;

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "vkeys-audio-cache");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final java.util.Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    private AudioCache() {
    }

    private static File dir(Context context) {
        return new File(context.getApplicationContext().getCacheDir(), DIR);
    }

    /** 已缓存的本地音频绝对路径；未命中返回 null。会更新 lastModified 用于 LRU。 */
    static String cachedPathFor(Context context, Song song) {
        if (context == null || song == null) return null;
        String key = RouteCache.keyOf(song);
        if (key == null || key.isEmpty()) return null;
        File f = find(context, hash(key));
        if (f == null) return null;
        try {
            f.setLastModified(System.currentTimeMillis());
        } catch (Exception ignored) {
        }
        return f.getAbsolutePath();
    }

    private static File find(Context context, String base) {
        File dir = dir(context);
        if (!dir.isDirectory()) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith(base + ".") && !n.endsWith(".part") && f.isFile() && f.length() > 0) {
                return f;
            }
        }
        return null;
    }

    /** 播放成功后异步落盘。本地文件/已缓存/正在下载的会直接跳过。 */
    static void storeAsync(final Context context, final Song song, final String url,
                           final Map<String, String> headers) {
        if (context == null || song == null || url == null) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        final String key = RouteCache.keyOf(song);
        if (key == null || key.isEmpty()) return;
        if (!IN_FLIGHT.add(key)) return;
        final Context app = context.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String base = hash(key);
                    if (find(app, base) != null) return;
                    File dir = dir(app);
                    if (!dir.isDirectory() && !dir.mkdirs()) return;
                    File part = new File(dir, base + ".part");
                    long written = download(url, headers, part);
                    if (written <= 0 || written > MAX_ENTRY_BYTES) {
                        //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        Log.i(TAG, "skip caching '" + song.title + "' size=" + written);
                        return;
                    }
                    String ext = AudioDownloader.extensionFor(url);
                    File out = new File(dir, base + "." + ext);
                    if (!part.renameTo(out)) {
                        //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        return;
                    }
                    out.setLastModified(System.currentTimeMillis());
                    Log.i(TAG, "cached '" + song.title + "' -> " + out.getName()
                            + " " + out.length() + " bytes");
                    prune(app);
                } catch (Exception e) {
                    Log.w(TAG, "cache store failed for " + song.title + ": " + e.getMessage());
                } finally {
                    IN_FLIGHT.remove(key);
                }
            }
        });
    }

    private static long download(String url, Map<String, String> headers, File part)
            throws Exception {
        HttpURLConnection conn = null;
        InputStream input = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", Http.UA);
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        conn.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return 0;
            input = conn.getInputStream();
            long total = 0;
            byte[] buf = new byte[64 * 1024];
            try (OutputStream out = new FileOutputStream(part)) {
                int n;
                while ((n = input.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_ENTRY_BYTES) return total;
                    out.write(buf, 0, n);
                }
            }
            return total;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (Exception ignored) {
                }
            }
            if (conn != null) conn.disconnect();
        }
    }

    /** 超出总预算时按最久未使用（lastModified 最旧）淘汰。 */
    private static void prune(Context context) {
        File dir = dir(context);
        File[] files = dir.listFiles();
        if (files == null) return;
        List<File> sorted = new ArrayList<>();
        long total = 0;
        for (File f : files) {
            if (!f.isFile() || f.getName().endsWith(".part")) continue;
            sorted.add(f);
            total += f.length();
        }
        if (total <= MAX_BYTES) return;
        sorted.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : sorted) {
            if (total <= MAX_BYTES) break;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }

    static long totalBytes(Context context) {
        File[] files = dir(context).listFiles();
        if (files == null) return 0;
        long total = 0;
        for (File f : files) {
            if (f.isFile() && !f.getName().endsWith(".part")) total += f.length();
        }
        return total;
    }

    static int count(Context context) {
        File[] files = dir(context).listFiles();
        if (files == null) return 0;
        int count = 0;
        for (File f : files) {
            if (f.isFile() && !f.getName().endsWith(".part")) count++;
        }
        return count;
    }

    static void clear(Context context) {
        File[] files = dir(context).listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isFile() && !f.delete()) {
                Log.w(TAG, "failed to delete " + f.getName());
            }
        }
    }

    private static String hash(String key) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(key.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format(java.util.Locale.ROOT, "%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(key.hashCode());
        }
    }
}
