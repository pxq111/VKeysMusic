package com.vkeys.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Playback and queue-completion service for songs that may only carry a name.
 *
 * <p>Two clearly separated responsibilities:</p>
 * <ul>
 *   <li><b>Batch completion</b>: {@link #completeInBackground} resolves a whole list at once
 *       (one QQ search per song, on a worker thread), reports progress, and saves the result so
 *       the list is never resolved twice;</li>
 *   <li><b>Playback</b>: {@link #play} waits for a complete queue, {@link #playResilient} starts
 *       a tap immediately when that song is already playable and completes the rest in the
 *       background.</li>
 * </ul>
 *
 * <p>{@link PlaybackService} is untouched: every path still hands it a normal queue.</p>
 */
final class ResolvingPlayback {
    private static final String TAG = "VKeysResolve";
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final ExecutorService BATCH = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "vkeys-resolve");
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ResolvingPlayback() {
    }

    /** Progress callback, always delivered on the main thread. */
    interface Progress {
        /** @param done how many songs have been resolved so far, @param total the queue size */
        void onProgress(int done, int total);

        /** The finished queue; every resolvable song has a mid, the rest are unchanged. */
        void onDone(List<Song> resolved);
    }

    /**
     * Resolves every song without a mid, in the background.
     *
     * <p>Already-complete songs are skipped, so calling this again after a partial run costs
     * nothing. Duplicate work is prevented by {@link SongResolver}'s per-song cache.</p>
     */
    static void completeInBackground(List<Song> queue, Progress callback) {
        if (queue == null || queue.isEmpty()) {
            if (callback != null) MAIN.post(() -> callback.onDone(new ArrayList<>()));
            return;
        }
        final List<Song> copy = new ArrayList<>(queue);
        BATCH.execute(() -> {
            final List<Song> resolved = new ArrayList<>(copy.size());
            int total = copy.size();
            int done = 0;
            for (Song song : copy) {
                Song completed = SongResolver.needsResolve(song) ? SongResolver.resolve(song) : song;
                resolved.add(completed);
                done++;
                if (callback != null) {
                    final int at = done;
                    MAIN.post(() -> callback.onProgress(at, total));
                }
            }
            if (callback != null) MAIN.post(() -> callback.onDone(resolved));
        });
    }

    /** Resolves every song that lacks a mid, then starts playback at {@code index}. */
    static void play(Context context, List<Song> queue, int index) {
        if (context == null || queue == null || queue.isEmpty()) return;
        if (index < 0 || index >= queue.size()) return;
        // The heat-search fallback needs a context for Bilibili's cookie store.
        SongResolver.attach(context);
        int missing = SongResolver.countNeedingResolve(queue);
        final Context appContext = context.getApplicationContext();
        if (missing == 0) {
            PlaybackLauncher.play(context, queue, index);
            return;
        }
        toast(appContext, "正在补全 " + missing + " 首歌的曲库信息…");
        final Context origin = context;
        completeInBackground(queue, new Progress() {
            @Override
            public void onProgress(int done, int total) {
            }

            @Override
            public void onDone(List<Song> resolved) {
                if (resolved.isEmpty()) return;
                // 用调用方的 context（通常是 Activity）打开播放页，避免 Application Context
                // 直接 startActivity 在 Android 10+ 抛异常导致点歌闪退。
                PlaybackLauncher.play(origin, resolved, Math.min(index, resolved.size() - 1));
            }
        });
    }

    /**
     * Starts playback at once when the tapped song is already playable, and resolves the rest of
     * the queue in the background so the following tracks are ready when they are needed.
     */
    static void playResilient(Context context, List<Song> queue, int index) {
        if (context == null || queue == null || queue.isEmpty()) return;
        if (index < 0 || index >= queue.size()) return;
        SongResolver.attach(context);
        final Song tapped = queue.get(index);
        if (tapped.hasMid()) {
            // Bilibili rows win only when that upload can also supply lyrics; otherwise the
            // catalogue version is the better listen. The probe is a network call, so it runs on
            // the resolve thread and playback starts as soon as it answers.
            if (needsLyricCheck(tapped)) {
                final List<Song> startQueue = queue;
                BATCH.execute(() -> {
                    Song replacement = lyricfulAlternative(context, tapped);
                    final List<Song> out = new ArrayList<>(startQueue);
                    if (replacement != null) out.set(index, replacement);
                    MAIN.post(() -> {
                        PlaybackLauncher.play(context, out, index);
                        if (SongResolver.countNeedingResolve(out) > 0) {
                            completeInBackground(out, null);
                        }
                    });
                });
                return;
            }
            PlaybackLauncher.play(context, queue, index);
            // Warm the rest of the queue without blocking the tap.
            if (SongResolver.countNeedingResolve(queue) > 0) {
                completeInBackground(queue, null);
            }
            return;
        }
        play(context, queue, index);
    }

    /**
     * True for a Bilibili pick whose lyrics must be checked before it outranks the catalogue.
     *
     * <p>Two exceptions: songs the resolver itself chose on Bilibili (the catalogue had nothing
     * usable, so there is no better option) and sleep/ASMR tracks (no upload of that kind carries
     * lyrics, and sending them back to the catalogue always fails).</p>
     */
    private static boolean needsLyricCheck(Song song) {
        if (song == null || !song.mid.startsWith("bili:")) return false;
        if (BilibiliMusicSource.hasPreferred(song)) return false;
        return !BilibiliHeatSearch.isAudioIntent(song.title + " " + song.artist);
    }

    /**
     * The catalogue version when the Bilibili upload has no lyrics, otherwise {@code null} to keep
     * the Bilibili one. Null also when the catalogue cannot find the song at all.
     */
    private static Song lyricfulAlternative(Context context, Song tapped) {
        String bvid = tapped.mid.substring("bili:".length());
        if (BilibiliMusicSource.videoHasLyrics(context, bvid)) {
            Log.i(TAG, "bili " + bvid + " 自带歌词，保持 B 站优先");
            return null;
        }
        Song catalogue = SongResolver.resolveCatalogue(tapped.title, tapped.artist);
        if (catalogue != null && catalogue.hasMid()) {
            Log.i(TAG, "bili " + bvid + " 没有歌词，改用曲库 mid=" + catalogue.mid);
            return catalogue;
        }
        Log.i(TAG, "bili " + bvid + " 没有歌词，曲库也没有匹配，仍用 B 站");
        return null;
    }

    /** Resolves a queue in the background; {@code onDone} receives the completed list. */
    static void resolveQueue(List<Song> queue, java.util.function.Consumer<List<Song>> onDone) {
        if (queue == null) return;
        completeInBackground(queue, new Progress() {
            @Override
            public void onProgress(int done, int total) {
            }

            @Override
            public void onDone(List<Song> resolved) {
                if (onDone != null) onDone.accept(resolved);
            }
        });
    }

    private static void toast(Context context, String text) {
        MAIN.post(() -> Toast.makeText(context, text, Toast.LENGTH_SHORT).show());
    }
}
