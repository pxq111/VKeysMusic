package com.vkeys.music;

import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.List;

/** Shared entry points for the new multi-screen UI. */
public final class PlaybackLauncher {
    /** One automatic retry is allowed per song; the next failure is reported to the user. */
    private static final int MAX_AUTO_RETRY = 1;
    /** Key of the last song that was automatically retried, and how many times it has been. */
    private static String lastRetryKey = "";
    private static int retryCount = 0;

    private PlaybackLauncher() {
    }

    /**
     * Starts playback and opens the player page.
     *
     * <p>This only hands a queue to {@link PlaybackService}; the service keeps full control of
     * resolution order and fallbacks. The recovery step lives here instead: when a song ends up
     * with no playable stream (an expired Kuwo signature, a dead CDN link, every source
     * exhausted) {@link #onPlaybackFailed} shows a Toast and re-submits the queue exactly
     * <b>once</b>. A second failure of the same song stays as a plain error instead of looping.</p>
     */
    public static void play(Context context, List<Song> queue, int index) {
        if (queue == null || queue.isEmpty() || index < 0 || index >= queue.size()) return;
        sendPlay(context, queue, index);
        Intent player = new Intent(context, PlayerActivity.class);
        player.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        // 补全回调里可能只剩 Application Context（没人持有 Activity 时）：Android 10+ 要求
        // 非 Activity 上下文启动页面必须带 NEW_TASK，否则直接抛 AndroidRuntimeException 闪退。
        if (!(context instanceof android.app.Activity)) {
            player.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            context.startActivity(player);
        } catch (Exception ignored) {
        }
    }

    /** Builds and dispatches the ACTION_PLAY intent for one queue position. */
    private static void sendPlay(Context context, List<Song> queue, int index) {
        Song song = queue.get(index);
        Intent intent = new Intent(context, PlaybackService.class)
                .setAction(PlaybackService.ACTION_PLAY)
                .putExtra(PlaybackService.EXTRA_SONG_ID, song.id)
                .putExtra(PlaybackService.EXTRA_MID, song.mid)
                .putExtra(PlaybackService.EXTRA_TITLE, song.title)
                .putExtra(PlaybackService.EXTRA_ARTIST, song.artist)
                .putExtra(PlaybackService.EXTRA_ALBUM, song.album)
                .putExtra(PlaybackService.EXTRA_ALBUM_MID, song.albumMid)
                .putExtra(PlaybackService.EXTRA_COVER, song.cover)
                .putExtra(PlaybackService.EXTRA_PAY, song.pay)
                .putExtra(PlaybackService.EXTRA_DURATION_SEC, song.durationSec)
                .putExtra(PlaybackService.EXTRA_QUEUE_JSON, Song.encodeList(queue))
                .putExtra(PlaybackService.EXTRA_QUEUE_INDEX, index);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Called by the player page and the mini player when the service reports a final failure.
     *
     * <p>First failure of a song: Toast with the reason, then one automatic re-resolve.
     * Second failure: Toast only, and the player stays on its error state. Each new song resets
     * the budget through {@link #onPlaybackStarted}.</p>
     *
     * @return true when a retry was issued
     */
    public static boolean onPlaybackFailed(Context context, List<Song> queue, int index,
                                           String reason) {
        if (context == null) return false;
        Song song = queue != null && index >= 0 && index < queue.size() ? queue.get(index) : null;
        String message = describe(reason);
        if (song == null) {
            toast(context, message);
            return false;
        }
        String key = keyOf(song);
        if (!key.equals(lastRetryKey)) {
            lastRetryKey = key;
            retryCount = 0;
        }
        if (retryCount >= MAX_AUTO_RETRY) {
            toast(context, "《" + song.title + "》" + message + "，请稍后重试");
            return false;
        }
        retryCount++;
        toast(context, message + "，正在自动重新解析…");
        sendPlay(context, queue, index);
        return true;
    }

    /** A song started playing: reset the per-song retry budget. */
    public static void onPlaybackStarted(Song song) {
        if (song == null) return;
        lastRetryKey = keyOf(song);
        retryCount = 0;
    }

    private static String keyOf(Song song) {
        if (song == null) return "";
        String mid = song.mid;
        if (mid != null && !mid.trim().isEmpty()) return "mid:" + mid.trim();
        return "t:" + song.title + "|" + song.artist;
    }

    /** Turns a raw service error into a sentence a user can act on. */
    private static String describe(String reason) {
        String value = reason == null ? "" : reason.trim();
        if (value.isEmpty()) return "音源解析失败";
        return "音源解析失败（" + value + "）";
    }

    private static void toast(final Context context, final String text) {
        android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
        handler.post(new Runnable() {
            @Override
            public void run() {
                android.widget.Toast.makeText(context.getApplicationContext(), text,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    public static void sendAction(Context context, String action) {
        Intent intent = new Intent(context, PlaybackService.class).setAction(action);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    /** Same channel as {@link #sendAction}, with one string extra attached. */
    public static void sendAction(Context context, String action, String extraKey, String extraValue) {
        Intent intent = new Intent(context, PlaybackService.class).setAction(action);
        if (extraKey != null) intent.putExtra(extraKey, extraValue == null ? "" : extraValue);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    /**
     * Integer-extra variant, used for the queue position. Pickers and the player send the index
     * with this so it arrives as an int, exactly as {@link PlaybackService#EXTRA_QUEUE_INDEX} is
     * read there.
     */
    public static void sendIntAction(Context context, String action, String extraKey, int value) {
        Intent intent = new Intent(context, PlaybackService.class).setAction(action);
        if (extraKey != null) intent.putExtra(extraKey, value);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    /** Two-integer variant, for queue move (from -> to). */
    public static void sendTwoIntAction(Context context, String action,
                                        String key1, int value1, String key2, int value2) {
        Intent intent = new Intent(context, PlaybackService.class).setAction(action);
        intent.putExtra(key1, value1);
        intent.putExtra(key2, value2);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    public static void openPlayer(Context context) {
        context.startActivity(new Intent(context, PlayerActivity.class));
    }
}
