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
 * 本地音频缓存：播放成功后把流写入应用私有目录，下次播放同一首歌先用它立刻出声。
 *
 * <p>缓存只作"替代起播"：高音质的流（码率高于 192kbps 或体积偏大）先用
 * {@link AudioCompressor} 压成 AAC 128kbps 的 m4a 再缓存，低音质的小文件直接原样缓存；
 * 播放时缓存先出声，同时照常解析音源，高音质流就绪后无缝接管（见 PlaybackService）。
 * 总预算 {@link #MAX_BYTES}（300MB，约 30 首以上），超出按 LRU 淘汰最久未用的条目。</p>
 */
final class AudioCache {
    private static final String TAG = "VKeysAudioCache";
    private static final String DIR = "audio-cache";
    /** 缓存总预算：300MB ≈ 30 首左右 4 分钟 128kbps 缓存歌曲。 */
    static final long MAX_BYTES = 300L * 1024L * 1024L;
    /** 未压缩单文件上限；压缩失败时超过它的无损/视频流不缓存。 */
    private static final long MAX_ENTRY_BYTES = 30L * 1024L * 1024L;
    /** 下载上限：无损/高码率也要先下完才能压缩，给足空间；超出的直接放弃。 */
    private static final long MAX_DOWNLOAD_BYTES = 80L * 1024L * 1024L;
    /** 码率高于此值才压缩成 AAC 128kbps；低于它的（如 128k m4a）直接原样缓存。 */
    private static final long DIRECT_KBPS = 192L;
    /** 时长未知时，靠体积判断是否值得压缩。 */
    private static final long UNKNOWN_DURATION_COMPRESS_BYTES = 6L * 1024L * 1024L;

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
            if (n.startsWith(base + ".") && !n.endsWith(".part") && !n.endsWith(".meta")
                    && f.isFile() && f.length() > 0) {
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
                    long written = download(url, headers, part, MAX_DOWNLOAD_BYTES);
                    if (written <= 0 || written > MAX_DOWNLOAD_BYTES) {
                        //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        Log.i(TAG, "skip caching '" + song.title + "' size=" + written);
                        return;
                    }
                    // 高音质（文件大/码率高）先压缩成小体积 AAC 再缓存；低音质直接原样缓存。
                    final boolean compress = shouldCompress(written, song);
                    File source = part;
                    String ext = AudioDownloader.extensionFor(url);
                    if (compress) {
                        File squeezed = new File(dir, base + ".squeezed.part");
                        boolean ok = AudioCompressor.compress(part, squeezed,
                                AudioCompressor.DEFAULT_BITRATE);
                        if (ok && squeezed.length() > 0 && squeezed.length() < written) {
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                            source = squeezed;
                            ext = "m4a";
                            Log.i(TAG, "compressed '" + song.title + "' " + written
                                    + " -> " + squeezed.length() + " bytes");
                        } else {
                            // Compression unavailable: keep the original only if it fits.
                            //noinspection ResultOfMethodCallIgnored
                            squeezed.delete();
                            if (written > MAX_ENTRY_BYTES) {
                                //noinspection ResultOfMethodCallIgnored
                                part.delete();
                                Log.i(TAG, "skip caching '" + song.title
                                        + "': transcode failed and raw is too large");
                                return;
                            }
                        }
                    }
                    // Replace any older copy of the same song so a better source refreshes it.
                    File[] existing = dir.listFiles();
                    if (existing != null) {
                        for (File f : existing) {
                            if (f != null && f != source && f.getName().startsWith(base + ".")) {
                                //noinspection ResultOfMethodCallIgnored
                                f.delete();
                            }
                        }
                    }
                    File out = new File(dir, base + "." + ext);
                    if (!source.renameTo(out)) {
                        //noinspection ResultOfMethodCallIgnored
                        source.delete();
                        return;
                    }
                    out.setLastModified(System.currentTimeMillis());
                    Log.i(TAG, "cached '" + song.title + "' -> " + out.getName()
                            + " " + out.length() + " bytes"
                            + (compress ? " (compressed)" : " (direct)"));
                    // 离线分析响度增益与有效首尾，写入 sidecar，供播放层套用。
                    LoudnessMeter.Analysis a = LoudnessMeter.analyze(out);
                    writeMeta(app, base, a);
                    prune(app);
                } catch (Exception e) {
                    Log.w(TAG, "cache store failed for " + song.title + ": " + e.getMessage());
                } finally {
                    IN_FLIGHT.remove(key);
                }
            }
        });
    }

    /**
     * 是否值得压缩：码率高于 {@link #DIRECT_KBPS}（或有声书/短视频这类时长未知但体积偏大）
     * 才重编码；码率本就很低的小文件原样缓存，省去转码耗时。
     */
    private static boolean shouldCompress(long bytes, Song song) {
        long durationMs = song == null ? 0L : song.durationSec * 1000L;
        if (durationMs > 30000L) {
            long kbps = bytes * 8L / durationMs; // bits per ms == kbps
            return kbps > DIRECT_KBPS;
        }
        return bytes > UNKNOWN_DURATION_COMPRESS_BYTES;
    }

    private static long download(String url, Map<String, String> headers, File part,
                                 long maxBytes) throws Exception {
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
                    if (total > maxBytes) return total;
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
            if (!f.isFile() || f.getName().endsWith(".part") || f.getName().endsWith(".meta")) continue;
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
            if (f.isFile() && !f.getName().endsWith(".part") && !f.getName().endsWith(".meta")) {
                total += f.length();
            }
        }
        return total;
    }

    static int count(Context context) {
        File[] files = dir(context).listFiles();
        if (files == null) return 0;
        int count = 0;
        for (File f : files) {
            if (f.isFile() && !f.getName().endsWith(".part") && !f.getName().endsWith(".meta")) count++;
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

    // ---- 离线响度 / 有效首尾元数据 ------------------------------------------------

    private static File metaFile(Context context, String base) {
        return new File(dir(context), base + ".meta");
    }

    private static void writeMeta(Context context, String base, LoudnessMeter.Analysis a) {
        if (a == null) return;
        try {
            File f = metaFile(context, base);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            try (OutputStream out = new FileOutputStream(f)) {
                String text = String.format(java.util.Locale.ROOT, "%.4f|%d|%d|%d",
                        a.gain, a.headMs, a.tailMs, a.autoEq);
                out.write(text.getBytes("UTF-8"));
            }
        } catch (Exception e) {
            Log.w(TAG, "write meta failed: " + e.getMessage());
        }
    }

    private static String[] readMeta(Context context, String base) {
        File f = metaFile(context, base);
        if (!f.isFile()) return null;
        try {
            byte[] bytes = new byte[(int) Math.min(f.length(), 1024L)];
            java.io.InputStream in = new java.io.FileInputStream(f);
            try {
                int n = in.read(bytes);
                if (n <= 0) return null;
                return new String(bytes, 0, n, "UTF-8").trim().split("\\|");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** 缓存歌曲的响度增益；无元数据或异常时返回 1（中性）。 */
    static float gainFor(Context context, Song song) {
        if (context == null || song == null) return 1f;
        String key = RouteCache.keyOf(song);
        if (key == null || key.isEmpty()) return 1f;
        String[] p = readMeta(context, hash(key));
        if (p == null || p.length < 1) return 1f;
        try {
            float g = Float.parseFloat(p[0]);
            return g > 0 ? g : 1f;
        } catch (Exception e) {
            return 1f;
        }
    }

    /** 缓存歌曲的有效结尾（毫秒）；无元数据时返回 -1（表示按文件时长处理）。 */
    static int effectiveEndMs(Context context, Song song) {
        if (context == null || song == null) return -1;
        String key = RouteCache.keyOf(song);
        if (key == null || key.isEmpty()) return -1;
        String[] p = readMeta(context, hash(key));
        if (p == null || p.length < 3) return -1;
        try {
            return Integer.parseInt(p[2]);
        } catch (Exception e) {
            return -1;
        }
    }

    /** 缓存歌曲按声学画像推荐的 EQ 预设；无画像返回 -1。 */
    static int autoEqFor(Context context, Song song) {
        if (context == null || song == null) return -1;
        String key = RouteCache.keyOf(song);
        if (key == null || key.isEmpty()) return -1;
        String[] p = readMeta(context, hash(key));
        if (p == null || p.length < 4) return -1;
        try {
            return Integer.parseInt(p[3]);
        } catch (Exception e) {
            return -1;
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
