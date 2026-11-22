package com.vkeys.music;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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
}
