package com.vkeys.music;

import android.util.Log;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pre-resolved audio links for the songs around the one that is playing.
 *
 * <p>Switching tracks currently pays for a full search-and-mint round trip (often 1-3 seconds) on
 * every song change. Most of those changes are the obvious ones — the next track, the one after,
 * and the pair just heard — so those four are resolved in the background while the current song
 * plays. The link itself is the expensive part; <b>no audio bytes are downloaded here</b>, so an
 * idle preload costs a few small JSON requests and nothing in data allowance. That is why this is
 * a URL cache and not an ExoPlayer cache: this app streams through {@code MediaPlayer}, which has
 * no media cache to warm.</p>
 *
 * <h3>Design points that matter</h3>
 *
 * <ul>
 *   <li><b>A real LRU of five.</b> The window around the current track is four songs plus the
 *       current one; five entries keep one spare for a queue the user almost threw away (a quick
 *       skip then back). {@link LinkedHashMap#removeEldestEntry} does the eviction.</li>
 *   <li><b>Ten minutes, then void.</b> A CDN token for these platforms is short lived, and a
 *       preloaded URL sits unused for minutes by definition. An entry older than
 *       {@link #TTL_MS} is treated as absent so the next play re-resolves instead of handing
 *       MediaPlayer a 403 that looks like a dead source.</li>
 *   <li><b>Its own small pool.</b> Preloading must never queue behind the resolution of the song
 *       the user is actually waiting for, so it gets a dedicated two-thread executor rather than
 *       sharing {@code PlaybackService}'s.</li>
 *   <li><b>One job per song.</b> Re-triggering on every skip would otherwise stack duplicate
 *       resolutions of the same song; {@link #inFlight} makes the second request a no-op.</li>
 * </ul>
 *
 * <p>An entry is only ever a <em>hint</em>: the caller still probes the link and falls back to the
 * normal source race if it fails, so a wrong or expired entry can cost one short round trip but
 * never the song.</p>
 */
final class PreloadCache {
    private static final String TAG = "VKeysPreload";

    /** How many songs the window may hold: the four neighbours plus the current one. */
    static final int MAX_ENTRIES = 5;
    /** Hard lifetime of a preloaded URL. Past this the entry is void and is re-resolved. */
    static final long TTL_MS = 10L * 60L * 1000L;
    /** Songs resolved on each side of the current one (1 and 2). */
    static final int NEIGHBOURS = 2;

    /** One resolved link plus the source it came from. */
    static final class Link {
        final String url;
        final String sourceId;
        final long resolvedAt;

        Link(String url, String sourceId, long resolvedAt) {
            this.url = url;
            this.sourceId = sourceId;
            this.resolvedAt = resolvedAt;
        }

        /** True while the link is worth handing to the player. */
        boolean fresh() {
            return url != null && !url.isEmpty()
                    && System.currentTimeMillis() - resolvedAt < TTL_MS;
        }
    }

    private static final PreloadCache INSTANCE = new PreloadCache();

    static PreloadCache get() {
        return INSTANCE;
    }

    /** Access-ordered so iteration order is LRU order and eviction drops the coldest. */
    private final LinkedHashMap<String, Link> links =
            new LinkedHashMap<String, Link>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Link> eldest) {
                    if (size() <= MAX_ENTRIES) return false;
                    Log.i(TAG, "evict " + eldest.getKey());
                    return true;
                }
            };

    /** Songs with a resolution currently running, so a skip cannot stack duplicates. */
    private final ConcurrentHashMap<String, Boolean> inFlight = new ConcurrentHashMap<>();

    /**
     * Two threads: one for the "next" side, one for the "previous" side. Any more would compete
     * with the foreground resolution for bandwidth on a mobile connection.
     */
    private final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "vkeys-preload");
        thread.setDaemon(true);
        // Below the foreground resolver's priority: a preload that arrives late is useless, but a
        // preload that STARVES the foreground resolve is actively harmful.
        thread.setPriority(Thread.MIN_PRIORITY + 1);
        return thread;
    });

    private PreloadCache() {
    }

    /** A still-valid preloaded link for the song, or null. Touching it counts as a use. */
    Link lookup(Song song) {
        String key = RouteCache.keyOf(song);
        if (key.isEmpty()) return null;
        synchronized (links) {
            Link link = links.get(key);
            if (link == null) return null;
            if (!link.fresh()) {
                // Void by age: drop it now so it cannot be handed out again.
                links.remove(key);
                Log.i(TAG, "expired entry for " + key);
                return null;
            }
            return link;
        }
    }

    void put(Song song, String url, String sourceId) {
        if (song == null || url == null || url.isEmpty()) return;
        String key = RouteCache.keyOf(song);
        if (key.isEmpty()) return;
        // A loopback proxy URL is per-process and dies with the stream refresher, so it is not
        // worth preloading: by the time it is played the token may be worse than a fresh mint.
        if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) {
            Log.i(TAG, "skip proxy url for " + song.title);
            return;
        }
        synchronized (links) {
            links.put(key, new Link(url, sourceId, System.currentTimeMillis()));
            Log.i(TAG, "cached " + song.title + " from " + sourceId
                    + " (" + links.size() + "/" + MAX_ENTRIES + ")");
        }
    }

    /** Drops one song, e.g. after its preloaded link failed to play. */
    void invalidate(Song song) {
        String key = RouteCache.keyOf(song);
        if (key.isEmpty()) return;
        synchronized (links) {
            links.remove(key);
        }
    }

    void clear() {
        synchronized (links) {
            links.clear();
        }
        inFlight.clear();
    }

    int size() {
        synchronized (links) {
            return links.size();
        }
    }

    /**
     * Resolves the songs {@link #NEIGHBOURS} before and after {@code center}, in the background.
     *
     * <p>Called on every song change. The immediate neighbours are queued first (closest wins
     * when both threads are busy), then the far ones. Songs already cached and still fresh, and
     * songs already in flight, are skipped, so repeated calls while walking a queue do almost no
     * work.</p>
     *
     * <p><b>What this buys, precisely:</b> the search-and-mint round trip (0.3-1.5s) is gone on a
     * skip. It is <em>not</em> what makes a skip feel instant — the media connection does that,
     * and it lives in {@link PrewarmPlayer}. Both are kept: warm links cover a jump two tracks
     * ahead, the warm player covers the next/previous button.</p>
     *
     * @param songs       the queue as the service sees it
     * @param center      index of the song that is about to play
     * @param playableFor decides whether a song can be resolved at all (local files and mid-less
     *                    entries cannot), so the pool is not spent on songs that never resolve
     * @param resolver    turns a song into a playable URL, running on a pool thread
     */
    void schedule(List<Song> songs, int center, Playable playableFor, Resolver resolver) {
        if (songs == null || songs.isEmpty() || center < 0 || center >= songs.size()) return;
        // Order matters: nearest first. +1 and -1 are what the next/previous buttons hit.
        int[] offsets = {1, -1, 2, -2};
        for (int offset : offsets) {
            int index = center + offset;
            if (index < 0 || index >= songs.size()) continue;
            final Song song = songs.get(index);
            if (song == null || (playableFor != null && !playableFor.canResolve(song))) continue;
            final String key = RouteCache.keyOf(song);
            if (key.isEmpty()) continue;
            if (lookup(song) != null) continue;
            if (inFlight.putIfAbsent(key, Boolean.TRUE) != null) continue;
            try {
                executor.execute(() -> {
                    try {
                        Resolved resolved = resolver.resolve(song);
                        if (resolved != null && resolved.url != null && !resolved.url.isEmpty()) {
                            put(song, resolved.url, resolved.sourceId);
                        } else {
                            Log.i(TAG, "no link for " + song.title + " (offset " + offset + ")");
                        }
                    } catch (Exception e) {
                        // A neighbour that cannot be resolved is not an error the user needs to
                        // see: the foreground race will try properly when its turn comes.
                        Log.i(TAG, "preload failed for " + song.title + ": " + e.getMessage());
                    } finally {
                        inFlight.remove(key);
                    }
                });
            } catch (Exception e) {
                // Executor shut down (service stopping): nothing to do, the next start re-arms.
                inFlight.remove(key);
            }
        }
    }

    /** Hands one song to the pool right away; used to resolve the immediate next track first. */
    void submitNow(final Song song, final Resolver resolver) {
        if (song == null) return;
        final String key = RouteCache.keyOf(song);
        if (key.isEmpty()) return;
        if (inFlight.putIfAbsent(key, Boolean.TRUE) != null) return;
        try {
            executor.execute(() -> {
                try {
                    Resolved resolved = resolver.resolve(song);
                    if (resolved != null && resolved.url != null && !resolved.url.isEmpty()) {
                        put(song, resolved.url, resolved.sourceId);
                    }
                } catch (Exception e) {
                    Log.i(TAG, "prewarm resolve failed for " + song.title + ": " + e.getMessage());
                } finally {
                    inFlight.remove(key);
                }
            });
        } catch (Exception e) {
            inFlight.remove(key);
        }
    }

    /** Shuts the pool down; the cache contents are process-local anyway. */
    void shutdown() {
        executor.shutdownNow();
        clear();
    }

    // ---------------------------------------------------------------------------------
    // Callbacks the service provides, so this class owns no playback knowledge
    // ---------------------------------------------------------------------------------

    /** Whether a queue song can be resolved at all. */
    interface Playable {
        boolean canResolve(Song song);
    }

    /** Resolution result, mirroring what the source race would have found. */
    static final class Resolved {
        final String url;
        final String sourceId;

        Resolved(String url, String sourceId) {
            this.url = url;
            this.sourceId = sourceId;
        }
    }

    /** Turns one song into a URL. Runs off the main thread. */
    interface Resolver {
        Resolved resolve(Song song) throws Exception;
    }
}
