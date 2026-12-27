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
import java.util.concurrent.ThreadPoolExecutor;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Collections;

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
    private static final long MAX_ENTRY_BYTES = 40L * 1024L * 1024L;
    /** 下载上限：无损/高码率也要先下完才能压缩，给足空间；超出的直接放弃。 */
    private static final long MAX_DOWNLOAD_BYTES = 80L * 1024L * 1024L;
    /** 码率高于此值才压缩成 AAC 128kbps；低于它的（如 128k m4a）直接原样缓存。 */
    private static final long DIRECT_KBPS = 192L;
    /** 时长未知时，靠体积判断是否值得压缩。 */
    private static final long UNKNOWN_DURATION_COMPRESS_BYTES = 6L * 1024L * 1024L;

    private static final ThreadPoolExecutor DOWNLOAD_POOL = (ThreadPoolExecutor) Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "vkeys-audio-dl");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final java.util.concurrent.ExecutorService TRANSCODE_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "vkeys-audio-transcode");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final java.util.Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final Map<String, Runnable> PENDING_RUNNABLES = Collections.synchronizedMap(new LinkedHashMap<String, Runnable>());
    private static volatile long lastOrphanCleanAt = 0L;
    private static final long SINGLE_TRANSCODE_BUDGET_MS = 45L * 1000L;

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
                    && !n.endsWith(".songinfo") && f.isFile() && f.length() > 0) {
                return f;
            }
        }
        return null;
    }

    /** 并发下载 + 独立限时转码；队列只保留最近 10 个未开始任务，快速切歌不堵死。 */
    static void storeAsync(final Context context, final Song song, final String url,
                           final Map<String, String> headers) {
        if (context == null || song == null || url == null) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        final String key = RouteCache.keyOf(song);
        if (key == null || key.isEmpty()) return;
        if (find(context.getApplicationContext(), hash(key)) != null) return;
        cleanStalePartsThrottled(context);
        if (!IN_FLIGHT.add(key)) return;
        final Context app = context.getApplicationContext();

        final Runnable job = new Runnable() {
            @Override
            public void run() {
                boolean handedOff = false;
                File part = null;
                try {
                    synchronized (PENDING_RUNNABLES) { PENDING_RUNNABLES.remove(key); }
                    String base = hash(key);
                    if (find(app, base) != null) return;
                    File dir = dir(app);
                    if (!dir.isDirectory() && !dir.mkdirs()) return;
                    part = new File(dir, base + ".part");
                    long written = download(url, headers, part, MAX_DOWNLOAD_BYTES);
                    if (written <= 0 || written > MAX_DOWNLOAD_BYTES) {
                        part.delete();
                        Log.i(TAG, "skip caching '" + song.title + "' size=" + written);
                        return;
                    }
                    final File downloaded = part;
                    final long sizeBytes = written;
                    handedOff = true;
                    TRANSCODE_POOL.execute(new Runnable() {
                        @Override public void run() {
                            finishCacheFile(app, song, key, base, downloaded, sizeBytes, url);
                        }
                    });
                } catch (Exception e) {
                    Log.w(TAG, "cache download failed: " + e.getMessage());
                    if (part != null) part.delete();
                } finally {
                    if (!handedOff) IN_FLIGHT.remove(key);
                }
            }
        };

        synchronized (PENDING_RUNNABLES) {
            PENDING_RUNNABLES.put(key, job);
            while (PENDING_RUNNABLES.size() > 10) {
                String eldestKey = null;
                for (String k : PENDING_RUNNABLES.keySet()) {
                    if (!k.equals(key)) { eldestKey = k; break; }
                }
                if (eldestKey == null) break;
                Runnable oldJob = PENDING_RUNNABLES.remove(eldestKey);
                if (oldJob != null) {
                    DOWNLOAD_POOL.remove(oldJob);
                    IN_FLIGHT.remove(eldestKey);
                } else break;
            }
        }
        try {
            DOWNLOAD_POOL.execute(job);
        } catch (Exception e) {
            IN_FLIGHT.remove(key);
        }
    }

    private static void finishCacheFile(Context app, Song song, String key, String base,
                                        File part, long written, String url) {
        try {
            if (!part.exists() || part.length() <= 0) return;
            int qMode = UserPrefs.cacheQualityMode(app);
            long directLimit = qMode == 0 ? 160L : (qMode == 2 ? 320L : 256L);
            final boolean compress = shouldCompress(written, song, directLimit);
            File source = part;
            String ext = AudioDownloader.extensionFor(url);
            if (compress) {
                File squeezed = new File(dir(app), base + ".squeezed.part");
                int targetBitrate = qMode == 0 ? 96000 : (qMode == 2 ? 192000 : AudioCompressor.DEFAULT_BITRATE);
                boolean ok = AudioCompressor.compress(part, squeezed,
                        targetBitrate, SINGLE_TRANSCODE_BUDGET_MS);
                if (ok && squeezed.length() > 64 * 1024 && squeezed.length() < written) {
                    part.delete();
                    source = squeezed;
                    ext = "m4a";
                    Log.i(TAG, "compressed '" + song.title + "' " + written + " -> " + squeezed.length());
                } else {
                    squeezed.delete();
                    if (written > MAX_ENTRY_BYTES) {
                        part.delete();
                        Log.i(TAG, "skip caching '" + song.title + "': transcode failed & file too big");
                        return;
                    }
                }
            }
            File[] existing = dir(app).listFiles();
            if (existing != null) {
                for (File f : existing) {
                    if (f != null && f != source && f.getName().startsWith(base + ".") && !f.getName().endsWith(".songinfo")) {
                        f.delete();
                    }
                }
            }
            File out = new File(dir(app), base + "." + ext);
            if (!source.renameTo(out)) {
                source.delete();
                return;
            }
            out.setLastModified(System.currentTimeMillis());
            writeSongInfo(app, base, song);
            LoudnessMeter.Analysis a = LoudnessMeter.analyze(out);
            writeMeta(app, base, a);
            prune(app);
            Log.i(TAG, "cached '" + song.title + "' -> " + out.getName() + " " + out.length());
        } catch (Exception e) {
            Log.w(TAG, "cache finalize failed: " + e.getMessage());
        } finally {
            IN_FLIGHT.remove(key);
        }
    }

    private static void writeSongInfo(Context context, String base, Song song) {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("title", song.title);
            o.put("artist", song.artist);
            o.put("mid", song.mid);
            o.put("cover", song.cover);
            o.put("durationSec", song.durationSec);
            File f = new File(dir(context), base + ".songinfo");
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(o.toString().getBytes("UTF-8"));
            fos.close();
        } catch (Exception ignored) {
        }
    }

    static void cleanStaleParts(Context context) {
        File dir = dir(context);
        File[] files = dir.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 30L * 60L * 1000L;
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(".part") && f.lastModified() < cutoff) {
                if (f.delete()) Log.i(TAG, "cleaned stale part: " + f.getName());
            }
        }
    }

    private static void cleanStalePartsThrottled(Context context) {
        long now = System.currentTimeMillis();
        if (now - lastOrphanCleanAt < 5L * 60L * 1000L) return;
        lastOrphanCleanAt = now;
        cleanStaleParts(context);
    }

    /**
     * 是否值得压缩：码率高于 {@link #DIRECT_KBPS}（或有声书/短视频这类时长未知但体积偏大）
     * 才重编码；码率本就很低的小文件原样缓存，省去转码耗时。
     */
    private static boolean shouldCompress(long bytes, Song song, long directLimitKbps) {
        long durationMs = song == null ? 0L : song.durationSec * 1000L;
        if (durationMs > 0) {
            long kbps = bytes * 8L / durationMs;
            return kbps > directLimitKbps;
        }
        return bytes > 14L * 1024L * 1024L;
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

    private static boolean isAudioCacheFile(File f) {
        String n = f.getName();
        return f.isFile() && !n.endsWith(".part") && !n.endsWith(".meta") && !n.endsWith(".songinfo");
    }

    static void pruneNow(Context context) {
        cleanStaleParts(context);
        prune(context);
    }

    private static void prune(Context context) {
        long budget = UserPrefs.cacheMaxMb(context) * 1024L * 1024L;
        File dir = dir(context);
        File[] files = dir.listFiles();
        if (files == null) return;
        List<File> sorted = new ArrayList<>();
        java.util.Set<String> favKeys = new HashSet<>();
        for (Favorites.Entry e : Favorites.list(context)) {
            if (e.title != null) favKeys.add(e.title.trim() + "|" + (e.artist == null ? "" : e.artist.trim()));
        }
        java.util.Set<String> favFiles = new HashSet<>();
        for (File f : files) {
            if (!isAudioCacheFile(f)) continue;
            String base = baseOf(f.getName());
            String[] info = readSongInfoTitleArtist(dir, base);
            if (info != null && favKeys.contains(info[0] + "|" + info[1])) favFiles.add(f.getAbsolutePath());
            sorted.add(f);
        }
        sorted.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        long total = 0;
        for (File f : sorted) total += f.length();
        for (int pass = 0; pass < 2 && total > budget; pass++) {
            for (File f : sorted) {
                if (total <= budget) break;
                if (pass == 0 && favFiles.contains(f.getAbsolutePath())) continue;
                long len = f.length();
                String base = baseOf(f.getName());
                if (f.delete()) {
                    total -= len;
                    deleteSidecars(dir, base);
                }
            }
        }
    }

    private static String baseOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static void deleteSidecars(File dir, String base) {
        new File(dir, base + ".meta").delete();
        new File(dir, base + ".songinfo").delete();
    }

    private static String[] readSongInfoTitleArtist(File dir, String base) {
        File f = new File(dir, base + ".songinfo");
        if (!f.isFile()) return null;
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 8192)];
            InputStream in = new java.io.FileInputStream(f);
            int n = in.read(b); in.close();
            if (n <= 0) return null;
            org.json.JSONObject o = new org.json.JSONObject(new String(b, 0, n, "UTF-8"));
            return new String[]{o.optString("title", "").trim(), o.optString("artist", "").trim()};
        } catch (Exception e) {
            return null;
        }
    }

    static long totalBytes(Context context) {
        cleanStalePartsThrottled(context);
        File[] files = dir(context).listFiles();
        if (files == null) return 0;
        long total = 0;
        for (File f : files) if (isAudioCacheFile(f)) total += f.length();
        return total;
    }

    static int count(Context context) {
        File[] files = dir(context).listFiles();
        if (files == null) return 0;
        int count = 0;
        for (File f : files) if (isAudioCacheFile(f)) count++;
        return count;
    }

    static final class CachedEntry {
        final String base;
        final Song song;
        final long bytes;
        CachedEntry(String base, Song song, long bytes) { this.base = base; this.song = song; this.bytes = bytes; }
    }

    static List<CachedEntry> listCached(Context context) {
        File dir = dir(context);
        File[] files = dir.listFiles();
        List<CachedEntry> out = new ArrayList<>();
        if (files == null) return out;
        for (File f : files) {
            if (!isAudioCacheFile(f)) continue;
            String base = baseOf(f.getName());
            File infoFile = new File(dir, base + ".songinfo");
            Song song = null;
            if (infoFile.isFile()) {
                try {
                    byte[] b = new byte[(int) Math.min(infoFile.length(), 16384)];
                    InputStream in = new java.io.FileInputStream(infoFile);
                    int n = in.read(b); in.close();
                    org.json.JSONObject o = new org.json.JSONObject(new String(b, 0, n, "UTF-8"));
                    song = new Song("", o.optString("mid", ""), o.optString("title", "已缓存歌曲"),
                            o.optString("artist", ""), "", o.optString("cover", ""), "", o.optInt("durationSec", 0));
                } catch (Exception ignored) {
                }
            }
            if (song == null) song = new Song("", "", "已缓存音频 (" + base.substring(0, 6) + ")", "本地缓存", "", "", "", 0);
            out.add(new CachedEntry(base, song, f.length()));
        }
        out.sort((a, b) -> Long.compare(b.bytes, a.bytes));
        return out;
    }

    static void removeCached(Context context, String base) {
        if (base == null || !base.matches("[a-fA-F0-9]+")) return;
        File dir = dir(context);
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) if (f.getName().startsWith(base + ".")) f.delete();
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
