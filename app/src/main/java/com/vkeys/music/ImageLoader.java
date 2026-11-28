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
        // Show the placeholder (never a blank square) while the bytes are on the way; if the
        // request fails the placeholder simply stays.
        view.setImageDrawable(null);
        final String key = url;
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(key).openConnection();
                    conn.setConnectTimeout(7000);
                    conn.setReadTimeout(9000);
                    conn.setInstanceFollowRedirects(true);
                    conn.setRequestProperty("User-Agent", Http.UA);
                    conn.setRequestProperty("Referer", Http.QQ_REFERER);
                    conn.setRequestProperty("Accept-Encoding", "identity");
                    int code = conn.getResponseCode();
                    if (code < 200 || code >= 300) return;
                    try (InputStream input = conn.getInputStream()) {
                        Bitmap bitmap = BitmapFactory.decodeStream(input);
                        if (bitmap == null) return;
                        CACHE.put(key, bitmap);
                        view.post(new Runnable() {
                            @Override
                            public void run() {
                                if (key.equals(view.getTag())) {
                                    view.setImageBitmap(bitmap);
                                }
                            }
                        });
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        });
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
    private static Bitmap fetch(String key) {
        // Local artwork (a downloaded song's sidecar JPEG) is read straight off the disk or through
        // the content resolver: no connection, no headers, and it works with the network off.
        if (key.startsWith("file://") || key.startsWith("content://")
                || key.startsWith("/")) {
            return decodeLocal(key);
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(key).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.setRequestProperty("Referer", Http.QQ_REFERER);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream input = conn.getInputStream()) {
                Bitmap bitmap = BitmapFactory.decodeStream(input);
                if (bitmap != null) CACHE.put(key, bitmap);
                return bitmap;
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
