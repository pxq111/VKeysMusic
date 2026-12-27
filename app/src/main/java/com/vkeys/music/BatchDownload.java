package com.vkeys.music;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 歌单批量下载：后台逐首解析可播直链后走 AudioDownloader（系统下载管理器或手动下载），进度实时回调 UI。 */
final class BatchDownload {
    interface Progress {
        /** done=false 表示进行中；done=true 时全部结束（关闭弹窗不影响后台已排入系统的下载）。 */
        void onProgress(int index, int total, int succeeded, int failed, String currentTitle, boolean done);
    }

    private static volatile boolean running = false;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private BatchDownload() {
    }

    static boolean isRunning() {
        return running;
    }

    static void start(Activity activity, final List<Song> inputSongs, final Progress listener) {
        if (inputSongs == null || inputSongs.isEmpty()) {
            Toast.makeText(activity, "歌单是空的，没有可下载的歌曲", Toast.LENGTH_SHORT).show();
            return;
        }
        if (running) {
            Toast.makeText(activity, "已有一批歌曲正在下载中，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        running = true;
        final List<Song> songs = new java.util.ArrayList<>(inputSongs);
        final Activity act = activity;
        SongResolver.attach(activity.getApplicationContext());
        new Thread(() -> {
            int ok = 0, fail = 0;
            SourceRepository repo = null;
            try {
                repo = new SourceRepository(act.getApplicationContext());
            } catch (Exception ignored) {
            }
            for (int i = 0; i < songs.size(); i++) {
                Song song = songs.get(i);
                final String title = song.title;
                notifyMain(listener, i, songs.size(), ok, fail, title, false);
                String url = resolveUrl(act, repo, song);
                if (url == null || url.isEmpty()) {
                    fail++;
                    continue;
                }
                final CountDownLatch latch = new CountDownLatch(1);
                final AtomicReference<AudioDownloader.Result> res =
                        new AtomicReference<>(AudioDownloader.Result.FAILED);
                Map<String, String> headers = headersFor(url);
                try {
                    AudioDownloader.download(act, url, song, headers, (result, message) -> {
                        res.set(result);
                        latch.countDown();
                    });
                    latch.await(35L, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                }
                AudioDownloader.Result r = res.get();
                if (r == AudioDownloader.Result.SAVED || r == AudioDownloader.Result.QUEUED) ok++;
                else fail++;
                try { Thread.sleep(350L); } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            running = false;
            final int fOk = ok, fFail = fail;
            MAIN.post(() -> {
                Toast.makeText(act, "批量下载结束：成功/已排队 " + fOk + " 首"
                        + (fFail > 0 ? "，未找到源或失败 " + fFail + " 首" : ""), Toast.LENGTH_LONG).show();
                if (listener != null) listener.onProgress(songs.size(), songs.size(), fOk, fFail, "", true);
            });
        }, "vkeys-batch-download").start();
    }

    private static void notifyMain(Progress listener, int i, int total, int ok, int fail,
                                   String title, boolean done) {
        if (listener == null) return;
        MAIN.post(() -> listener.onProgress(i, total, ok, fail, title, done));
    }

    private static String resolveUrl(Activity activity, SourceRepository repo, Song song) {
        // 缓存里若已下载/已解析过直链直接复用
        Song cur = song;
        if (SongResolver.needsResolve(cur)) {
            try {
                cur = SongResolver.resolve(cur);
            } catch (Exception ignored) {
            }
        }
        if (repo == null) return null;
        try {
            for (MusicSource source : repo.playbackSources()) {
                if (source == null) continue;
                try {
                    List<String> urls = source.candidates(cur);
                    if (urls == null) continue;
                    for (String url : urls) {
                        if (url == null || url.trim().isEmpty()) continue;
                        if (source.isPlaceholder(url) || KuwoParser.isUnplayableFormat(url)) continue;
                        return url;
                    }
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Map<String, String> headersFor(String url) {
        Map<String, String> h = new HashMap<>();
        if (url.contains("bilibili") || url.contains("hdslb") || url.contains("bilivideo")) {
            h.put("Referer", "https://www.bilibili.com/");
        } else if (url.contains("qq.com") || url.contains("qcloud")) {
            h.put("Referer", "https://y.qq.com/");
        }
        return h;
    }
}
