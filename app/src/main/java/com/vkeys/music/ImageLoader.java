package com.vkeys.music;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Lightweight network cover loader with an in-memory LRU cache and recycled-view guard. */
public final class ImageLoader {
    private static final LruCache<String, Bitmap> CACHE;
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);

    static {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        CACHE = new LruCache<String, Bitmap>(Math.min(maxKb / 8, 24 * 1024)) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
    }

    private ImageLoader() {
    }

    public static void load(String url, CoverImageView view) {
        view.setTag(url);
        if (url == null || url.trim().isEmpty()) {
            // No URL at all: the view keeps its designed gradient placeholder.
            view.setImageDrawable(null);
            return;
        }
        Bitmap cached = CACHE.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        // Keep showing whatever the row already has instead of blanking it: a repaint on scroll
        // used to clear a perfectly good cover and then fail to fetch a replacement.
        final String key = url;
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                // fetch() is the single entry point that knows about local artwork as well: a
                // downloaded song's cover is a file:// URI (embedded art) or a content:// row (the
                // sidecar JPEG). Opening it as an HttpURLConnection threw MalformedURLException and
                // the list silently kept its placeholder, which is why local covers never appeared
                // even though the bytes were right there.
                final Bitmap bitmap = fetch(key);
                if (bitmap == null) return;
                view.post(new Runnable() {
                    @Override
                    public void run() {
                        if (key.equals(view.getTag())) {
                            view.setImageBitmap(bitmap);
                        }
                    }
                });
            }
        });
    }

    /**
     * 高清加载：用于歌手页背景写真这类需要铺满屏幕的图。
     *
     * <p>与 {@link #load} 不同，这里不走 512px 的封面缓存（背景铺满会被放大糊掉），
     * 而是按最多 1280px 解码，单独用一个小缓存避免同一张图在滑动时反复下载。头像仍用
     * {@link #load} 的 512px 缓存，所以两者的清晰度与用途彻底分开。</p>
     */
    public static void loadLarge(final String url, final android.widget.ImageView view) {
        if (view == null) return;
        view.setTag(url);
        if (url == null || url.trim().isEmpty()) return;
        Bitmap cached = LARGE_CACHE.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = fetchLarge(url);
                if (bitmap == null) return;
                view.post(new Runnable() {
                    @Override
                    public void run() {
                        if (url.equals(view.getTag())) view.setImageBitmap(bitmap);
                    }
                });
            }
        });
    }

    private static Bitmap fetchLarge(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.setRequestProperty("Referer", url.contains("hdslb.com")
                    ? "https://www.bilibili.com/" : Http.QQ_REFERER);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            byte[] bytes = readAll(conn.getInputStream());
            if (bytes == null || bytes.length == 0) return null;
            Bitmap bitmap = decodeScaled(bytes, 1280);
            if (bitmap != null) LARGE_CACHE.put(url, bitmap);
            return bitmap;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static final LruCache<String, Bitmap> LARGE_CACHE;

    static {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        LARGE_CACHE = new LruCache<String, Bitmap>(Math.min(maxKb / 12, 12 * 1024)) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
    }

    /** True when the URL is already decoded and can be shown synchronously. */
    static boolean isCached(String url) {
        return url != null && !url.trim().isEmpty() && CACHE.get(url) != null;
    }

    /** Result delivery for {@link #loadInto}, always on the main thread. */
    public interface Callback {
        void onBitmap(Bitmap bitmap);
    }

    /**
     * Loads a bitmap and hands it to the callback without touching the view's tag or scale type.
     *
     * <p>Used for fallback photos (a {@link CoverImageView}'s placeholder), where the view must
     * keep rendering its own background until the bytes land and must not be treated as "the
     * caller's artwork" by {@link CoverImageView#hasArtwork()}.</p>
     */
    public static void loadInto(final String url, final android.view.View view,
                                final Callback callback) {
        if (url == null || url.trim().isEmpty()) {
            if (callback != null) callback.onBitmap(null);
            return;
        }
        Bitmap cached = CACHE.get(url);
        if (cached != null) {
            if (callback != null) callback.onBitmap(cached);
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = fetch(url);
                if (view != null) {
                    final Bitmap result = bitmap;
                    view.post(new Runnable() {
                        @Override
                        public void run() {
                            if (callback != null) callback.onBitmap(result);
                        }
                    });
                } else if (callback != null) {
                    callback.onBitmap(bitmap);
                }
            }
        });
    }

    /** Decodes a file path / file URI / content URI. Returns null when it cannot be read. */
    private static Bitmap decodeLocal(String key) {
        try {
            if (key.startsWith("file://") || key.startsWith("content://")) {
                Uri uri = Uri.parse(key);
                try (InputStream input = APP_CONTEXT.getContentResolver().openInputStream(uri)) {
                    if (input == null) return null;
                    return BitmapFactory.decodeStream(input);
                }
            }
            return BitmapFactory.decodeFile(key);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /**
     * Application context for the content resolver. Set once by the service or an activity so a
     * static loader can open {@code content://} URIs without leaking an activity.
     */
    private static volatile android.content.Context APP_CONTEXT;

    static void attachContext(android.content.Context context) {
        if (context == null) return;
        APP_CONTEXT = context.getApplicationContext();
    }

    /** Blocking fetch + decode + cache. Shared by both entry points. */
    /** 同步取图（仅供后台线程调用：海报合成等场景），命中内存/磁盘缓存时零网络开销。 */
    static Bitmap bitmapSync(String key) {
        if (key == null || key.trim().isEmpty()) return null;
        Bitmap hit = CACHE.get(key);
        if (hit != null) return hit;
        return fetch(key);
    }

    private static Bitmap fetch(String key) {
        // Local artwork (a downloaded song's sidecar JPEG) is read straight off the disk or through
        // the content resolver: no connection, no headers, and it works with the network off.
        if (key.startsWith("file://") || key.startsWith("content://")
                || key.startsWith("/")) {
            return decodeLocal(key);
        }
        // Disk layer first: a cover that was decoded once is still there after a restart or when
        // the CDN is unreachable, which is what used to leave rows blank.
        Bitmap fromDisk = readDisk(key);
        if (fromDisk != null) {
            CACHE.put(key, fromDisk);
            return fromDisk;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(key).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", Http.UA);
            // Bilibili's image CDN refuses a foreign referer; QQ's artwork CDN is the opposite.
            conn.setRequestProperty("Referer", key.contains("hdslb.com")
                    ? "https://www.bilibili.com/" : Http.QQ_REFERER);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            // Read the bytes once, then decode twice: once scaled down for the cache and once for
            // this request. Streaming straight into decodeStream cannot be sampled, and an
            // oversized bitmap was both slow and memory-hungry.
            byte[] bytes = readAll(conn.getInputStream());
            if (bytes == null || bytes.length == 0) return null;
            Bitmap bitmap = decodeScaled(bytes, MAX_CACHE_DIMEN);
            if (bitmap != null) {
                CACHE.put(key, bitmap);
                writeDisk(key, bytes);
            }
            return bitmap;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream input) {
        try (InputStream in = input) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(64 * 1024);
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Decodes {@code bytes} so that neither side exceeds {@code maxDimen}.
     *
     * <p>Downscaling is deliberate: a cover is drawn a few hundred dp wide, so caching it at
     * poster resolution wastes RAM and evicts other covers. A slightly softer image that is
     * always there beats a sharp one that is missing.</p>
     */
    private static Bitmap decodeScaled(byte[] bytes, int maxDimen) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, probe);
            int sample = 1;
            int longest = Math.max(probe.outWidth, probe.outHeight);
            while (longest / sample > maxDimen * 2) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            if (decoded == null) return null;
            int longSide = Math.max(decoded.getWidth(), decoded.getHeight());
            if (longSide <= maxDimen) return decoded;
            float scale = maxDimen / (float) longSide;
            Bitmap scaled = Bitmap.createScaledBitmap(decoded,
                    Math.max(1, Math.round(decoded.getWidth() * scale)),
                    Math.max(1, Math.round(decoded.getHeight() * scale)), true);
            if (scaled != decoded) decoded.recycle();
            return scaled;
        } catch (Throwable e) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------
    // Disk cache
    // ------------------------------------------------------------------------------------

    /** Longest side kept on disk. 512px covers a full-width artwork on any phone. */
    private static final int MAX_CACHE_DIMEN = 512;
    /** Bytes the cache may occupy before the oldest files are dropped. */
    private static final long DISK_BUDGET = 48L * 1024 * 1024;
    private static volatile java.io.File diskDir;

    private static java.io.File diskDir() {
        if (diskDir != null) return diskDir;
        android.content.Context context = APP_CONTEXT;
        if (context == null) return null;
        java.io.File dir = new java.io.File(context.getCacheDir(), "covers");
        if (!dir.exists() && !dir.mkdirs()) return null;
        diskDir = dir;
        return dir;
    }

    /** Stable file name for a URL: hashing keeps paths short and filesystem-safe. */
    private static String diskName(String key) {
        long hash = 1125899906842597L;
        for (int i = 0; i < key.length(); i++) {
            hash = 31 * hash + key.charAt(i);
        }
        return Long.toHexString(hash) + "-" + Math.abs(key.hashCode()) + ".img";
    }

    private static Bitmap readDisk(String key) {
        java.io.File dir = diskDir();
        if (dir == null) return null;
        java.io.File file = new java.io.File(dir, diskName(key));
        if (!file.exists() || file.length() == 0) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            byte[] bytes = readAll(in);
            if (bytes == null) return null;
            android.graphics.Bitmap bitmap = decodeScaled(bytes, MAX_CACHE_DIMEN);
            // Touch the file so pruning keeps what is actually being used.
            file.setLastModified(System.currentTimeMillis());
            return bitmap;
        } catch (Throwable e) {
            return null;
        }
    }

    private static void writeDisk(String key, byte[] bytes) {
        java.io.File dir = diskDir();
        if (dir == null || bytes == null || bytes.length == 0) return;
        java.io.File target = new java.io.File(dir, diskName(key));
        java.io.File tmp = new java.io.File(dir, diskName(key) + ".tmp");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
            out.write(bytes);
        } catch (Throwable e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        pruneDisk(dir);
    }

    /** Bytes currently occupied by the on-disk cover cache. */
    static long diskBytes(android.content.Context context) {
        java.io.File dir = context == null ? diskDir()
                : new java.io.File(context.getCacheDir(), "covers");
        if (dir == null) return 0;
        java.io.File[] files = dir.listFiles();
        if (files == null) return 0;
        long total = 0;
        for (java.io.File f : files) {
            if (f.isFile()) total += f.length();
        }
        return total;
    }

    /** Deletes the on-disk cover cache and empties the in-memory one. */
    static void clearDisk(android.content.Context context) {
        java.io.File dir = context == null ? diskDir()
                : new java.io.File(context.getCacheDir(), "covers");
        if (dir != null) {
            java.io.File[] files = dir.listFiles();
            if (files != null) {
                for (java.io.File f : files) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
        CACHE.evictAll();
    }

    /** Drops the least recently used files once the cache passes its budget. */
    private static void pruneDisk(java.io.File dir) {
        java.io.File[] files = dir.listFiles();
        if (files == null) return;
        long total = 0;
        for (java.io.File f : files) {
            total += f.length();
        }
        if (total <= DISK_BUDGET) return;
        java.util.Arrays.sort(files, (a, b) ->
                Long.compare(a.lastModified(), b.lastModified()));
        for (java.io.File f : files) {
            if (total <= DISK_BUDGET) break;
            long length = f.length();
            if (f.delete()) total -= length;
        }
    }
}
