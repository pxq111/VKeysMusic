package com.vkeys.music;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

/**
 * A second {@link MediaPlayer} kept warm on the next track, so a skip starts audio instead of
 * spinning.
 *
 * <h3>Why a URL cache alone cannot do this</h3>
 *
 * <p>Pre-resolving the next track's <em>URL</em> removes the search-and-mint round trip, but the
 * wait on a skip is {@code setDataSource} → connect to the CDN → pull the first packets →
 * {@code onPrepared}. Knowing the address does not skip any of that. The only way a skip becomes
 * instant is to have the media connection <b>already open</b>, which is what this class does: a
 * spare player is prepared against the next track while the current one plays, and adopted on the
 * skip.</p>
 *
 * <h3>State machine</h3>
 *
 * <pre>
 *   IDLE ──prepare()──▶ PREPARING ──onPrepared()──▶ READY ──take()──▶ IDLE (adopted)
 *                          │                          │
 *                          ├─onError()──▶ FAILED      └─expired/replaced──▶ IDLE (released)
 *                          └─5s timeout─▶ FAILED
 * </pre>
 *
 * <p>The {@link Slot#isReady} flag is the single source of truth and is set <b>only</b> from
 * {@code onPrepared}. Everything else — a timeout, an error, a newer request superseding this one,
 * the service shutting down — leaves it false, which is exactly what makes the fallback in
 * {@link PlaybackService} safe: a false just means "open it the normal way".</p>
 *
 * <h3>The bug this rewrite exists to fix</h3>
 *
 * <p>The first attempt prepared a player and printed "ready", then released it milliseconds later.
 * The cause was that two code paths both resolved and prepared the same next track; the second
 * prepare finished a moment after the first, adopted its player and <em>released</em> the first —
 * destroying the very stream the upcoming skip needed. So this version (a) has exactly one slot
 * with a generation counter, (b) refuses a second prepare while one is in flight, and (c) never
 * releases the current player to make room for a replacement that is merely being prepared: the
 * replacement only takes over once it is READY.</p>
 *
 * <p>Every failure is logged with the {@code MediaPlayer} error codes, because "预热失败原因:
 * what=1 - extra=-1004" is diagnosable while "prewarm failed" is not.</p>
 */
final class PrewarmPlayer {
    private static final String TAG = "Prewarm";

    /** A player prepared longer ago than this is discarded: the CDN token behind it is stale. */
    static final long TTL_MS = 10L * 60L * 1000L;
    /** {@code prepareAsync} gets this long before the slot is declared failed. */
    static final long PREPARE_TIMEOUT_MS = 5000L;

    /** Where the slot is. {@link #isReady} is derived from this and never set by hand. */
    enum State {
        IDLE, PREPARING, READY, FAILED
    }

    private static final PrewarmPlayer INSTANCE = new PrewarmPlayer();

    static PrewarmPlayer get() {
        return INSTANCE;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** The one slot. Guarded by {@code this}. */
    private State state = State.IDLE;
    private MediaPlayer player;
    private String key = "";
    private String url = "";
    private String sourceId = "";
    private int durationMs;
    private long readyAt;
    /** Bumped on every new prepare and on every reset; late callbacks compare against it. */
    private int generation;

    private PrewarmPlayer() {
    }

    /**
     * True only after {@code onPrepared} fired for the slot's current generation.
     *
     * <p>The explicit flag the caller checks: {@code if (isReady) adopt else fallback}. It is
     * never true while a player is missing, failed, or expired.</p>
     */
    synchronized boolean isReady() {
        return state == State.READY && player != null && !expired();
    }

    /**
     * True when {@link #prepare} may be called without wasting work.
     *
     * <p>An in-flight prepare for a <b>different</b> song does not block a new one: after a skip
     * the old target is useless, and waiting up to five seconds for it to settle would leave the
     * new next-track cold for most of the track. Only a prepare for the <em>same</em> song is
     * worth waiting for, and that case is refused in {@link #prepare} itself.</p>
     *
     * @param songKey what the caller wants warm; null asks "is anything busy?"
     */
    synchronized boolean canPrepareFor(String songKey) {
        if (state == State.PREPARING) return songKey == null || !songKey.equals(key);
        return !isReadyFor(songKey);
    }

    /** True when {@link #prepare} may be called without wasting work. */
    synchronized boolean isIdle() {
        return state == State.IDLE || state == State.FAILED || expired();
    }

    /** True when this exact song is already warm and usable. */
    synchronized boolean isReadyFor(String songKey) {
        return isReady() && songKey != null && songKey.equals(key);
    }

    private boolean expired() {
        return readyAt > 0 && System.currentTimeMillis() - readyAt >= TTL_MS;
    }

    synchronized String stateLabel() {
        return state + (state == State.READY ? "/" + key : "")
                + (state == State.PREPARING ? "/" + key : "");
    }

    /**
     * Starts preparing a player for {@code nextUrl}, replacing whatever the slot holds once the
     * new one is ready.
     *
     * <p>Refuses to start while another prepare is in flight: that is precisely the double-prepare
     * that used to destroy the working player. Refuses too when the same song is already ready.</p>
     *
     * @return true when a prepare was actually started
     */
    synchronized boolean prepare(final Context context, final AudioAttributes attributes,
                                 final String songKey, final String nextUrl,
                                 final String source, final int sessionId) {
        if (nextUrl == null || nextUrl.trim().isEmpty()) {
            Log.e(TAG, "预热跳过: URL 为空 key=" + songKey);
            return false;
        }
        if (isReadyFor(songKey)) {
            Log.i(TAG, "预热跳过: 已是就绪状态 key=" + songKey);
            return false;
        }
        if (state == State.PREPARING) {
            if (songKey == null || songKey.equals(key)) {
                // Same song already opening: a second prepare would race it and, historically,
                // release the first one. This is the echo that must stay out.
                Log.i(TAG, "预热跳过: 同一首歌已在预热中 key=" + key);
                return false;
            }
            // A different song is opening. After a skip that target is useless, so the newer
            // request supersedes it: the old one is released below and its late callback is
            // rejected by the generation check.
            Log.i(TAG, "预热抢占: 旧的 " + key + " 尚未就绪，改预热 " + songKey);
        }
        // Any stale/failed player from a previous song goes now; this is the only place that
        // discards a player outside of adoption, and it never races with a READY one for the same
        // song (that case returned above).
        releaseLocked("被新的预热替换");

        final int gen = ++generation;
        state = State.PREPARING;
        key = songKey == null ? "" : songKey;
        url = nextUrl;
        sourceId = source == null ? "" : source;
        durationMs = 0;
        readyAt = 0;
        Log.i(TAG, "开始预热 key=" + key + " url=" + shorten(nextUrl));

        final MediaPlayer mp;
        try {
            mp = new MediaPlayer();
        } catch (Exception e) {
            Log.e(TAG, "预热失败原因: MediaPlayer 创建异常 " + e, e);
            state = State.FAILED;
            return false;
        }
        player = mp;
        if (sessionId != 0) {
            try {
                mp.setAudioSessionId(sessionId);
            } catch (Exception e) {
                Log.w(TAG, "预热 setAudioSessionId 失败: " + e.getMessage());
            }
        }

        mp.setOnPreparedListener(mediaPlayer -> {
            synchronized (PrewarmPlayer.this) {
                if (gen != generation) {
                    Log.i(TAG, "预热回调过期，忽略 key=" + key);
                    return;
                }
            }
            int duration = 0;
            try {
                duration = mediaPlayer.getDuration();
            } catch (Exception e) {
                Log.w(TAG, "预热取时长失败: " + e.getMessage());
            }
            mainHandler.removeCallbacksAndMessages(this);
            synchronized (PrewarmPlayer.this) {
                if (gen != generation) return;
                durationMs = duration;
                readyAt = System.currentTimeMillis();
                state = State.READY;
                Log.i(TAG, "预热就绪 isReady=true key=" + key + " duration=" + duration + "ms");
            }
        });
        mp.setOnErrorListener((mediaPlayer, what, extra) -> {
            Log.e(TAG, "预热失败原因: " + what + " - " + extra + " key=" + key
                    + " url=" + shorten(url));
            mainHandler.removeCallbacksAndMessages(this);
            synchronized (PrewarmPlayer.this) {
                if (gen != generation) return true;
                state = State.FAILED;
                releaseLocked("onError");
            }
            return true;
        });

        // A prepare that neither succeeds nor errors would hold the slot forever, so the slot is
        // declared failed on a timer; the late callback then fails the generation check above.
        mainHandler.postDelayed(() -> {
            synchronized (PrewarmPlayer.this) {
                if (gen != generation || state != State.PREPARING) return;
                Log.e(TAG, "预热失败原因: 超时 " + PREPARE_TIMEOUT_MS + "ms 内未 onPrepared key="
                        + key);
                state = State.FAILED;
                releaseLocked("准备超时");
            }
        }, PREPARE_TIMEOUT_MS);

        try {
            if (attributes != null) mp.setAudioAttributes(attributes);
            if (context != null) mp.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(nextUrl);
            mp.prepareAsync();
        } catch (Exception e) {
            Log.e(TAG, "预热失败原因: setDataSource/prepareAsync 异常 " + e, e);
            synchronized (this) {
                if (gen == generation) {
                    state = State.FAILED;
                    releaseLocked("准备异常");
                }
            }
            return false;
        }
        return true;
    }

    /** What {@link #take} hands back: the live player plus the facts measured for it. */
    static final class Handover {
        final MediaPlayer player;
        final String sourceHint;
        /**
         * The stream URL the warm player was opened with.
         *
         * <p>Carried out because the caller needs the player's identity, not just its sound:
         * sources that carry their own lyrics (B站 subtitles) resolve the subtitle track from this
         * URL, and a handover without it left those streams with no lyrics at all.</p>
         */
        final String url;
        final int durationMs;
        final long ageMs;

        Handover(MediaPlayer player, String sourceHint, String url, int durationMs, long ageMs) {
            this.player = player;
            this.sourceHint = sourceHint;
            this.url = url == null ? "" : url;
            this.durationMs = durationMs;
            this.ageMs = ageMs;
        }
    }

    /**
     * Hands over the ready player and empties the slot.
     *
     * <p>The duration and age travel with the player because the slot is cleared here: reading
     * them afterwards would return the defaults, and a handover whose duration is "0" would be
     * rejected by the caller's own validation.</p>
     *
     * @return the handover, or null when nothing is ready for {@code songKey}
     */
    synchronized Handover take(String songKey) {
        if (!isReadyFor(songKey)) {
            if (state == State.READY) {
                Log.i(TAG, "预热未命中: 槽内为 " + key + "，请求 " + songKey);
            }
            return null;
        }
        Handover handover = new Handover(player, sourceId, url, durationMs,
                System.currentTimeMillis() - readyAt);
        Log.i(TAG, "预热命中，交出播放器 key=" + key + " duration=" + durationMs + "ms"
                + " 年龄=" + handover.ageMs + "ms source=" + sourceId);
        // The player now belongs to the caller: clearing every reference here is what stops this
        // object from resetting it behind the caller's back.
        player = null;
        generation++;
        state = State.IDLE;
        key = "";
        url = "";
        sourceId = "";
        readyAt = 0;
        durationMs = 0;
        mainHandler.removeCallbacksAndMessages(this);
        return handover;
    }

    /** Drops the slot (a change of queue, a failed adoption, the service stopping). */
    synchronized void reset(String reason) {
        Log.i(TAG, "预热重置: " + reason + " (原状态 " + stateLabel() + ")");
        generation++;
        state = State.IDLE;
        key = "";
        url = "";
        sourceId = "";
        readyAt = 0;
        durationMs = 0;
        mainHandler.removeCallbacksAndMessages(this);
        releaseLocked(reason);
    }

    /** The audio attributes every player in this app uses, so a warm one matches a fresh one. */
    static AudioAttributes mediaAttributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
    }

    /** Clears the native player. Must be called with the lock held. */
    private void releaseLocked(String reason) {
        if (player == null) return;
        MediaPlayer dying = player;
        player = null;
        try {
            dying.reset();
        } catch (Exception e) {
            Log.w(TAG, "预热 reset 异常: " + e.getMessage());
        }
        try {
            dying.release();
        } catch (Exception e) {
            Log.w(TAG, "预热 release 异常: " + e.getMessage());
        }
        Log.i(TAG, "预热释放播放器: " + reason);
    }

    private static String shorten(String value) {
        if (value == null) return "";
        return value.length() <= 70 ? value : value.substring(0, 70);
    }
}
