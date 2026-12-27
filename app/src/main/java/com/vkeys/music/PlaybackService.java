package com.vkeys.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.media.app.NotificationCompat.MediaStyle;
import androidx.media.session.MediaButtonReceiver;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.MediaSessionCompat.Callback;
import android.support.v4.media.session.PlaybackStateCompat;
import android.support.v4.media.MediaMetadataCompat;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Foreground playback service with a multi-source failover pipeline.
 *
 * <p>Two budgets govern loading, and they mean different things:</p>
 * <ul>
 *   <li><b>Per resolution</b>: every source gets {@link #SOURCE_TIMEOUT_MS} to produce a URL, and
 *       every {@code MediaPlayer.prepareAsync()} gets {@link #PREPARE_TIMEOUT_MS}. This makes a
 *       single slow source unable to stall the app.</li>
 *   <li><b>Whole song</b>: a phased budget from the moment a song begins. A source that burns its
 *       whole slot is not free, so each expiry pushes the deadline out by the shortened
 *       {@link #OVERALL_GRACE_MS} only. This keeps "nothing happened" from lasting forever while
 *       still letting several sources be tried, and it is cancelled the instant audio actually
 *       starts.</li>
 * </ul>
 *
 * <p>Duration safety: every source is strict. As soon as {@code onPrepared} reports a real
 * duration we compare it with the original track duration; if the difference exceeds the source
 * tolerance the track is discarded and the next candidate/source is tried. This is what protects
 * LRC alignment from clipped, extended, sped-up or DJ-edited uploads.</p>
 *
 * <p><b>Never end with "no song to hear".</b> The strict rule is a routing preference, not a
 * blocker. Two passes run per song:</p>
 * <ol>
 *   <li><b>Strict pass</b> over the pool; every usable link of every source is collected
 *       ({@link #probePool}) rather than discarded when its length is off.</li>
 *   <li><b>Fallback pass</b> ({@link MusicSource#fallbackCandidates}) for sources that can search
 *       freely, so a track that only exists as a Live/clip can still be reached. Links already
 *       seen in pass 1 are skipped.</li>
 * </ol>
 * Only then is the closest-timed stream played, tagged {@code mismatch=true} so the lyrics drop
 * to manual scrolling and the UI says it is a preview. The loading budget expiring also lands in
 * the same place instead of failing. Playback only gives up when nothing produced audio.</p>
 */
public class PlaybackService extends Service {
    public static volatile boolean serviceRunning = false;

    private static final String TAG = "VKeysPlayer";
    private static final String CHANNEL_ID = "vkeys_playback";
    private static final int NOTIFICATION_ID = 1001;
    private static final long SOURCE_TIMEOUT_MS = 3000L;
    /** Relaxed passes run in parallel, so they get a wider window to resolve. */
    private static final long FALLBACK_TIMEOUT_MS = 5000L;
    /**
     * Concurrent race: hard ceiling for one round. Each source's own
     * {@link MusicSource#firstAttemptTimeoutMs()} (3s) is what normally decides; this is the
     * backstop that guarantees the round ends even if a source ignores cancellation.
     */
    private static final long RACE_RESOLVE_TIMEOUT_MS = 3500L;
    /** Interval for the "N/M 源已返回" progress line while sources are still racing. */
    private static final long RACE_PROGRESS_MS = 400L;
    /** A higher-priority source answering within this window still gets tested first. */
    private static final long RACE_TIE_MS = 350L;
    private static final long PREPARE_TIMEOUT_MS = 5000L;
    /** Shorter probe: a bad link usually fails fast and the next one deserves the time. */
    private static final long PROBE_TIMEOUT_MS = 4500L;
    private static final long FALLBACK_PROBE_TIMEOUT_MS = 6500L;
    private static final long OVERALL_GRACE_MS = 2000L;
    /**
     * How long after the loading budget expires the router checks whether the relaxed pass still
     * has anything in flight. Nothing in flight means the round is over and must end in
     * {@link #tryLastResort} or {@link #fail}, never in a permanent spinner.
     */
    private static final long FALLBACK_WATCH_MS = 2500L;
    private static final long RETRY_DELAY_MS = 250L;
    /** Parallel relaxed probes are started this far apart to avoid a burst of stream requests. */
    private static final long FALLBACK_STAGGER_MS = 1200L;

    public static final String ACTION_PLAY = "com.vkeys.music.action.PLAY";
    public static final String ACTION_APPLY_AUDIO_GUARD = "com.vkeys.music.action.APPLY_AUDIO_GUARD";
    public static final String ACTION_TOGGLE = "com.vkeys.music.action.TOGGLE";
    public static final String ACTION_SEEK = "com.vkeys.music.action.SEEK";
    public static final String ACTION_STOP = "com.vkeys.music.action.STOP";
    public static final String ACTION_NEXT = "com.vkeys.music.action.NEXT";
    public static final String ACTION_PREV = "com.vkeys.music.action.PREV";
    public static final String ACTION_TOGGLE_OVERLAY = "com.vkeys.music.action.TOGGLE_OVERLAY";
    public static final String ACTION_SHOW_OVERLAY = "com.vkeys.music.action.SHOW_OVERLAY";
    public static final String ACTION_REFRESH_OVERLAY_STYLE = "com.vkeys.music.action.REFRESH_OVERLAY_STYLE";
    public static final String ACTION_HIDE_OVERLAY = "com.vkeys.music.action.HIDE_OVERLAY";
    public static final String ACTION_TOGGLE_OVERLAY_LOCK =
            "com.vkeys.music.action.TOGGLE_OVERLAY_LOCK";
    /** Ban the current source for this song and re-run the pool. */
    public static final String ACTION_REPORT_WRONG_SOURCE =
            "com.vkeys.music.action.REPORT_WRONG_SOURCE";
    /** Force a fresh pool walk for the current song, keeping the blacklist. */
    public static final String ACTION_RESWITCH = "com.vkeys.music.action.RESWITCH";
    /**
     * "强制重试": ignore the negative-result cache, the dead-link memory and every platform
     * breaker, and walk the pool once more. Sent by the player's error state.
     */
    public static final String ACTION_FORCE_RETRY = "com.vkeys.music.action.FORCE_RETRY";
    /**
     * Cold-start resume: play the restored queue from the saved song and offset.
     *
     * <p>Sent once by {@link MainActivity} when the app opens with no live service. The service
     * has already restored the queue in {@code onCreate}; this only turns that memory back into
     * audio, so the user picks up exactly where they stopped.</p>
     */
    public static final String ACTION_RESUME_LAST = "com.vkeys.music.action.RESUME_LAST";
    public static final String EXTRA_WRONG_ARTIST = "wrong_artist";
    public static final String ACTION_SYNC = "com.vkeys.music.action.SYNC";
    /** Cycles list loop -> single loop -> shuffle -> sequential. */
    public static final String ACTION_CYCLE_PLAY_MODE = "com.vkeys.music.action.CYCLE_PLAY_MODE";
    /** Jumps to {@link #EXTRA_QUEUE_INDEX} of the current queue. */
    public static final String ACTION_PLAY_INDEX = "com.vkeys.music.action.PLAY_INDEX";
    /** 睡眠定时：设置分钟数（EXTRA_SLEEP_MINUTES），0 表示取消；-1 表示播完当前曲。 */
    public static final String ACTION_SET_SLEEP = "com.vkeys.music.action.SET_SLEEP";
    /** 切换图形均衡器预设（EXTRA_EQ_PRESET）。 */
    public static final String ACTION_SET_EQ = "com.vkeys.music.action.SET_EQ";
    public static final String EXTRA_EQ_PRESET = "eq_preset";
    /** 切换自动 EQ（EXTRA_EQ_AUTO）。 */
    public static final String ACTION_SET_EQ_AUTO = "com.vkeys.music.action.SET_EQ_AUTO";
    public static final String EXTRA_EQ_AUTO = "eq_auto";
    public static final String ACTION_SET_EQ_CUSTOM = "com.vkeys.music.action.SET_EQ_CUSTOM";
    public static final String EXTRA_EQ_GAINS = "eq_custom_gains";
    /** 队列编辑：把 EXTRA_QUEUE_FROM 位置的歌曲移到 EXTRA_QUEUE_TO。 */
    public static final String ACTION_QUEUE_MOVE = "com.vkeys.music.action.QUEUE_MOVE";
    /** 队列编辑：删除 EXTRA_QUEUE_INDEX 位置的歌曲。 */
    public static final String ACTION_QUEUE_REMOVE = "com.vkeys.music.action.QUEUE_REMOVE";
    /** 把一首歌插到正在播放的下一首（EXTRA_QUEUE_JSON 传单首歌）。 */
    public static final String ACTION_PLAY_NEXT = "com.vkeys.music.action.PLAY_NEXT";
    /** 设置播放倍速（EXTRA_SPEED，浮点）。 */
    public static final String ACTION_SET_SPEED = "com.vkeys.music.action.SET_SPEED";

    public static final String BROADCAST_STATE = "com.vkeys.music.STATE";

    /**
     * Bridge for the download button: the URL the service is streaming right now, and the
     * headers that stream needs.
     *
     * <p>Published on the main thread as one immutable snapshot instead of being shipped through
     * a broadcast, because the snapshot is only meaningful while it is current: a URL from two
     * seconds ago may already have been re-minted, and a download started against the old one
     * would 403. The player reads it at the instant the user taps.</p>
     */
    static final class NowPlaying {
        final String url;
        final Map<String, String> headers;
        final Song song;

        NowPlaying(String url, Map<String, String> headers, Song song) {
            this.url = url;
            this.headers = headers;
            this.song = song;
        }
    }

    private static volatile NowPlaying nowPlaying = null;

    /** The current stream, or null when nothing has been prepared (or it was just released). */
    static NowPlaying currentStream() {
        NowPlaying snapshot = nowPlaying;
        if (snapshot == null || snapshot.url == null || snapshot.url.isEmpty()) return null;
        return snapshot;
    }
    public static final String EXTRA_SONG_ID = "song_id";
    public static final String EXTRA_MID = "mid";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_ARTIST = "artist";
    public static final String EXTRA_ALBUM = "album";
    /**
     * Album mid, so the receiving side can rebuild the official cover. Without it a song handed
     * across an Intent lost its artwork the moment it started playing.
     */
    public static final String EXTRA_ALBUM_MID = "album_mid";
    public static final String EXTRA_COVER = "cover";
    public static final String EXTRA_PAY = "pay";
    public static final String EXTRA_DURATION_SEC = "duration_sec";
    public static final String EXTRA_SEEK_MS = "seek_ms";
    public static final String EXTRA_QUEUE_JSON = "queue_json";
    public static final String EXTRA_QUEUE_INDEX = "queue_index";
    /** 睡眠定时的分钟数（0=取消，-1=播完当前曲）。 */
    public static final String EXTRA_SLEEP_MINUTES = "sleep_minutes";
    public static final String EXTRA_QUEUE_FROM = "queue_from";
    public static final String EXTRA_QUEUE_TO = "queue_to";
    /** 播放倍速（浮点）。 */
    public static final String EXTRA_SPEED = "speed";

    public static final String EXTRA_PLAYING = "state_playing";
    public static final String EXTRA_PREPARED = "state_prepared";
    public static final String EXTRA_LOADING = "state_loading";
    public static final String EXTRA_POSITION_MS = "state_position";
    /**
     * Non-zero only on the single broadcast that follows a cold-start resume seek: the offset the
     * player jumped to. The UI turns it into a one-shot "已为您续播上次内容" confirmation.
     */
    public static final String EXTRA_RESUMED_FROM_MS = "state_resumed_from";
    public static final String EXTRA_DURATION_MS = "state_duration";
    public static final String EXTRA_OVERLAY_ON = "state_overlay";
    public static final String EXTRA_ERROR = "state_error";
    public static final String EXTRA_LYRICS = "state_lyrics";
    public static final String EXTRA_SOURCE_STATUS = "state_source_status";
    public static final String EXTRA_PREVIEW = "state_preview";
    public static final String EXTRA_HAS_NEXT = "state_has_next";
    public static final String EXTRA_HAS_PREV = "state_has_prev";
    public static final String EXTRA_OVERLAY_LOCKED = "state_overlay_locked";
    /** Current {@link PlayMode#id}. */
    public static final String EXTRA_PLAY_MODE = "state_play_mode";
    /** Human readable play mode, so the UI never has to duplicate the table. */
    public static final String EXTRA_PLAY_MODE_LABEL = "state_play_mode_label";
    public static final String EXTRA_PLAY_MODE_GLYPH = "state_play_mode_glyph";
    /** Drawable resource id of the play-mode icon, so the UI never has to map modes itself. */
    public static final String EXTRA_PLAY_MODE_ICON = "state_play_mode_icon";
    public static final String EXTRA_QUEUE_SIZE = "state_queue_size";
    public static final String EXTRA_QUEUE_POSITION = "state_queue_position";
    public static final String EXTRA_QUEUE_TITLES = "state_queue_titles";
    public static final String EXTRA_QUEUE_ARTISTS = "state_queue_artists";
    /** 睡眠定时剩余毫秒；0 表示未设置。UI 用它显示"定时 xx:xx"。 */
    public static final String EXTRA_SLEEP_REMAINING_MS = "state_sleep_remaining";
    /** 睡眠定时模式：0=关闭，1=倒计时，2=播完当前曲。 */
    public static final String EXTRA_SLEEP_MODE = "state_sleep_mode";
    /** 当前播放倍速。 */
    public static final String EXTRA_SPEED_VALUE = "state_speed";
    /** True when the audible stream is a substituted version whose length differs. */
    public static final String EXTRA_DURATION_MISMATCH = "state_duration_mismatch";
    /** Source label that supplied the substituted stream. */
    public static final String EXTRA_MISMATCH_SOURCE = "state_mismatch_source";
    /** Absolute millisecond difference between the substituted stream and the original. */
    public static final String EXTRA_MISMATCH_DELTA_MS = "state_mismatch_delta";

    /** Source that produced a working stream for the song. */
    public static final String EXTRA_RESOLVED_SOURCE_ID = "resolved_source_id";
    public static final String EXTRA_RESOLVED_SOURCE_NAME = "resolved_source_name";

    private static final String PREFS_QUEUE = "playback_queue";
    private static final String PREFS_SPEED = "playback_speed";
    /** 播放倍速，默认 1x；切换歌曲时重新应用到新 MediaPlayer。 */
    private float playbackSpeed = 1.0f;
    private static final String KEY_QUEUE_JSON = "queue_json";
    private static final String KEY_QUEUE_INDEX = "queue_index";
    /** Playback offset (ms) of the song at {@link #KEY_QUEUE_INDEX}, for cold-start resume. */
    private static final String KEY_POSITION_MS = "position_ms";
    /** mid of the song the offset belongs to, so a changed queue cannot resume into the wrong track. */
    private static final String KEY_SAVED_MID = "saved_mid";
    private static final String KEY_SAVED_AT = "saved_at";
    /** In-app switch for cold-start resume; on unless the user turns it off. */
    static final String KEY_RESUME_ENABLED = "resume_enabled";
    /** How often the ticker writes the position; two seconds is invisible to the user. */
    private static final long POSITION_SAVE_INTERVAL_MS = 2000L;
    /** The queue is persisted so a restarted service still knows its neighbours. */
    private static final int MAX_PERSISTED = 300;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService networkExecutor;
    private ExecutorService sourceExecutor;
    private ExecutorService probeExecutor;
    private MediaPlayer player;
    private Song currentSong;
    private List<Song> queue = Collections.emptyList();
    private int queueIndex = -1;
    private PlayMode playMode = PlayMode.LOOP_ALL;
    /** Generator for shuffle; seeded from the clock once per process. */
    private final java.util.Random random = new java.util.Random(System.nanoTime());
    private List<LrcLine> lyrics = Collections.emptyList();
    private String lyricText = "";
    private LyricsOverlay overlay;
    private SourceRepository sourceRepository;
    private List<MusicSource> activeSources = Collections.emptyList();
    private MusicSource activeSource;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;

    /** Queue of URLs belonging to the source currently being attempted. */
    private List<String> sourceUrls = new ArrayList<>();
    private int sourceUrlIndex = 0;

    private int generation = 0;
    private int prepareToken = 0;
    private int lastPositionMs = 0;
    private int durationMs = 0;
    private boolean prepared = false;
    private boolean playing = false;
    private boolean loading = false;
    private boolean preview = false;
    private boolean foregroundStarted = false;
    private boolean restoredOverlay = false;
    private String error = "";
    private String sourceStatus = "";
    private Runnable prepareTimeout;
    private Runnable overallTimeout;

    /** Number of links discarded so far because their duration did not match. */
    private int durationRejects = 0;
    /** Url -> probe handed back by any source in this song's strict pass, and its outcome. */
    private final Map<String, Probe> probed = new HashMap<>();
    private final List<Probe> rejectedProbes = new ArrayList<>();
    /** Relaxed-pass probes are resolved in parallel and claimed here one by one. */
    private final Map<String, List<FallbackJob>> fallbackJobs = new HashMap<>();
    private final List<FallbackJob> fallbackOrder = new ArrayList<>();
    private int fallbackStarted = 0;
    private Runnable fallbackStagger;
    /** Index (in rejectedProbes) of the rejected stream currently being preparation-tested. */
    private int playingProbeIndex = -1;
    /** URL handed to the player last; lets a failed fallback be excluded from the next pick. */
    private String preparingUrl = "";

    /**
     * Executor dedicated to one concurrent race. Every racing task checks {@link #raceId}; when a
     * race is superseded (song changed, user skipped, proxy switched off) the old executor is
     * shut down so long network calls from the losing sources are interrupted instead of
     * quietly completing in the background.
     */
    private ExecutorService raceExecutor;
    /**
     * Lyric-alignment analysis. Deliberately a single dedicated thread: decoding 30 s of audio
     * is CPU-bound and must never compete with the main thread or the source race.
     */
    private ExecutorService vadExecutor;
    /** 歌词竞速专用线程池（不阻塞音源竞速线程）。 */
    private ExecutorService lyricExecutor;
    /** 每次歌词竞速的令牌；音源自带歌词或换歌后旧结果作废。只在主线程读写。 */
    private int lyricRaceToken = 0;
    /** Final onset shift applied to the current song's lyrics, 0 when not aligned. */
    private long lyricShiftMs = 0;
    /** Bumped whenever lyrics or the song change, so a late analysis cannot patch them. */
    private int lyricToken = 0;
    /**
     * Stream currently being played plus the source that produced it. Kept so the VAD pass can
     * be (re)started when the lyrics arrive after playback already began, which is the common
     * case because lyric fetching is asynchronous.
     */
    private String activeStreamUrl = "";
    private MusicSource activeStreamSource;
    /** True once the onset analysis was queued for {@link #activeStreamUrl}. */
    private boolean onsetAnalysisStarted = false;
    /** Onset shift measured by the ensemble vote, applied once lyrics are available. */
    private long measuredOnsetMs = 0;
    /** True when the stream currently playing came from the relaxed/last-resort pass. */
    private boolean activeStreamIsFallback = false;
    /** Monotonic id of the current race; stale in-flight results are compared against it. */
    private int raceId = 0;
    /** True while a race is in progress, so the last finisher knows it is the end of the pool. */
    private boolean raceActive = false;
    /** Indices of sources that already answered (with or without a link) in the current race. */
    private final List<Integer> raceResolved = new ArrayList<>();
    /** Arrived-but-not-yet-prepared links, keyed by the source index they belong to. */
    private final Map<Integer, List<String>> raceCandidates = new LinkedHashMap<>();
    /** Sources still resolving in the current race. */
    private int racePending = 0;
    /** Source index currently being preparation-tested, -1 when none. */
    private int racePreparing = -1;
    /** Source index that won the current race, -1 before there is a winner. */
    private int raceWinner = -1;
    /** First source that came back empty; used for the status line when the pool is exhausted. */
    private int raceStuck = -1;
    private long raceStartedAt = 0L;

    // ── "换一个音源" rotation ────────────────────────────────────────────────────────
    /**
     * Sources the user has rotated past for the current song, most recent last.
     *
     * <p>Reswitch used to re-run the very same race, so the fastest source won again and "重新搜索"
     * appeared to do nothing. We now skip the sources already tried for this song (up to three),
     * which makes every tap land on a genuinely different one. Reset whenever the song changes.</p>
     */
    private final java.util.List<String> rotatedSourceIds = new java.util.ArrayList<>();
    /** Song key the rotation state belongs to; any other song starts a fresh rotation. */
    private String rotationSongKey = "";
    /** Max number of distinct sources the rotation offers before wrapping around. */
    private static final int ROTATION_LIMIT = 3;
    /**
     * Source ids whose trial rung has already been asked in the current song. One trial per
     * source per attempt keeps the ladder from looping when the trial also comes back empty.
     */
    private final java.util.Set<String> trialsAttempted = new java.util.HashSet<>();
    /**
     * The sources actually raced this round: {@link #activeSources} minus anything in breaker
     * cooldown, or the full pool when everything is cooling down. Every index handed to
     * {@link #raceCandidates} is an index into <em>this</em> list, so it must never be confused
     * with {@link #activeSources} once a source has been skipped.
     */
    private final List<MusicSource> raceSources = new ArrayList<>();
    /**
     * Sources that answered cleanly "not in my catalogue" during this song. Only a round where
     * most of the pool gave such an answer is trustworthy enough to cache as "no source".
     */
    private final java.util.Set<String> cleanNoMatchSources = new java.util.HashSet<>();
    /** Sources that actually ran in this song, so the negative-cache confidence is measurable. */
    private final java.util.Set<String> runSources = new java.util.HashSet<>();
    /**
     * Set when the user pressed "强制重试": the round's verdict must not be cached (it exists to
     * prove the cache wrong), and the stale entry was already dropped before it started.
     */
    private boolean bypassNegativeCache = false;

    /**
     * Best last-resort stream discovered so far. Played after every relaxed probe has failed,
     * and only if it still produces audio.
     */
    private Mismatched mismatchCandidate;
    /** Sources whose relaxed pass has already produced the candidate above. */
    private final List<String> mismatchOrigins = new ArrayList<>();
    /** Set once the relaxed pass has fully failed: nothing else can be tried. */
    private boolean relaxedExhausted = false;
    /** Currently playing stream is a last-resort substituted version. */
    private boolean durationMismatch = false;

    // ---- 睡眠定时 ---------------------------------------------------------------
    /** 0=off, 1=countdown, 2=finish-current-track. */
    private int sleepMode = 0;
    private long sleepRemainingMs = 0L;
    private long sleepDeadline = 0L;
    private final Runnable sleepTicker = new Runnable() {
        @Override
        public void run() {
            if (sleepMode != 1 || sleepDeadline <= 0L) return;
            sleepRemainingMs = Math.max(0L, sleepDeadline - System.currentTimeMillis());
            if (sleepRemainingMs <= 0L) {
                Log.i(TAG, "sleep timer elapsed, fading out");
                fadeOutAndPause();
                return;
            }
            if (sleepRemainingMs <= 300000L
                    && UserPrefs.sp(PlaybackService.this).getBoolean("sleep_fade_5m", true)) {
                MediaPlayer cur = activePlayer();
                if (cur != null && playing) {
                    try {
                        float k = Math.max(0.08f, sleepRemainingMs / 300000f);
                        cur.setVolume(effectiveVolume() * k, effectiveVolume() * k);
                    } catch (Exception ignored) {
                    }
                }
            }
            broadcastState(false);
            mainHandler.postDelayed(this, 1000L);
        }
    };
    /** The current attempt came from the resolved-URL cache rather than the source pool. */
    private boolean cachedPlayback = false;
    /**
     * 当前正在播放的是缓存"替代"（低缓存）：只是先出声，不算竞速结果；正常解析/竞速仍在进行，
     * 高音质流准备好后会无缝接管。缓存永远不会因为高音质失败而被中断。
     */
    private boolean cacheStandIn = false;
    /**
     * 替代播放器：高音质候选正在打开时，缓存播放器被移到这个字段继续出声，新流 onPrepared
     * 通过后才停掉它并从同一进度接管。与 {@link #cacheStandIn} 一起判断"是否处于缓存替代阶段"。
     */
    private MediaPlayer standInPlayer = null;
    private String degradedSourceName = "";
    private long degradedDeltaMs = 0;

    private boolean isScreenInteractive() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Exception e) {
            return true;
        }
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            final MediaPlayer active = activePlayer();
            if (active == null || !prepared) return;
            try {
                lastPositionMs = active.getCurrentPosition();
                if (durationMs <= 0) durationMs = active.getDuration();
            } catch (Exception ignored) {
            }
            boolean screenOn = isScreenInteractive();
            if (overlay.isShowing()) overlay.setPosition(lastPositionMs);
            // Keep the saved offset close to reality without writing on every tick.
            savePositionThrottled();
            // 熄屏播放时无需每 400ms 唤醒 UI 刷新进度条（通知栏/锁屏进度由系统时钟推进）。
            if (screenOn || overlay.isShowing()) broadcastState(false);
            // Crossfade is decided on the tick, before the natural onCompletion fires. When it
            // actually starts it re-posts the ticker itself, so stop this run's chained post.
            if (maybeStartCrossfade()) return;
            if (playing) mainHandler.postDelayed(this, screenOn && Foreground.isForeground()
                    ? 400L : (crossfadeMs > 0 ? 600L : (screenOn ? 800L : 1200L)));
        }
    };

    /**
     * 自动切歌的交叉淡化。只在最安全的窗口触发：
     * <ul>
     *   <li>用户开启了 crossfade，且当前没有正在淡化、没有暂停；</li>
     *   <li>不是试听片段、不是缓存替代阶段、不是"播完当前曲"睡眠定时；</li>
     *   <li>确实是自动连续播放（顺序最后一首 / 单曲循环不交叉）；</li>
     *   <li>下一首已经预热就绪——这是关键：预热播放器已经打开 CDN 连接，起播是毫秒级的，
     *       不会出现"旧歌淡出完了新歌还没出来"的静音空窗；没预热就干脆不交叉，走原硬切。</li>
     * </ul>
     * 旧播放器被摘到 fadeOutPlayer 淡出并解除 completion 监听，因此它播完不会二次触发
     * onTrackFinished；新歌在起播点（{@link #adoptWarmPlayer} / preparePlayer）按 crossfadeRequested
     * 从 0 淡入。竞速、降级、队列逻辑一行没改。
     *
     * @return true 表示已经启动交叉淡化（调用方应停止本轮 ticker 链）
     */
    private boolean maybeStartCrossfade() {
        crossfadeMs = readCrossfadeMs(this);
        if (crossfadeMs <= 0 || crossfading || !playing || !prepared) return false;
        if (sleepMode == 2) return false;
        if (preview || standInActive() || currentSong == null) return false;
        if (queue.isEmpty() || queueIndex < 0 || queueIndex >= queue.size()) return false;
        if (durationMs <= 0 || lastPositionMs <= 0) return false;
        // 缓存替代播到尾部时按"有效结尾"触发，避免歌曲尾部的长静音造成过渡空档。
        int endMs = durationMs;
        if (cacheEffectiveEndMs > 0 && cacheEffectiveEndMs <= durationMs) endMs = cacheEffectiveEndMs;
        long remaining = endMs - lastPositionMs;
        // Enter the fade window only once, and never within the first tick (position ~ duration).
        if (remaining > crossfadeMs || remaining <= 0) return false;
        int next = playMode.nextIndex(queueIndex, queue.size(), random);
        if (next < 0 || next == queueIndex) return false;
        final Song nextSong = queue.get(next);
        if (nextSong == null || nextSong.isLocalFile() || !nextSong.hasMid()) return false;
        if (!PrewarmPlayer.get().isReadyFor(RouteCache.keyOf(nextSong))) return false;

        final MediaPlayer outgoing = player;
        if (outgoing == null) return false;

        crossfading = true;
        // Detach the old player: null its listeners so its natural completion cannot advance the
        // queue a second time, and clear `player` so beginSong's releasePlayer() leaves it alone.
        try {
            outgoing.setOnCompletionListener(null);
            outgoing.setOnErrorListener(null);
        } catch (Exception ignored) {
        }
        fadeOutPlayer = outgoing;
        player = null;
        crossfadeRequested = true;

        final float from = effectiveVolume();
        VolumeRamp.ramp(outgoing, from, 0f, crossfadeMs, mainHandler, VolumeRamp.EASE_OUT, () -> {
            if (fadeOutPlayer == outgoing) {
                fadeOutPlayer = null;
                releaseQuietly(outgoing);
            }
            crossfading = false;
        });

        queueIndex = next;
        saveQueue();
        Log.i(TAG, "crossfade started -> '" + nextSong.title + "' over " + crossfadeMs + "ms");
        beginSong(nextSong);
        return true;
    }

    /**
     * 起播前设置初始音量：交叉淡化时压到 0（避免漏出满音量一声），否则直接套用
     * 当前基础音量（含缓存响度增益与焦点闪避系数）。网络流该值为 1，行为不变。
     */
    private void prepareCrossfadeIn(MediaPlayer mp) {
        VolumeRamp.set(mp, crossfadeRequested ? 0f : effectiveVolume());
    }

    /** 起播后把新播放器从 0 平滑淡入到正常音量。 */
    private void finishCrossfadeIn(MediaPlayer mp) {
        if (!crossfadeRequested) return;
        crossfadeRequested = false;
        VolumeRamp.ramp(mp, 0f, effectiveVolume(), crossfadeMs, mainHandler, VolumeRamp.EASE_IN, null);
    }

    /** 耳机/蓝牙断开时系统发出 BECOMING_NOISY，自动暂停避免外放尴尬。 */
    private boolean eqDeviceReceiverRegistered = false;
    private final BroadcastReceiver eqDeviceReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, Intent intent) {
            if (audioEffects != null) {
                AudioEffects.applySavedDeviceProfile(PlaybackService.this, audioEffects);
            }
        }
    };

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                return;
            }
            if (!readNoisyPauseEnabled(context)) return;
            mainHandler.post(() -> {
                if (playing) {
                    Log.i(TAG, "audio becoming noisy: pausing to avoid speaker playback");
                    pauseInternal();
                }
            });
        }
    };
    private boolean noisyRegistered = false;

    // ---- 智能音量（响度归一化 / 焦点闪避 / 交叉淡化）-------------------------------
    /** 响度归一化增益：缓存音频离线测得的乘法增益，1f 表示不调整。 */
    private float loudnessGain = 1f;
    /** 焦点闪避中：导航/通知等短暂抢占焦点时只降音量，不暂停。 */
    private boolean ducked = false;
    /** 交叉淡化进行中：旧播放器淡出、新播放器淡入；期间不重复触发。 */
    private boolean crossfading = false;
    /** 交叉淡化时长（毫秒），0 表示关闭。 */
    private int crossfadeMs = 0;
    /** 正在淡出的旧播放器（与缓存替代 standInPlayer 完全隔离）。 */
    private MediaPlayer fadeOutPlayer = null;
    /** 本次切歌是否处于交叉淡化中；新歌起播时据此淡入。 */
    private boolean crossfadeRequested = false;
    /** 缓存替代播放时的有效结尾（毫秒），<0 表示按文件时长。 */
    private int cacheEffectiveEndMs = -1;
    /** 所有播放器共用的 audio session id，EQ 挂在其上。 */
    private int audioSessionId = 0;
    private AudioEffects audioEffects;

    private static final String PREFS_AUDIO_FX = "audio_fx";
    private static final String KEY_CROSSFADE_MS = "crossfade_ms";
    private static final int DEFAULT_CROSSFADE_MS = 3000;

    /** 用户可调的交叉淡化时长入口，供设置 UI 读写。 */
    static int readCrossfadeMs(android.content.Context context) {
        if (context == null) return DEFAULT_CROSSFADE_MS;
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .getInt(KEY_CROSSFADE_MS, DEFAULT_CROSSFADE_MS);
    }

    static void writeCrossfadeMs(android.content.Context context, int ms) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE).edit()
                .putInt(KEY_CROSSFADE_MS, ms).apply();
    }

    static boolean readLoudnessEnabled(android.content.Context context) {
        if (context == null) return true;
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .getBoolean("loudness_enabled", true);
    }

    static void writeLoudnessEnabled(android.content.Context context, boolean on) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE).edit()
                .putBoolean("loudness_enabled", on).apply();
    }

    private static float clampVolume(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /** 当前应有的基础音量：响度增益 × 闪避系数。 */
    private float effectiveVolume() {
        return clampVolume(loudnessGain * (ducked ? 0.35f : 1f));
    }

    /**
     * 焦点闪避：短暂失去焦点（导航语音、通知、来电）时把音量平滑降到 35%，不暂停；
     * 焦点回来后平滑升回。只有永久失去焦点才真正暂停（见 focusListener）。
     */
    private void duck(boolean on) {
        if (ducked == on) return;
        ducked = on;
        MediaPlayer mp = activePlayer();
        if (mp == null) return;
        float from = clampVolume(loudnessGain * (on ? 1f : 0.35f));
        float to = clampVolume(loudnessGain * (on ? 0.35f : 1f));
        VolumeRamp.ramp(mp, from, to, on ? 250 : 400, mainHandler, VolumeRamp.LINEAR, null);
    }

    private static final String KEY_NOISY_PAUSE = "noisy_pause_enabled";
    private static final String KEY_CROSS_APP_MODE = "cross_app_mode";
    private static final String KEY_BT_AUTO_RESUME = "bt_auto_resume";
    private static final String KEY_RESUME_AFTER_INTERRUPT = "resume_after_interrupt";

    static boolean readNoisyPauseEnabled(android.content.Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .getBoolean(KEY_NOISY_PAUSE, true);
    }
    static void writeNoisyPauseEnabled(android.content.Context c, boolean on) {
        c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .edit().putBoolean(KEY_NOISY_PAUSE, on).apply();
    }
    static int readCrossAppMode(android.content.Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .getInt(KEY_CROSS_APP_MODE, 0);
    }
    static void writeCrossAppMode(android.content.Context c, int mode) {
        c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .edit().putInt(KEY_CROSS_APP_MODE, mode).apply();
    }
    static boolean readBtAutoResume(android.content.Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .getBoolean(KEY_BT_AUTO_RESUME, false);
    }
    static void writeBtAutoResume(android.content.Context c, boolean on) {
        c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .edit().putBoolean(KEY_BT_AUTO_RESUME, on).apply();
    }
    static boolean readResumeAfterInterrupt(android.content.Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .getBoolean(KEY_RESUME_AFTER_INTERRUPT, true);
    }
    static void writeResumeAfterInterrupt(android.content.Context c, boolean on) {
        c.getApplicationContext().getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .edit().putBoolean(KEY_RESUME_AFTER_INTERRUPT, on).apply();
    }

    /** crossAppMode：0=跟随系统原逻辑，1=只压低不暂停，2=暂停并在对方音乐停止后自动接着播。 */
    private volatile boolean pausedByCrossApp = false;
    private volatile boolean pausedByInterrupt = false;
    private int interruptResumePosMs = 0;
    private long crossAppWatchDeadline = 0L;
    private final Runnable crossAppResumeTick = new Runnable() {
        @Override public void run() {
            if (!pausedByCrossApp || readCrossAppMode(PlaybackService.this) != 2) return;
            if (System.currentTimeMillis() > crossAppWatchDeadline) {
                pausedByCrossApp = false;
                return;
            }
            boolean otherActive = false;
            try { otherActive = audioManager != null && audioManager.isMusicActive(); } catch (Exception ignored) { }
            if (!otherActive && !playing) {
                resumeAfterCrossApp();
            } else {
                mainHandler.postDelayed(this, 1500L);
            }
        }
    };
    private void scheduleCrossAppWatch() {
        crossAppWatchDeadline = System.currentTimeMillis() + 30L * 60L * 1000L;
        mainHandler.removeCallbacks(crossAppResumeTick);
        mainHandler.postDelayed(crossAppResumeTick, 1500L);
    }
    private void resumeAfterCrossApp() {
        pausedByCrossApp = false;
        mainHandler.removeCallbacks(crossAppResumeTick);
        if (!playing && prepared) togglePlayback();
    }

    private BroadcastReceiver btAutoResumeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !"android.bluetooth.device.action.ACL_CONNECTED".equals(intent.getAction())) return;
            mainHandler.post(() -> {
                if (!playing && prepared && !pausedByCrossApp) togglePlayback();
            });
        }
    };
    private boolean btReceiverRegistered = false;

    private void applyAudioGuardSettings() {
        // 若切换模式时仍处于外部应用导致的暂停/压低中，先复位到正常状态
        if (pausedByCrossApp) resumeAfterCrossApp();
        mainHandler.removeCallbacks(crossAppResumeTick);
        try {
            if (readBtAutoResume(this) && !btReceiverRegistered) {
                registerReceiver(btAutoResumeReceiver,
                        new IntentFilter("android.bluetooth.device.action.ACL_CONNECTED"));
                btReceiverRegistered = true;
            } else if (!readBtAutoResume(this) && btReceiverRegistered) {
                unregisterReceiver(btAutoResumeReceiver);
                btReceiverRegistered = false;
            }
        } catch (Exception e) {
            Log.w(TAG, "bt auto resume receiver failed: " + e.getMessage());
        }
    }

    private final AudioManager.OnAudioFocusChangeListener focusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int focusChange) {
                    final int mode = readCrossAppMode(PlaybackService.this);
                    if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                        pausedByInterrupt = false;
                        mainHandler.post(() -> {
                            if (mode == 2 && playing) {
                                pausedByCrossApp = true;
                                pauseInternal();
                                scheduleCrossAppWatch();
                            } else if (mode == 1) {
                                duck(true);
                            } else {
                                pauseInternal();
                            }
                        });
                    } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                            || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        mainHandler.post(() -> {
                            // 来电 / 微信语音等临时打断：立即暂停并记住秒数，对方挂断后从原位续播
                            if (readResumeAfterInterrupt(PlaybackService.this) && playing && !pausedByCrossApp) {
                                pausedByInterrupt = true;
                                interruptResumePosMs = lastPositionMs;
                                pauseInternal();
                            } else if (mode == 2 && playing) {
                                pausedByCrossApp = true;
                                pauseInternal();
                                scheduleCrossAppWatch();
                            } else {
                                duck(true);
                            }
                        });
                    } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                        mainHandler.post(() -> {
                            if (pausedByInterrupt && readResumeAfterInterrupt(PlaybackService.this)) {
                                pausedByInterrupt = false;
                                duck(false);
                                if (!playing && prepared) {
                                    if (interruptResumePosMs > 0) seekTo(interruptResumePosMs);
                                    togglePlayback();
                                }
                            } else if (pausedByCrossApp && mode == 2) resumeAfterCrossApp();
                            else duck(false);
                        });
                    }
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        serviceRunning = true;
        networkExecutor = Executors.newFixedThreadPool(3);
        sourceExecutor = Executors.newCachedThreadPool();
        probeExecutor = Executors.newCachedThreadPool();
        lyricExecutor = Executors.newCachedThreadPool();
        // One thread on purpose: VAD analysis is CPU-bound and only one song is aligned at a time.
        vadExecutor = Executors.newSingleThreadExecutor();
        overlay = new LyricsOverlay(this);
        Foreground.addListener(foregroundWatcher);
        sourceRepository = new SourceRepository(this);
        playMode = PlayMode.load(this);
        playbackSpeed = getSharedPreferences(PREFS_SPEED, MODE_PRIVATE)
                .getFloat("value", 1.0f);
        if (playbackSpeed < 0.5f || playbackSpeed > 3.0f) playbackSpeed = 1.0f;
        crossfadeMs = readCrossfadeMs(this);
        loudnessGain = getSharedPreferences(PREFS_AUDIO_FX, MODE_PRIVATE)
                .getFloat("loudness_gain", 1.0f);
        restoreQueue();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        // 所有播放器共享一个 audio session，EQ 只需一个实例即可全局生效。
        audioSessionId = AudioEffects.newSharedSessionId(this);
        audioEffects = AudioEffects.get(audioSessionId);
        if (audioEffects != null) {
            audioEffects.setCustomGains(AudioEffects.loadCustomGains(this));
            audioEffects.applyPreset(AudioEffects.loadPreset(this));
        }
        try {
            IntentFilter eqFilter = new IntentFilter();
            eqFilter.addAction("android.bluetooth.a2dp.action.CONNECTION_STATE_CHANGED");
            eqFilter.addAction(AudioManager.ACTION_HEADSET_PLUG);
            registerReceiver(eqDeviceReceiver, eqFilter);
            eqDeviceReceiverRegistered = true;
        } catch (Exception e) {
            Log.w(TAG, "register eq device receiver failed: " + e.getMessage());
        }
        try {
            registerReceiver(noisyReceiver,
                    new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyRegistered = true;
        } catch (Exception e) {
            Log.w(TAG, "register noisy receiver failed: " + e.getMessage());
        }
        createNotificationChannel();
        // The session must exist before the first startForeground, otherwise Android renders the
        // notification as a plain alert on the first song.
        ensureMediaSession();
        // The proxy must exist before any source tries to route a stream through it; the service
        // can be started without MainActivity having run first.
        if (sourceExecutor != null) {
            sourceExecutor.execute(() -> LocalStreamProxy.get().start());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            shutdown();
            return START_NOT_STICKY;
        }

        ensureForeground();

        if (!restoredOverlay) {
            restoredOverlay = true;
            // 应用在前台时不弹悬浮歌词；切到后台后由 foregroundWatcher 自动显示。
            applyOverlayVisibilityNow();
        }

        if (intent == null) {
            broadcastState(true);
            return START_STICKY;
        }

        switch (action) {
            case ACTION_PLAY:
                pausedByCrossApp = false;
                pausedByInterrupt = false;
                playFromIntent(intent);
                break;
            case ACTION_RESUME_LAST:
                resumeLastSession();
                break;
            case ACTION_TOGGLE:
                pausedByCrossApp = false;
                pausedByInterrupt = false;
                togglePlayback();
                break;
            case ACTION_SEEK:
                seekTo(intent.getIntExtra(EXTRA_SEEK_MS, 0));
                break;
            case ACTION_NEXT:
                nextTrack();
                break;
            case ACTION_PREV:
                previousTrack();
                break;
            case ACTION_TOGGLE_OVERLAY:
                toggleOverlay();
                break;
            case ACTION_REFRESH_OVERLAY_STYLE:
                if (overlay != null) overlay.refreshAppearance();
                break;
            case ACTION_SHOW_OVERLAY:
                showOverlay();
                break;
            case ACTION_HIDE_OVERLAY:
                overlay.hide();
                broadcastState(false);
                break;
            case ACTION_TOGGLE_OVERLAY_LOCK:
                overlay.toggleLocked();
                overlay.setPosition(lastPositionMs);
                broadcastState(false);
                break;
            case ACTION_REPORT_WRONG_SOURCE:
                android.util.Log.i(TAG, "ACTION_REPORT_WRONG_SOURCE received");
                reportWrongSource(intent.getStringExtra(EXTRA_WRONG_ARTIST));
                break;
            case ACTION_RESWITCH:
                reswitch(true);
                break;
            case ACTION_FORCE_RETRY:
                forceRetry();
                break;
            case ACTION_CYCLE_PLAY_MODE:
                cyclePlayMode();
                break;
            case ACTION_PLAY_INDEX:
                playAtIndex(intent.getIntExtra(EXTRA_QUEUE_INDEX, -1));
                break;
            case ACTION_SET_SLEEP:
                setSleepTimer(intent.getIntExtra(EXTRA_SLEEP_MINUTES, 0));
                break;
            case ACTION_QUEUE_MOVE:
                moveQueueSong(intent.getIntExtra(EXTRA_QUEUE_FROM, -1),
                        intent.getIntExtra(EXTRA_QUEUE_TO, -1));
                break;
            case ACTION_QUEUE_REMOVE:
                removeQueueSong(intent.getIntExtra(EXTRA_QUEUE_INDEX, -1));
                break;
            case ACTION_PLAY_NEXT:
                playNextSong(intent.getStringExtra(EXTRA_QUEUE_JSON));
                break;
            case ACTION_SET_SPEED:
                setPlaybackSpeed(intent.getFloatExtra(EXTRA_SPEED, 1.0f));
                break;
            case ACTION_SET_EQ:
                // 选手动预设时关掉自动模式，避免下一首又被画像覆盖。
                AudioEffects.setAuto(this, intent.getBooleanExtra(EXTRA_EQ_AUTO, false));
                setEqPreset(intent.getIntExtra(EXTRA_EQ_PRESET, AudioEffects.PRESET_OFF));
                break;
            case ACTION_SET_EQ_CUSTOM:
                int[] customGains = intent.getIntArrayExtra(EXTRA_EQ_GAINS);
                if (customGains != null) {
                    AudioEffects.saveCustomGains(this, customGains);
                    if (audioEffects != null) audioEffects.setCustomGains(customGains);
                }
                AudioEffects.setAuto(this, false);
                setEqPreset(AudioEffects.PRESET_CUSTOM);
                break;
            case ACTION_SET_EQ_AUTO:
                setEqAuto(intent.getBooleanExtra(EXTRA_EQ_AUTO, true));
                break;
            case ACTION_APPLY_AUDIO_GUARD:
                applyAudioGuardSettings();
                break;
            case ACTION_SYNC:
                broadcastState(true);
                break;
            default:
                broadcastState(true);
                break;
        }
        return START_STICKY;
    }

    private void playFromIntent(Intent intent) {
        String mid = value(intent.getStringExtra(EXTRA_MID));
        String title = value(intent.getStringExtra(EXTRA_TITLE));
        // A local song's mid is "local:<uri>", which is a complete, valid identity: it carries the
        // file path the player must open. Requiring a catalogue mid here rejected every local file.
        boolean local = mid.startsWith(Song.LOCAL_MID_PREFIX);
        if (mid.isEmpty()) {
            fail("版权受限，无法播放完整版");
            return;
        }

        Song song = new Song(
                intent.getStringExtra(EXTRA_SONG_ID), mid, title,
                intent.getStringExtra(EXTRA_ARTIST),
                intent.getStringExtra(EXTRA_ALBUM),
                intent.getStringExtra(EXTRA_ALBUM_MID),
                intent.getStringExtra(EXTRA_COVER),
                intent.getStringExtra(EXTRA_PAY),
                intent.getIntExtra(EXTRA_DURATION_SEC, 0));
        queue = Song.decodeList(intent.getStringExtra(EXTRA_QUEUE_JSON));
        queueIndex = intent.getIntExtra(EXTRA_QUEUE_INDEX, -1);
        if (local) {
            // A downloaded file must never enter the resolution path, whatever the queue says.
            queueIndex = 0;
            queue = Collections.singletonList(song);
            saveQueue();
            beginSong(song);
            return;
        }
        if (queueIndex < 0 || queueIndex >= queue.size()) {
            queueIndex = -1;
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i).mid.equals(song.mid)) {
                    queueIndex = i;
                    break;
                }
            }
        }
        if (queue.isEmpty()) {
            queue = Collections.singletonList(song);
            queueIndex = 0;
        } else {
            // The tapped song must stay addressable from the queue: with a stale index, "next"
            // would jump to whatever happens to sit at that position.
            int at = queueIndex >= 0 && queueIndex < queue.size() ? queueIndex : -1;
            if (at < 0) at = indexOf(queue, song);
            if (at < 0) {
                List<Song> copy = new ArrayList<>(queue);
                copy.add(0, song);
                queue = copy;
                at = 0;
            }
            queueIndex = at;
        }
        saveQueue();
        beginSong(song);
    }

    private static int indexOf(List<Song> songs, Song song) {
        if (songs == null || song == null) return -1;
        for (int i = 0; i < songs.size(); i++) {
            Song candidate = songs.get(i);
            if (candidate == null) continue;
            if (!song.mid.isEmpty() && song.mid.equals(candidate.mid)) return i;
            if (song.mid.isEmpty() && song.title.equals(candidate.title)
                    && song.artist.equals(candidate.artist)) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------------------------
    // Local files
    // ---------------------------------------------------------------------------------

    /**
     * A pseudo-source for downloaded files.
     *
     * <p>It exists so the rest of the pipeline does not need a second code path: playback, the
     * duration gate, the notification and the desktop lyrics all keep operating on one
     * {@link MusicSource}. It never resolves anything, because a local song's URL is the file URI
     * carried by the song itself.</p>
     */
    private static final MusicSource LOCAL_SOURCE = new MusicSource(
            "local", "本地文件", "已下载到本机", false, false) {
        @Override
        public String resolve(Song song) {
            return song == null ? "" : song.id;
        }
    };

    /** Pseudo-source for a stream played back from the on-device audio cache. */
    private static final MusicSource CACHE_SOURCE = new MusicSource(
            "audio-cache", "音频缓存", "本地缓存直出", false, false) {
        @Override
        public String resolve(Song song) {
            return "";
        }
    };

    /** The desktop lyric window is suppressed while any Activity is in front (Foreground). */
    private final Runnable foregroundWatcher = new Runnable() {
        @Override
        public void run() {
            applyOverlayVisibilityNow();
            broadcastState(false);
        }
    };

    /** 桌面歌词：仅在开启开关、App 在后台且正在播放时显示；暂停或回前台隐藏但保留用户开关。 */
    private void applyOverlayVisibilityNow() {
        if (overlay == null) return;
        boolean shouldShow = overlay.isEnabledInPrefs() && !Foreground.isForeground() && playing;
        if (shouldShow) {
            if (!overlay.isShowing()) overlay.show();
        } else if (overlay.isShowing()) {
            overlay.hideTransient();
        }
    }

    /**
     * Plays one downloaded file directly from storage.
     *
     * <p>Deliberately skips the source pool, the race, the negative cache and the route cache:
     * none of them can say anything useful about a file that is already on this device, and
     * asking them would only add latency and the chance of a wrong answer.</p>
     */
    private void playLocalFile(Song song) {
        currentSong = song;
        generation++;
        final int gen = generation;
        cancelRace();
        releasePlayer();
        releaseStandIn();
        lyrics = Collections.emptyList();
        lyricText = "";
        lyricShiftMs = 0;
        measuredOnsetMs = 0;
        onsetAnalysisStarted = false;
        activeStreamUrl = song.id;
        activeStreamSource = LOCAL_SOURCE;
        activeStreamIsFallback = false;
        nowPlaying = null;
        lyricToken++;
        overlay.setLyrics(lyrics);
        overlay.setPosition(0);
        loading = true;
        error = "";
        preview = false;
        prepared = false;
        playing = false;
        lastPositionMs = 0;
        durationMs = song.durationSec * 1000;
        sourceStatus = "本地文件…";
        activeSource = LOCAL_SOURCE;
        broadcastState(false);
        updateNotification();
        Log.i(TAG, "local playback: " + song.title + " <- " + song.localPath());
        // Give MediaPlayer the file itself (an absolute path or a content URI), never a URL: there
        // is no HTTP hop, no proxy, no headers and no resolver involved.
        final String localSource = song.localPath();
        sourceUrls = new ArrayList<>();
        sourceUrls.add(localSource);
        sourceUrlIndex = 0;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (gen == generation) preparePlayer(localSource, LOCAL_SOURCE, gen, 0, false);
            }
        });
    }

    /** True when the rotation state belongs to this song (guards the fast-path re-entry). */
    private boolean keyMatchesRotation(Song song) {
        return song != null && rotationSongKey.equals(RouteCache.keyOf(song));
    }

    private void beginSong(Song song) {
        if (song == null) {
            fail("版权受限，无法播放完整版");
            return;
        }
        // ── Hard local gate, first statement in the method ─────────────────────────────
        // A downloaded file needs no resolver: the bytes are on disk. This check comes before the
        // queue, the negative cache, the race and every source, and playLocalFile() never touches
        // the network. Logged unconditionally so any future regression is visible in logcat
        // instead of being inferred from what the UI happens to show.
        if (song.isLocalFile()) {
            Log.i(TAG, "LOCAL GATE: '" + song.title + "' is a file (mid=" + song.mid
                    + ", path=" + song.localPath() + "), skipping every source");
            playLocalFile(song);
            return;
        }
        if (!song.hasMid()) {
            fail("版权受限，无法播放完整版");
            return;
        }
        // Negative-result cache: the last full round already proved this song has nothing
        // playable, so answer immediately instead of spending another half minute re-walking
        // every source, rung and relaxed pass for the same verdict.
        if (!bypassNegativeCache && NegativeCache.isCached(this, song)) {
            long left = NegativeCache.remainingMs(this, song);
            Log.i(TAG, "negative cache hit for '" + song.title + "', "
                    + (left / 1000) + "s left, not contacting any source");
            currentSong = song;
            generation++;
            cancelRace();
            releasePlayer();
            releaseStandIn();
            loading = false;
            prepared = false;
            playing = false;
            preview = false;
            sourceStatus = "";
            error = "该歌曲暂无可用音源（" + ((left + 59999) / 60000) + " 分钟后可重新尝试）";
            broadcastState(false);
            updateNotification();
            return;
        }
        bypassNegativeCache = false;
        currentSong = song;
        try {
            DiagLog.log("play", "切歌: " + song.title + " - " + song.artist + " mid=" + song.mid);
        } catch (Throwable ignored) {
        }
        // 每首歌默认中性增益；只有缓存命中分支会用离线测得的增益覆盖它。
        loudnessGain = 1f;
        cacheEffectiveEndMs = -1;
        // 自动 EQ 下先回到手动预设（无画像的歌不该顶着上一首的预设），缓存命中再覆盖。
        if (audioEffects != null && !AudioEffects.applySavedDeviceProfile(this, audioEffects)
                && AudioEffects.isAuto(this)) {
            audioEffects.applyPreset(AudioEffects.loadPreset(this));
        }
        // The preload window follows the queue position, not the song: every entry point above
        // (tap, next/prev, auto-advance, restore) funnels through here, and some of them bypass
        // playAtIndex() entirely. Re-arming is idempotent — cached and in-flight songs are
        // skipped — so calling it per song change costs nothing when the window is already warm.
        if (queueIndex >= 0 && queueIndex < queue.size()) {
            schedulePreload(queueIndex);
        }
        generation++;
        final int gen = generation;
        // Kill any race left over from the previous song before touching its state.
        cancelRace();
        releasePlayer();
        releaseStandIn();
        lyrics = Collections.emptyList();
        lyricText = "";
        // New song: any shift measured for the previous stream is meaningless now, and a
        // still-running analysis must not patch the new lyrics.
        lyricShiftMs = 0;
        measuredOnsetMs = 0;
        onsetAnalysisStarted = false;
        activeStreamUrl = "";
        activeStreamSource = null;
        activeStreamIsFallback = false;
        // A new song starts with no stream; a download must not be started against the previous
        // track's (possibly expired) link.
        nowPlaying = null;
        lyricToken++;
        overlay.setLyrics(lyrics);
        overlay.setPosition(0);
        loading = true;
        error = "";
        preview = false;
        prepared = false;
        playing = false;
        lastPositionMs = 0;
        durationMs = song.durationSec * 1000;
        sourceStatus = "准备音源…";
        activeSources = sourceRepository.playbackSources(song);
        // "换一个音源": drop the sources already tried in this rotation so a fresh, different one
        // wins. Keep at least one source even if the rotation list somehow covers the whole pool.
        if (!rotatedSourceIds.isEmpty() && keyMatchesRotation(song)) {
            List<MusicSource> rotated = new ArrayList<>();
            for (MusicSource source : activeSources) {
                if (!rotatedSourceIds.contains(source.id)) rotated.add(source);
            }
            if (!rotated.isEmpty()) activeSources = rotated;
        }
        // Sources the user has reported as "wrong version" for THIS song are skipped entirely.
        java.util.Set<String> blocked = SourceBlacklist.blockedSources(this, song);
        if (!blocked.isEmpty()) {
            List<MusicSource> filtered = new ArrayList<>();
            for (MusicSource source : activeSources) {
                if (blocked.contains(source.id)) {
                    Log.i(TAG, "skip blacklisted source " + source.name);
                } else {
                    filtered.add(source);
                }
            }
            activeSources = filtered;
        }
        if (activeSources.isEmpty()) {
            fail("这首歌的所有音源都已被你拉黑，可在设置里清空黑名单");
            return;
        }
        activeSource = null;
        cancelFallbackStagger();
        probed.clear();
        rejectedProbes.clear();
        fallbackJobs.clear();
        fallbackOrder.clear();
        fallbackStarted = 0;
        trialsAttempted.clear();
        cleanNoMatchSources.clear();
        runSources.clear();
        playingProbeIndex = -1;
        durationRejects = 0;
        mismatchCandidate = null;
        mismatchOrigins.clear();
        relaxedExhausted = false;
        durationMismatch = false;
        raceStuck = -1;
        cachedPlayback = false;
        degradedSourceName = "";
        degradedDeltaMs = 0;
        broadcastState(true);
        updateNotification();
        Log.i(TAG, "begin song=" + song.title + " artist=" + song.artist
                + " expected=" + (song.durationSec * 1000) + "ms sources=" + activeSources.size()
                + " mode=" + playMode.name() + " queue=" + queue.size() + "@" + queueIndex);

        scheduleOverallBudget(gen, 0);

        // 缓存替代起播：缓存（高音质压缩 / 低音质原样）只负责立刻出声，不当作竞速结果，
        // 也不 return —— 正常解析/竞速照常进行，拿到高音质流后在 preparePlayer 里无缝接管。
        String cachedAudio = AudioCache.cachedPathFor(this, song);
        if (cachedAudio != null) {
            cachedPlayback = false;
            cacheStandIn = true;
            // 离线测得的响度增益：缓存是压缩/原样文件，套一次乘法增益归一化音量。
            loudnessGain = readLoudnessEnabled(this) ? AudioCache.gainFor(this, song) : 1f;
            cacheEffectiveEndMs = AudioCache.effectiveEndMs(this, song);
            // 自动 EQ：按这首歌的声学画像套预设；画像缺失则维持当前（手动/关闭）预设。
            if (audioEffects != null && !AudioEffects.applySavedDeviceProfile(this, audioEffects)
                    && AudioEffects.isAuto(this)) {
                int autoPreset = AudioCache.autoEqFor(this, song);
                if (autoPreset >= 0 && autoPreset < AudioEffects.PRESET_NAMES.length) {
                    audioEffects.applyPreset(autoPreset);
                }
            }
            activeSource = CACHE_SOURCE;
            sourceStatus = "缓存播放中 · 正在获取高音质…";
            broadcastState(false);
            Log.i(TAG, "audio-cache stand-in for '" + song.title + "' -> " + cachedAudio);
            preparePlayer(cachedAudio, CACHE_SOURCE, gen, -1, false);
            backgroundLyrics(song, gen);
            startRace(gen);
            return;
        }

        // Fast path: a fresh cached URL skips the whole pool and starts instantly.
        RouteCache.Entry cached = RouteCache.lookup(this, song);
        if (cached != null) {
            MusicSource cachedSource = findSource(cached.sourceId);
            if (cachedSource != null) {
                cachedPlayback = true;
                // The cache path never enters trySource(), so activeSource must be restored here
                // or "report wrong source" would have nothing to ban.
                activeSource = cachedSource;
                sourceStatus = "缓存命中 · " + cachedSource.playbackLabel() + "，正在连接…";
                broadcastState(false);
                preparePlayer(cached.url, cachedSource, gen, -1, false);
                backgroundLyrics(song, gen);
                return;
            }
        }

        // Second fast path: the preload window resolved this song moments ago while the previous
        // track was still playing. It is deliberately checked after the persistent RouteCache
        // (which records what actually played) and before the race, because it still saves the
        // search-and-mint round trip even though the media connection has to be opened.
        PreloadCache.Link preloaded = PreloadCache.get().lookup(song);
        if (preloaded != null) {
            MusicSource preloadedSource = findSource(preloaded.sourceId);
            if (preloadedSource != null) {
                cachedPlayback = true;
                activeSource = preloadedSource;
                sourceStatus = "预加载命中 · " + preloadedSource.playbackLabel() + "，正在连接…";
                broadcastState(false);
                Log.i(TAG, "preload hit for '" + song.title + "' via " + preloaded.sourceId
                        + " age=" + (System.currentTimeMillis() - preloaded.resolvedAt) + "ms");
                preparePlayer(preloaded.url, preloadedSource, gen, -1, false);
                backgroundLyrics(song, gen);
                return;
            }
            // The source it came from is gone from this pool (disabled, blacklisted): the entry
            // is unusable, so drop it rather than retrying it on every play.
            PreloadCache.get().invalidate(song);
        }

        // Third fast path, and the only one that removes the spinner rather than just a request:
        // the spare player for this song already reached onPrepared while the previous track was
        // playing. isReady() is the state machine's own flag, set only from onPrepared, so a
        // false here — still preparing, failed, timed out, expired — simply falls through to the
        // paths below. That is the seamless degradation: the user never waits for the warm path.
        if (PrewarmPlayer.get().isReadyFor(RouteCache.keyOf(song))) {
            if (adoptWarmPlayer(song, gen)) {
                backgroundLyrics(song, gen);
                return;
            }
            // Adoption was refused (wrong duration, dead source): the slot has been dropped by
            // adoptWarmPlayer, so continue with the normal route.
            Log.w(TAG, "预热接管被拒绝，回落到常规路径");
        } else {
            Log.i(TAG, "预热未就绪，走常规路径 (" + PrewarmPlayer.get().stateLabel() + ")");
        }

        startRace(gen);

        // Lyrics are requested only now, after the sources are walking. This ordering is load
        // bearing: backgroundLyrics() asks the *winning* source for its own lyrics first, and that
        // field is only set once a source has produced a stream, so starting the request earlier
        // (as this code used to, from every path including the cached ones) made the source-first
        // branch read null and fall straight through to the global lookup -- the exact bug that
        // made "audio source's own lyrics take priority" silently never work.
        backgroundLyrics(song, gen);
    }


    /**
     * Adopts the pre-warmed player as the live one.
     *
     * <p>Order is deliberate and load bearing:</p>
     *
     * <ol>
     *   <li><b>Silence the old player first.</b> {@code stop()} then release, before the new one
     *       is started. Starting first would put two decoders on one output for a few
     *       milliseconds of overlapped audio — the classic double-audio artefact.</li>
     *   <li><b>Validate before starting.</b> A warm stream whose duration no longer matches the
     *       track is dropped, and the caller falls back to the pool. Playing the wrong length
     *       silently is worse than a second of loading.</li>
     *   <li><b>Re-acquire audio focus</b> only once the old player is gone, so focus is never
     *       held on behalf of a released stream.</li>
     * </ol>
     *
     * @return true when the warm player is now playing; false when the caller must fall back
     */
    private boolean adoptWarmPlayer(final Song song, final int gen) {
        final String songKey = RouteCache.keyOf(song);
        final PrewarmPlayer.Handover handover = PrewarmPlayer.get().take(songKey);
        if (handover == null) return false;
        final MediaPlayer mp = handover.player;
        final int warmDuration = handover.durationMs;
        final int expected = song.durationSec * 1000;

        // Resolve which source the warm stream came from. It travels with the handover, because
        // the slot has already been cleared; a stream with no source could not be labelled or
        // banned, so it is not adopted.
        MusicSource source = findSource(handover.sourceHint);
        if (source == null) {
            Log.w(TAG, "预热接管放弃：无法确定音源 (" + handover.sourceHint + ")");
            releaseQuietly(mp);
            return false;
        }
        if (warmDuration <= 0) {
            Log.w(TAG, "预热接管放弃：时长未知");
            releaseQuietly(mp);
            return false;
        }
        if (source.isStrictDuration() && expected > 0
                && Math.abs(warmDuration - expected) > source.durationToleranceMs()) {
            Log.w(TAG, "预热接管放弃：时长不符 warm=" + warmDuration + "ms expected=" + expected
                    + "ms delta=" + Math.abs(warmDuration - expected) + "ms");
            PreloadCache.get().invalidate(song);
            releaseQuietly(mp);
            return false;
        }

        // ── 1. old player down, before anything new makes sound ──────────────────────────
        stopOldPlayerForHandover();

        // ── 2. hand the prepared player in ──────────────────────────────────────────────
        final int token = ++prepareToken;
        player = mp;
        preparingUrl = "";
        loading = false;
        prepared = true;
        playing = true;
        preview = false;
        error = "";
        durationMismatch = false;
        degradedSourceName = "";
        degradedDeltaMs = 0;
        durationMs = warmDuration;
        lastPositionMs = 0;
        activeSource = source;
        cachedPlayback = false;
        if (NegativeCache.isCached(this, song)) NegativeCache.invalidate(this, song);
        cancelOverallTimeout();
        cancelFallbackStagger();
        cancelRace();

        mp.setOnErrorListener((mediaPlayer, what, extra) -> {
            if (gen != generation || token != prepareToken || mediaPlayer != player) return true;
            Log.e("Prewarm", "预热播放器运行中出错: " + what + " - " + extra);
            cancelPrepareTimeout();
            releasePlayer();
            onAttemptFailed(source, gen, -1, sourceUrlIndex, "播放器错误：" + what + "/" + extra,
                    false);
            return true;
        });
        mp.setOnCompletionListener(mediaPlayer -> {
            if (mediaPlayer != player) return;
            playing = false;
            prepared = false;
            try {
                lastPositionMs = mediaPlayer.getDuration();
            } catch (Exception ignored) {
            }
            stopTicker();
            overlay.setPosition(lastPositionMs);
            broadcastState(false);
            updateNotification();
            mainHandler.postDelayed(() -> onTrackFinished(gen), 150L);
        });

        // ── 3. focus, then sound ────────────────────────────────────────────────────────
        requestAudioFocus();
        prepareCrossfadeIn(mp);
        try {
            mp.start();
        } catch (Exception e) {
            Log.e("Prewarm", "预热播放器 start 异常: " + e, e);
            releaseQuietly(mp);
            player = null;
            prepared = false;
            playing = false;
            crossfadeRequested = false;
            onAttemptFailed(source, gen, -1, sourceUrlIndex, "播放器启动失败", false);
            return false;
        }
        finishCrossfadeIn(mp);
        scheduleTicker();
        sourceStatus = "预热秒播 · " + source.playbackLabel();
        // Carry the URL the warm player was opened with. It used to be blanked here, which made
        // every subtitle lookup for a warm-adopted stream read an empty URL and give up — so a
        // B站 song that started "instantly" never showed its own subtitles.
        activeStreamUrl = handover.url == null ? "" : handover.url;
        activeStreamSource = source;
        activeStreamIsFallback = false;
        broadcastState(false);
        updateNotification();
        // Now that the identity is set, ask the source for its own lyrics (subtitles on B站).
        retryLyricsIfEmpty(source, gen);
        Log.i("Prewarm", "预热秒播生效: '" + song.title + "' duration=" + warmDuration
                + "ms source=" + source.name);
        return true;
    }

    /**
     * Stops and releases the current player before a handover, guaranteeing no overlap.
     *
     * <p>{@code stop()} happens before {@code release()} so the decoder has actually flushed
     * before the new stream is allowed to start; {@link #releasePlayer()} alone does not promise
     * that ordering on every ROM.</p>
     */
    private void stopOldPlayerForHandover() {
        cancelPrepareTimeout();
        stopTicker();
        if (player != null) {
            try {
                if (player.isPlaying()) player.stop();
            } catch (Exception e) {
                Log.w("Prewarm", "旧播放器 stop 异常: " + e.getMessage());
            }
            try {
                player.reset();
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        prepared = false;
        playing = false;
    }

    /** Immediately stops and drops any crossfade player still fading out. */
    private void dropFadeOut() {
        MediaPlayer mp = fadeOutPlayer;
        fadeOutPlayer = null;
        crossfading = false;
        crossfadeRequested = false;
        if (mp != null) releaseQuietly(mp);
    }

    /** Releases a player that was handed over but then refused. */
    private static void releaseQuietly(MediaPlayer mp) {
        if (mp == null) return;
        try {
            mp.reset();
        } catch (Exception ignored) {
        }
        try {
            mp.release();
        } catch (Exception ignored) {
        }
    }

    /** Recreates the source object for a cached entry so its headers/labels still apply. */
    private MusicSource findSource(String sourceId) {
        for (MusicSource source : activeSources) {
            if (source.id.equals(sourceId)) return source;
        }
        return null;
    }


    /**
     * Loads lyrics for the song: <b>the audio source's own lyrics always win</b>.
     *
     * <p>Priority is a hard rule here, not a preference: a source that shipped lyrics with its own
     * stream (B站 subtitles, a track endpoint's {@code lyric} field) wrote them for the exact
     * recording being played — right edit, right intro, right language — while the global
     * catalogue lookup is guessing from metadata. So the order is</p>
     *
     * <ol>
     *   <li>{@link MusicSource#lyricsFor} of the source that produced the stream, retried while
     *       the source is still resolving/opening (it is set only after a stream exists, and this
     *       request may be started just before that);</li>
     *   <li>only if that produced nothing, the global lyrics API.</li>
     * </ol>
     *
     * <p>The retry exists because the source is assigned late by design: on a cold start the race
     * can take a second or two, and without waiting the first pass would always see no source and
     * jump to the catalogue lookup, permanently losing the better lyrics.</p>
     */
    private void backgroundLyrics(final Song song, final int gen) {
        if (networkExecutor == null) return;
        // 歌词离线囤词：先放本地已缓存的歌词，断网/地铁里也能秒出逐字歌词；
        // 之后照常竞速，联网时拿到更准的 QQ 源再自动替换。
        String cachedLrc = loadCachedLyrics(song);
        if (!cachedLrc.isEmpty()) {
            mainHandler.post(() -> {
                if (gen == generation && lyrics.isEmpty()) applyLyrics(cachedLrc);
            });
        }
        // 一开播就并发向可信源要歌词（酷我/网易云/QQ），先用最快返回结果，QQ 回来再比对替换。
        startLyricRace(song, gen);
        networkExecutor.execute(new Runnable() {
            @Override
            public void run() {
                String fromSource = "";
                MusicSource source = null;
                // Wait, briefly, for the stream to have a source: up to ~3s in 150ms steps, and
                // give up the moment the song changes or the player gives up.
                for (int i = 0; i < 20; i++) {
                    if (gen != generation) return;
                    source = activeStreamSource;
                    if (source != null) break;
                    if (!loading && activeStreamUrl.isEmpty()) break;
                    try {
                        Thread.sleep(150L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (gen != generation) return;
                if (source != null) {
                    try {
                        Log.d(TAG, "lyrics: 询问音源 " + source.name + " 是否自带歌词");
                        String text = source.lyricsFor(song, activeStreamUrl);
                        if (text != null && !text.trim().isEmpty()) {
                            fromSource = text;
                            Log.i(TAG, "lyrics from source " + source.name
                                    + " (" + text.length() + " chars)");
                        } else {
                            Log.d(TAG, "lyrics: " + source.name
                                    + " 未提供歌词，稍后再问一次再决定");
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "source lyric failed: " + e.getMessage());
                    }
                } else {
                    Log.d(TAG, "lyrics: 无音源上下文（超时未就绪），稍后重试");
                }
                if (gen != generation) return;
                if (!fromSource.isEmpty()) {
                    final String rawLrc = fromSource;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen == generation) applySourceLyrics(rawLrc);
                        }
                    });
                    return;
                }
                // 只有 B 站字幕这类“稍后才随音频打开的源生歌词”需要延后追问；
                // 普通源不会自带歌词，QQ/酷我/网易云已由上面的歌词竞速并发获取，不再重复请求。
                if (source == null || source instanceof BilibiliMusicSource) {
                    deferSourceLyricsRetry(song, gen);
                }
            }
        });
    }

    /**
     * 歌词多源竞速：不依赖音源是否就绪，立刻并发向可信歌词源请求（不用 B 站源）。
     * 任意快源先返回就展示；QQ 音乐源随后返回时再比对：
     * 文本一致保持当前显示（避免闪烁），差异明显则替换成 QQ 源。
     */
    private void startLyricRace(final Song song, final int gen) {
        if (song == null || lyricExecutor == null || song.isLocalFile()) return;
        final int token = ++lyricRaceToken;
        // 权威 QQ 歌词（VKeys 源，含逐字/翻译；失败退回 lyric 接口）
        lyricExecutor.execute(new Runnable() {
            @Override
            public void run() {
                String qq = "";
                try {
                    qq = new VKeysMusicSource().lyricsFor(song);
                } catch (Exception e) {
                    Log.w(TAG, "lyric race QQ(vkeys) failed: " + e.getMessage());
                }
                if (qq == null || qq.trim().isEmpty()) {
                    try {
                        qq = ApiClient.getLyrics(song.mid, song.id);
                    } catch (Exception e) {
                        Log.w(TAG, "lyric race QQ(api) failed: " + e.getMessage());
                    }
                }
                if (qq == null || qq.trim().isEmpty()) return;
                final String text = qq;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        applyRaceQqLyric(text, gen, token);
                    }
                });
            }
        });
        // 酷我（车机/直连同一接口）：通常最快
        lyricExecutor.execute(new Runnable() {
            @Override
            public void run() {
                String text = "";
                try {
                    text = KuwoLyrics.fetch(song);
                } catch (Exception e) {
                    Log.w(TAG, "lyric race kuwo failed: " + e.getMessage());
                }
                if (text == null || text.trim().isEmpty()) return;
                final String lrc = text;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        applyRaceFastLyric(lrc, "kuwo", gen, token);
                    }
                });
            }
        });
        // 网易云歌词作为另一路快源
        lyricExecutor.execute(new Runnable() {
            @Override
            public void run() {
                String text = "";
                try {
                    text = ApiClient.getLyricsFallback(song);
                } catch (Exception e) {
                    Log.w(TAG, "lyric race netease failed: " + e.getMessage());
                }
                if (text == null || text.trim().isEmpty()) return;
                final String lrc = text;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        applyRaceFastLyric(lrc, "netease", gen, token);
                    }
                });
            }
        });
    }

    /** 快源歌词到达：还没有歌词就立刻展示。 */
    private void applyRaceFastLyric(String text, String origin, int gen, int token) {
        if (gen != generation || token != lyricRaceToken) return;
        if (text == null || text.trim().isEmpty()) return;
        if (!lyrics.isEmpty()) return;
        Log.i(TAG, "lyric race: " + origin + " arrived first (" + text.length() + " chars)");
        applyLyrics(text);
    }

    /** QQ 歌词到达：没有词就展示；已有快源结果则比对，差异明显才替换。 */
    private void applyRaceQqLyric(String qq, int gen, int token) {
        if (gen != generation || token != lyricRaceToken) return;
        if (qq == null || qq.trim().isEmpty()) return;
        if (lyrics.isEmpty()) {
            Log.i(TAG, "lyric race: QQ arrived first");
            applyLyrics(qq);
            return;
        }
        if (LyricAligner.sameLyrics(lyricText, qq)) {
            Log.i(TAG, "lyric race: QQ matches displayed lyric, keep current");
            return;
        }
        Log.i(TAG, "lyric race: QQ differs from displayed lyric, replace with QQ");
        applyLyrics(qq);
    }

    /** 音源自带歌词（B 站字幕等）优先于竞速结果：作废本次竞速并应用。 */
    private void applySourceLyrics(String rawLrc) {
        lyricRaceToken++;
        applyLyrics(rawLrc);
    }

    /**
     * Phased loading budget. Each expiry extends the deadline by {@link #OVERALL_GRACE_MS} so a
     * source that already consumed its full slot cannot fail the whole song outright, but the
     * loading state still always terminates. Counts every source that started trying, so a
     * run of fast failures cannot be replayed indefinitely either.
     */
    private void scheduleOverallBudget(final int gen, final int expiries) {
        cancelOverallTimeout();
        if (gen != generation) return;
        overallTimeout = new Runnable() {
            @Override
            public void run() {
                // 缓存替代在播时不算"已准备"：加载预算仍要生效，避免高音质解析停滞。
                if (gen != generation || (prepared && !standInActive())) return;
                int next = expiries + 1;
                // Allow one grace extension per source in the pool (plus one spare), so a big
                // pool still gets a fair chance while an exhausted one stops quickly.
                int allowed = Math.max(2, activeSources.size()) + 1;
                if (next <= allowed) {
                    Log.w(TAG, "overall budget expiry " + next + "/" + allowed
                            + ", extending loading window");
                    scheduleOverallBudget(gen, next);
                    return;
                }
                Log.w(TAG, "overall load budget exhausted after " + expiries
                        + " extensions; degrading to last-resort stream if available");
                onOverallBudgetExhausted(gen);
            }
        };
        mainHandler.postDelayed(overallTimeout, OVERALL_GRACE_MS);
    }

    /**
     * Loading budget reached: stop the strict pass and jump straight to the relaxed streams.
     *
     * <p>This used to hard-fail immediately. It now degrades instead, because the user's
     * priority is "play something rather than nothing": an audible substituted version with
     * clearly disabled lyric sync beats a dead player.</p>
     */
    private void onOverallBudgetExhausted(int gen) {
        if (gen != generation) return;
        // Pending async callbacks for this song must not resurrect the strict pass.
        generation++;
        final int next = generation;
        cancelRace();
        if (relaxedExhausted) {
            tryLastResort(next);
            return;
        }
        Log.w(TAG, "overall load budget exhausted; switching to relaxed (preview) streams");
        tryFallbackPass(0, next);
        // The watch below must not depend on the relaxed jobs reporting back: bumping the
        // generation above makes every in-flight relaxed callback return early on its own
        // guard, so `markRelaxedSourceDone` can never run again for this song and nothing would
        // ever set relaxedExhausted. That is exactly how the player used to sit on
        // "正在获取音源…" forever. The watch therefore decides purely on liveness: if no probe
        // is being prepared and the pool has no unfinished work left, end the round.
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (next != generation || prepared || playingProbeIndex >= 0) return;
                if (hasUnfinishedRelaxedWork()) {
                    // Something is still being probed or resolved; give it one more window.
                    Log.i(TAG, "budget watch: relaxed work still in flight, waiting one more window");
                    mainHandler.postDelayed(this, FALLBACK_WATCH_MS);
                    return;
                }
                Log.w(TAG, "budget watch: relaxed pass has nothing left, ending the round");
                relaxedExhausted = true;
                tryLastResort(next);
            }
        }, FALLBACK_WATCH_MS);
    }

    /**
     * {@code true} while the relaxed pass still has something that could produce audio.
     *
     * <p>Note what is deliberately <em>not</em> consulted: {@code fallbackJobs.isEmpty()}. That map
     * only ever grows (it is the per-source lifetime record used for escalation), so it is not a
     * liveness signal and using it here made the round undecidable.</p>
     */
    private boolean hasUnfinishedRelaxedWork() {
        for (FallbackJob job : fallbackOrder) {
            if (!job.done) return true;
        }
        return false;
    }

    /**
     * Strict pass. One source produces up to a few ranked links; each is preparation-tested in
     * turn. A link with the wrong duration is <em>recorded</em>, never thrown away: that record is
     * what makes a preview possible when the whole pool turns out to have no exact version.
     */
    /**
     * Strict pass, <b>concurrent race</b>.
     *
     * <p>Every source in the pool resolves at the same time. Each result that comes back with a
     * usable link is preparation-tested in arrival order; the first stream that passes the
     * existing 2-second duration gate wins and the rest of the race is cancelled. The old
     * serial walk meant a dead source could burn its full five seconds before the next one was
     * even asked, so a pool of six sources could keep the user waiting for half a minute.</p>
     *
     * <p>Termination is what the old code got wrong: when the last source was exhausted without
     * a duration rejection, {@link #tryFallbackPass(int, int)} returned silently and the service
     * stayed in {@code loading} forever. This race therefore keeps an explicit
     * {@link #racePending} count and, when it hits zero without a winner, always falls through to
     * the relaxed pass, which in turn always ends in {@link #tryLastResort(int)} or
     * {@link #fail(String)}.</p>
     *
     * <p>Priority is preserved for near-ties: a high-priority source that answers within
     * {@link #RACE_TIE_MS} of the first completion still gets its turn before a lower-ranked
     * one that merely answered a hair earlier.</p>
     */
    private void startRace(final int gen) {
        if (gen != generation) return;
        cancelRace();
        // A platform that just failed twice in a row sits this round out; it comes back on its
        // own when its cooldown expires (SourceHealth). This is a breaker, not a ban: nothing is
        // written to disk and no source is ever removed from the pool permanently.
        raceSources.clear();
        for (MusicSource source : activeSources) {
            if (SourceHealth.isOpen(source.id)) {
                Log.i(TAG, "breaker skipping " + source.name + " for this round ("
                        + (SourceHealth.cooldownRemainingMs(source.id) / 1000) + "s left)");
                continue;
            }
            raceSources.add(source);
        }
        if (raceSources.isEmpty()) {
            // Everything is cooling down. Rather than telling the user nothing can be played,
            // try the pool once anyway: a cooldown is a hint, not a prohibition.
            Log.w(TAG, "every source is cooling down, trying the full pool anyway");
            raceSources.addAll(activeSources);
        }
        if (raceSources.isEmpty()) {
            fail(failureSummary());
            return;
        }
        final int id = ++raceId;
        raceActive = true;
        raceResolved.clear();
        raceCandidates.clear();
        racePending = raceSources.size();
        raceWinner = -1;
        raceStuck = -1;
        raceStartedAt = SystemClock.elapsedRealtime();
        sourceStatus = standInActive()
                ? "缓存播放中 · 正在获取高音质…"
                : (raceSources.size() > 1
                        ? "多源并发解析中（" + raceSources.size() + " 个音源）…"
                        : "正在解析 " + raceSources.get(0).name + "…");
        broadcastState(false);
        updateNotification();

        raceExecutor = Executors.newFixedThreadPool(raceSources.size());
        for (MusicSource source : raceSources) runSources.add(source.id);
        for (int i = 0; i < raceSources.size(); i++) {
            final int index = i;
            final MusicSource source = raceSources.get(i);
            raceExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    // Nothing in a pool worker may ever escape: an uncaught exception there kills
                    // the whole process (the crash this replaces was exactly that). The whole
                    // body is wrapped, and every exit path reports exactly one result.
                    List<String> urls = new ArrayList<>();
                    String failure = null;
                    long started = SystemClock.elapsedRealtime();
                    try {
                        // Strict first attempt with its own short deadline: a stalled hop is
                        // abandoned at 3s and the ladder steps down, instead of letting one
                        // platform hold the whole race hostage.
                        List<String> resolved = source.candidates(currentSong);
                        if (resolved != null) urls = resolved;
                    } catch (Throwable t) {
                        // Includes Error-free lookup failures and any RuntimeException: a broken
                        // source must never take the app down with it.
                        failure = messageOf(t);
                        // A source with no match is an expected outcome, not a defect: log the
                        // reason plus one frame, not a 300-line stack that buries every other
                        // source's result in logcat.
                        Throwable cause = t.getCause() != null ? t.getCause() : t;
                        StackTraceElement[] frames = t.getStackTrace();
                        Log.w(TAG, "race[" + index + "/" + source.name + "] "
                                + cause.getClass().getSimpleName() + ": " + messageOf(cause)
                                + (frames.length > 0 ? " @" + frames[0] : ""));
                    }
                    List<String> usable = new ArrayList<>();
                    try {
                        for (String candidate : urls) {
                            if (candidate != null && !candidate.isEmpty()
                                    && !source.isPlaceholder(candidate)) {
                                usable.add(candidate);
                            }
                        }
                        // A link this device already saw fail is skipped by URL, not by source:
                        // the platform keeps working for every other song and every other upload.
                        int before = usable.size();
                        usable = SourceHealth.filterDeadLinks(usable);
                        if (usable.size() != before) {
                            Log.i(TAG, "race[" + index + "/" + source.name + "] skipped "
                                    + (before - usable.size()) + " known-dead link(s)");
                        }
                    } catch (Throwable t) {
                        failure = messageOf(t);
                        usable.clear();
                    }
                    final List<String> resolved = usable;
                    final String reason = failure;
                    final long elapsed = SystemClock.elapsedRealtime() - started;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (id != raceId || gen != generation) return;
                                Log.i(TAG, "race[" + index + "/" + source.name + "] "
                                        + (resolved.isEmpty() ? "empty " : "ok " + resolved.size()
                                        + " url(s) ") + "in " + elapsed + "ms"
                                        + (reason == null ? "" : " " + reason));
                                if (resolved.isEmpty()) {
                                    onRaceSourceEmpty(index, source, reason, gen);
                                } else {
                                    onRaceSourceReady(index, source, resolved, gen);
                                }
                            } catch (Throwable t) {
                                // A bookkeeping slip must not crash the main thread; treat the
                                // source as unusable and let the race continue.
                                Log.e(TAG, "race callback failed for source " + source.name, t);
                                try {
                                    onRaceSourceEmpty(index, source, "内部错误", gen);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    });
                }
            });
        }
        scheduleRaceProgress(gen);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (id != raceId || gen != generation) return;
                    Log.w(TAG, "race deadline hit, moving on with the sources that answered");
                    finishRaceWithCandidates(gen);
                } catch (Throwable t) {
                    Log.e(TAG, "race deadline handler failed", t);
                }
            }
        }, RACE_RESOLVE_TIMEOUT_MS);
    }

    /** Periodic "N/M 源已返回" line; stops on its own once the race is over. */
    private void scheduleRaceProgress(final int gen) {
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (gen != generation || !raceActive || raceWinner >= 0) return;
                int total = activeSources.size();
                if (!standInActive()) {
                    sourceStatus = "多源并发解析中（" + raceResolved.size() + "/" + total
                            + " 源已返回，竞速中…）";
                    broadcastState(false);
                }
                scheduleRaceProgress(gen);
            }
        }, RACE_PROGRESS_MS);
    }

    /** A source finished with at least one link; it joins the preparation queue. */
    private void onRaceSourceReady(int index, MusicSource source, List<String> urls, int gen) {
        if (gen != generation || raceWinner >= 0) return;
        raceCandidates.put(index, urls);
        raceResolved.add(index);
        racePending--;
        maybeClaimRace(gen, false);
    }

    /**
     * A source finished with nothing. When it happens to be the last remaining source, the pool
     * is truly exhausted -- that is the exact point the old code hung on.
     *
     * <p>Before giving up on it, the source is offered its own <em>trial</em> rung: the same
     * platform asked for the cheapest stream it will serve. That is the "high quality -> standard
     * -> trial" step of the ladder, and it is exactly what turns a paid-but-previewable track
     * from "no sound" into "30 seconds of sound".</p>
     */
    private void onRaceSourceEmpty(int index, MusicSource source, String reason, int gen) {
        if (gen != generation || raceWinner >= 0) return;
        raceResolved.add(index);
        if (raceStuck < 0) raceStuck = index;
        Log.i(TAG, "race source exhausted: " + source.name
                + (reason == null || reason.isEmpty() ? "" : " (" + reason + ")"));
        // Classify before counting. A source that searched its catalogue in 250ms and found no
        // such song is working perfectly; only a transport-level fault is evidence about the
        // platform, and only that may trip the breaker.
        final boolean platformFault = FailureKind.isPlatformFaultMessage(reason)
                || FailureKind.isRouterTimeout(reason);
        if (platformFault) {
            SourceHealth.recordFailure(source.id, reason);
        } else {
            SourceHealth.recordNoMatch(source.id, reason);
            // A clean "not mine" is exactly what makes an empty verdict trustworthy later.
            cleanNoMatchSources.add(source.id);
        }
        if (startTrialFor(index, source, gen)) {
            // The trial rung is now in flight; keep the pending count untouched so the race
            // cannot finish before it answers.
            return;
        }
        settleExhaustedSource(source, gen);
    }

    /** The common tail of "this source has definitively run out of options". */
    private void settleExhaustedSource(MusicSource source, int gen) {
        if (gen != generation || raceWinner >= 0) return;
        racePending--;
        if (racePending <= 0 && raceCandidates.isEmpty() && racePreparing < 0) {
            // Nothing arrived and nothing is being prepared: the strict pass is over.
            Log.w(TAG, "race: every source came back empty, entering relaxed pass");
            raceActive = false;
            tryFallbackPass(0, gen);
            return;
        }
        maybeClaimRace(gen, false);
    }

    /**
     * Asks one source for its trial stream on the network executor.
     *
     * @return true when an attempt was actually started (the caller must then not decrement
     *         {@link #racePending}: the trial result settles it)
     */
    private boolean startTrialFor(final int index, final MusicSource source, final int gen) {
        if (trialsAttempted.contains(source.id)) return false;
        trialsAttempted.add(source.id);
        final Song song = currentSong;
        final int raceSnapshot = raceId;
        final long deadline = source.trialTimeoutMs();
        Log.i(TAG, "trial rung for " + source.name + " (deadline " + deadline + "ms)");
        try {
            sourceExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    List<String> urls = new ArrayList<>();
                    String failure = null;
                    try {
                        java.util.concurrent.Future<List<String>> future =
                                networkExecutor.submit(() -> {
                                    List<String> got = source.trialCandidates(song);
                                    return got == null ? new ArrayList<String>() : got;
                                });
                        try {
                            List<String> got = future.get(deadline, TimeUnit.MILLISECONDS);
                            if (got != null) urls.addAll(got);
                        } catch (TimeoutException e) {
                            future.cancel(true);
                            failure = "试听超时";
                        } catch (java.util.concurrent.ExecutionException e) {
                            failure = messageOf(e.getCause());
                        }
                    } catch (Throwable t) {
                        failure = messageOf(t);
                    }
                    final List<String> resolved = SourceHealth.filterDeadLinks(urls);
                    final String reason = failure;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen != generation || raceId != raceSnapshot) return;
                            if (!resolved.isEmpty() && raceWinner < 0) {
                                Log.i(TAG, "trial[" + index + "/" + source.name + "] ok "
                                        + resolved.size() + " url(s)");
                                SourceHealth.recordSuccess(source.id);
                                raceCandidates.put(index, resolved);
                                raceResolved.add(index);
                                racePending--;
                                maybeClaimRace(gen, false);
                            } else {
                                Log.i(TAG, "trial[" + index + "/" + source.name + "] empty"
                                        + (reason == null ? "" : " " + reason));
                                settleExhaustedSource(source, gen);
                            }
                        }
                    });
                }
            });
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "trial could not be submitted for " + source.name, t);
            return false;
        }
    }

    /**
     * A preparation attempt finished without producing audio. Once the last in-flight attempt
     * and the last unresolving source are both gone, the race is over and the pool moves on.
     */
    private void onRaceAttemptDone(int index, int gen) {
        if (gen != generation || raceWinner >= 0) return;
        if (racePreparing == index) racePreparing = -1;
        maybeClaimRace(gen, false);
    }

    /**
     * Chooses the next source to preparation-test, in arrival order, so the fastest source gets
     * the player first. A higher-priority source that answers within {@link #RACE_TIE_MS} of the
     * first arrival is allowed to overtake it, which keeps the intended source order meaningful
     * without reintroducing a serial wait.
     */
    private void maybeClaimRace(int gen, boolean force) {
        if (gen != generation || raceWinner >= 0 || racePreparing >= 0) return;
        if (raceCandidates.isEmpty()) {
            if (racePending <= 0) {
                Log.w(TAG, "race: no playable candidate left, entering relaxed pass");
                raceActive = false;
                tryFallbackPass(0, gen);
            }
            return;
        }
        // Arrival order: first key inserted is the earliest finisher.
        int pick = raceCandidates.keySet().iterator().next();
        long now = SystemClock.elapsedRealtime();
        if (!force && racePending > 0 && now - raceStartedAt < RACE_TIE_MS) {
            // A better-ranked source may still land inside the tie window; wait for it once.
            for (int index = 0; index < pick; index++) {
                if (!raceResolved.contains(index)) {
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            maybeClaimRace(gen, true);
                        }
                    }, Math.max(60L, RACE_TIE_MS - (now - raceStartedAt)));
                    return;
                }
            }
        }
        racePreparing = pick;
        sourceUrls = raceCandidates.remove(pick);
        sourceUrlIndex = 0;
        final MusicSource source = raceSources.get(pick);
        activeSource = source;
        final int index = pick;
        Log.i(TAG, "race claim source=" + source.name + " urls=" + sourceUrls.size());
        prepareCurrentUrl(source, gen, index);
    }

    /** The strict duration gate passed: this source wins and everything else is dropped. */
    private void onRaceWon(MusicSource source, int index) {
        if (raceWinner >= 0) return;
        raceWinner = index;
        raceActive = false;
        racePreparing = -1;
        cancelRace();
        Log.i(TAG, "race winner=" + source.name + " after "
                + (SystemClock.elapsedRealtime() - raceStartedAt) + "ms");
        // Light touch: the playback status line carries the "竞速胜出" wording.
    }

    /**
     * Every candidate that arrived before the deadline was tried without a strict match. An
     * exact version may still be one of the queued candidates, so it is attempted once more
     * without cancelling anything, then handed to the relaxed pass.
     */
    private void finishRaceWithCandidates(int gen) {
        if (gen != generation || raceWinner >= 0) return;
        raceActive = false;
        if (!raceCandidates.isEmpty()) {
            racePending = 0;
            maybeClaimRace(gen, true);
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (gen != generation || raceWinner >= 0) return;
                    if (loading && (!prepared || standInActive())) {
                        Log.w(TAG, "race: queued candidates did not yield a match, relaxing");
                        tryFallbackPass(0, gen);
                    }
                }
            }, PREPARE_TIMEOUT_MS + 500L);
            return;
        }
        tryFallbackPass(0, gen);
    }

    /** Stops the current race and interrupts every in-flight resolution. */
    private void cancelRace() {
        raceId++;
        raceActive = false;
        raceCandidates.clear();
        raceResolved.clear();
        racePending = 0;
        racePreparing = -1;
        ExecutorService executor = raceExecutor;
        raceExecutor = null;
        if (executor != null) executor.shutdownNow();
    }

    /**
     * Single-source strict pass, kept for the paths that intentionally retry one source (a
     * cached URL that turned out to be revoked, or a blacklist-driven re-run) rather than the
     * whole pool.
     */
    private void trySource(final int gen, final int index) {
        if (gen != generation) return;
        if (index >= activeSources.size()) {
            // Pool exhausted: the relaxed pass and the last-resort stream take it from here.
            tryFallbackPass(0, gen);
            return;
        }
        final MusicSource source = activeSources.get(index);
        activeSource = source;
        loading = true;
        prepared = false;
        error = "";
        sourceUrls = new ArrayList<>();
        sourceUrlIndex = 0;
        sourceStatus = "正在尝试 " + source.name + "…";
        broadcastState(false);
        updateNotification();
        Log.i(TAG, "trySource[" + index + "/" + activeSources.size() + "] "
                + source.name + " strict=" + source.isStrictDuration());

        // A breaker in cooldown is skipped, not banned: the next song tries it again, and the
        // cooldown itself expires after two minutes regardless.
        if (SourceHealth.isOpen(source.id)) {
            Log.i(TAG, "trySource[" + index + "] " + source.name + " is cooling down, skipping");
            onSourceFailed(gen, index, source, "冷却中");
            return;
        }

        final long started = SystemClock.elapsedRealtime();
        // The per-source deadline comes from the source itself: every resolver asks for the
        // strictest window it can honour, and 3s is the default for all of them.
        final long resolveDeadline = Math.min(SOURCE_TIMEOUT_MS, source.firstAttemptTimeoutMs());
        final Future<List<String>> future = sourceExecutor.submit(() -> {
            List<String> urls = source.candidates(currentSong);
            return urls == null ? new ArrayList<String>() : urls;
        });
        networkExecutor.execute(new Runnable() {
            @Override
            public void run() {
                List<String> urls = null;
                String failure = null;
                try {
                    urls = future.get(resolveDeadline, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    future.cancel(true);
                    failure = "解析超时";
                } catch (ExecutionException e) {
                    failure = messageOf(e.getCause());
                } catch (Exception e) {
                    failure = messageOf(e);
                }
                if (gen != generation) return;
                final List<String> resolved = SourceHealth.filterDeadLinks(urls);
                final String reason = failure;
                final long elapsed = SystemClock.elapsedRealtime() - started;
                Log.i(TAG, "resolve[" + source.name + "] "
                        + (resolved != null && !resolved.isEmpty() ? "ok " + resolved.size() + " url(s)"
                        : "failed") + " in " + elapsed + "ms "
                        + (reason == null ? "" : reason));
                if (resolved == null || resolved.isEmpty()) {
                    // Classify before counting — the same rule the race path already applies.
                    // Without this branch, "B站 searched and found no video whose length matches"
                    // (a healthy answer about one song) incremented the platform breaker, and two
                    // such songs in a row muted B站 entirely for two minutes. That is precisely
                    // the reported bug: one bad B站 track took down every B站 track.
                    final boolean platformFault = FailureKind.isPlatformFaultMessage(reason)
                            || FailureKind.isRouterTimeout(reason);
                    if (platformFault) {
                        SourceHealth.recordFailure(source.id, reason);
                    } else {
                        SourceHealth.recordNoMatch(source.id, reason);
                        cleanNoMatchSources.add(source.id);
                    }
                    // Step down the same source before giving the turn to the next one.
                    if (startTrialForSerial(source, gen)) return;
                } else {
                    SourceHealth.recordSuccess(source.id);
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != generation) return;
                        if (resolved == null || resolved.isEmpty()) {
                            onSourceFailed(gen, index, source, reason);
                            return;
                        }
                        sourceUrls = resolved;
                        sourceUrlIndex = 0;
                        prepareCurrentUrl(source, gen, index);
                    }
                });
            }
        });
    }

    /**
     * Serial-path trial rung. Runs on the network executor the caller is already on, so the
     * ordering of "strict -> trial -> next source" stays obvious in the logs.
     *
     * @return true when a trial produced links and they were handed to the player; false when
     *         the caller should move on to the next source
     */
    private boolean startTrialForSerial(MusicSource source, int gen) {
        if (!trialsAttempted.add(source.id)) return false;
        final Song song = currentSong;
        List<String> urls = null;
        try {
            Future<List<String>> future = networkExecutor.submit(() -> source.trialCandidates(song));
            urls = future.get(source.trialTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            Log.w(TAG, "trial[" + source.name + "] timed out");
        } catch (Exception e) {
            Log.w(TAG, "trial[" + source.name + "] failed: " + messageOf(e));
        }
        final List<String> resolved = SourceHealth.filterDeadLinks(urls);
        if (resolved.isEmpty()) return false;
        Log.i(TAG, "trial[" + source.name + "] ok " + resolved.size() + " url(s), playing trial");
        SourceHealth.recordSuccess(source.id);
        final int index = activeSources.indexOf(source);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (gen != generation) return;
                sourceUrls = resolved;
                sourceUrlIndex = 0;
                prepareCurrentUrl(source, gen, Math.max(0, index));
            }
        });
        return true;
    }

    /** Tries the next URL the current source produced, or hands the turn back to the pool. */
    private void prepareCurrentUrl(MusicSource source, int gen, int sourceIndex) {
        if (gen != generation) return;
        if (sourceUrlIndex >= sourceUrls.size()) {
            onSourceFailed(gen, sourceIndex, source, "候选均已失效");
            return;
        }
        String url = sourceUrls.get(sourceUrlIndex);
        // A URL this device already saw fail is skipped here too, so the serial path never
        // re-pays the probe cost for a link the race path already blacklisted.
        if (SourceHealth.isLinkBad(url)) {
            Log.i(TAG, "candidate " + sourceUrlIndex + " of " + source.name
                    + " is a known-dead link, skipping");
            sourceUrlIndex++;
            prepareCurrentUrl(source, gen, sourceIndex);
            return;
        }
        if (!standInActive()) {
            sourceStatus = sourceUrls.size() > 1
                    ? "源「" + source.name + "」第 " + (sourceUrlIndex + 1) + "/" + sourceUrls.size()
                    + " 个候选…"
                    : "源「" + source.name + "」缓冲中…";
        } else {
            sourceStatus = "缓存播放中 · 正在获取高音质…";
        }
        broadcastState(false);
        preparePlayer(url, source, gen, sourceIndex, false);
    }

    private void onSourceFailed(int gen, int index, MusicSource source, String reason) {
        if (gen != generation) return;
        // A cached URL was expired or revoked (typically 403): drop it and rerun the real pool.
        if (cachedPlayback) {
            cachedPlayback = false;
            RouteCache.remove(this, currentSong);
            // The same failure can come from the preload window (its link is minutes old by
            // definition, so an expired token is the expected failure there). Drop that entry too,
            // or the very next tap on this song would replay the dead link instead of re-routing.
            PreloadCache.get().invalidate(currentSong);
            Log.w(TAG, "cached URL failed for " + (currentSong == null ? "?" : currentSong.title)
                    + " -> re-routing through the pool");
            sourceStatus = "缓存已失效，重新全网匹配…";
            loading = true;
            broadcastState(false);
            updateNotification();
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (gen == generation) startRace(gen);
                }
            }, 120L);
            return;
        }
        String shortReason = reason == null || reason.trim().isEmpty() ? "不可用" : reason;
        if (shortReason.length() > 42) shortReason = shortReason.substring(0, 42);
        Log.i(TAG, "onSourceFailed[" + index + "] " + source.name + " -> next=" + (index + 1));
        if (raceActive && raceWinner < 0) {
            // Still inside the race: this candidate is simply out, other sources keep racing.
            sourceStatus = "「" + source.name + "」" + shortReason + "，继续竞速中…";
            loading = true;
            broadcastState(false);
            updateNotification();
            onRaceAttemptDone(index, gen);
            return;
        }
        if (loading) {
            sourceStatus = "「" + source.name + "」失败：" + shortReason + "，切换中…";
        }
        loading = true;
        broadcastState(false);
        updateNotification();
        final int next = index + 1;
        if (next >= activeSources.size()) {
            // Last source of the pool is gone. The old code posted trySource(size), which
            // returned immediately without touching the relaxed pass *or* fail(), leaving the
            // service stuck on "<source> 失败，切换中…" forever. Always continue here.
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (gen != generation) return;
                    Log.w(TAG, "pool exhausted, entering relaxed pass");
                    tryFallbackPass(0, gen);
                }
            }, RETRY_DELAY_MS);
            return;
        }
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (gen == generation) trySource(gen, next);
            }
        }, RETRY_DELAY_MS);
    }

    /**
     * Re-asks the winning source for its own lyrics after the stream has had time to open.
     *
     * <p>This is the fix for "音源自带歌词优先看起来没生效". The first enquiry happens while the
     * stream is still being prepared; for B站 the subtitle list does not exist until the player
     * data is fetched, so that first call legitimately answers "nothing". The catalogue result is
     * then shown — and because every later pass started with {@code if (!lyrics.isEmpty()) return},
     * the source was never asked again. The user saw catalogue lyrics for a video that had its own
     * subtitle track all along.</p>
     *
     * <p>So this pass may <b>replace</b> text that is already on screen. It only replaces, never
     * clears: a later failure leaves whatever the user is already reading untouched.</p>
     */
    private void deferSourceLyricsRetry(final Song song, final int gen) {
        if (networkExecutor == null) return;
        networkExecutor.execute(new Runnable() {
            @Override
            public void run() {
                // The player needs time to reach onPrepared; 700ms x 20 gives it ~14s, which
                // covers a slow race plus the B站 player/v2 round trip that follows the stream.
                for (int attempt = 0; attempt < 20; attempt++) {
                    try {
                        Thread.sleep(700L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    if (gen != generation) return;
                    // Do not ask before the stream is actually open: on B站 the source only learns
                    // which video it is serving once the URL is set, and a question asked earlier
                    // is guaranteed to answer "nothing" while burning a retry.
                    MusicSource source = activeStreamSource;
                    if (source == null || activeStreamUrl.isEmpty()) continue;
                    String text;
                    try {
                        text = source.lyricsFor(song, activeStreamUrl);
                    } catch (Exception e) {
                        Log.w(TAG, "deferred lyric ask failed: " + e.getMessage());
                        continue;
                    }
                    if (text == null || text.trim().isEmpty()) continue;
                    final String lrc = text;
                    Log.i(TAG, "deferred source lyrics from " + source.name
                            + " (" + lrc.length() + " chars), replacing catalogue lyrics");
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen != generation) return;
                            applySourceLyrics(lrc);
                        }
                    });
                    return;
                }
                Log.d(TAG, "deferred lyric ask: source never produced lyrics, keeping current text");
            }
        });
    }

    /**
     * The current source is out of candidates: hand over to the next source, and start the
     * relaxed pass for it now rather than after the whole pool has been walked. Waiting would
     * mean a user staring at a spinner for tens of seconds before the first audible stream is
     * even requested -- and the fallback is precisely what those sources are here for.
     */
    private void skipToNextSource(int gen, int sourceIndex, MusicSource source, String reason) {
        if (gen != generation) return;
        loading = true;
        broadcastState(false);
        updateNotification();
        if (raceActive && raceWinner < 0) {
            // Inside the race the remaining sources are already in flight; do not restart the
            // whole pool, just retire this candidate and let the others finish.
            onRaceAttemptDone(sourceIndex, gen);
            return;
        }
        tryFallbackPass(sourceIndex + 1, gen);
        final int next = sourceIndex + 1;
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (gen != generation) return;
                if (next >= activeSources.size()) {
                    tryLastResort(gen);
                } else {
                    trySource(gen, next);
                }
            }
        }, RETRY_DELAY_MS);
    }

    /**
     * Relaxed pass over sources {@code start..end}.
     *
     * <p>These calls cost the same as a strict resolution, so they are all started at once and
     * with a staggered delay: whichever source finds a usable stream first wins, and the rest are
     * dropped once audio starts. Sources that cannot search broadly (QQ-mid and unsigned-Kugou
     * resolvers) return nothing and are skipped for free.</p>
     */
    private void tryFallbackPass(final int start, final int gen) {
        if (gen != generation) return;
        boolean started = false;
        for (int i = Math.max(0, start); i < activeSources.size(); i++) {
            if (fallbackJobs.containsKey(activeSources.get(i).id)) continue;
            started = true;
            startFallbackJob(i, gen);
        }
        // Nothing left to launch and no probe pending: this pass is over. Marking it here lets a
        // caller that never gets a callback still move on to tryLastResort instead of waiting.
        if (!started && !hasUnfinishedRelaxedWork()) {
            Log.i(TAG, "relaxed pass has nothing left to run (start=" + start + ")");
            relaxedExhausted = true;
        }
    }

    private void startFallbackJob(final int index, final int gen) {
        final MusicSource source = activeSources.get(index);
        final long delay = FALLBACK_STAGGER_MS * fallbackStarted;
        fallbackStarted++;
        List<FallbackJob> jobs = new ArrayList<>();
        jobs.add(new FallbackJob());
        fallbackJobs.put(source.id, jobs);
        Log.i(TAG, "relaxed pass queued for " + source.name + " in " + delay + "ms");
        Runnable start = new Runnable() {
            @Override
            public void run() {
                if (gen != generation) return;
                resolveFallbackList(source, gen);
            }
        };
        if (delay <= 0) {
            mainHandler.post(start);
        } else {
            mainHandler.postDelayed(start, delay);
        }
    }

    private void resolveFallbackList(final MusicSource source, final int gen) {
        final Future<List<String>> future = sourceExecutor.submit(() -> {
            List<String> urls = source.fallbackCandidates(currentSong);
            return urls == null ? new ArrayList<String>() : urls;
        });
        networkExecutor.execute(new Runnable() {
            @Override
            public void run() {
                List<String> urls = null;
                String failure = null;
                long started = SystemClock.elapsedRealtime();
                try {
                    urls = future.get(FALLBACK_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    future.cancel(true);
                    failure = "解析超时";
                } catch (ExecutionException e) {
                    failure = messageOf(e.getCause());
                } catch (Exception e) {
                    failure = messageOf(e);
                }
                final List<String> resolved = urls;
                final String reason = failure;
                final long elapsed = SystemClock.elapsedRealtime() - started;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != generation) return;
                        int usable = 0;
                        if (resolved != null) {
                            for (String url : resolved) {
                                if (url == null || url.isEmpty() || source.isPlaceholder(url)) {
                                    continue;
                                }
                                if (probed.containsKey(url)) continue;
                                enqueueFallbackProbe(source, url);
                                usable++;
                            }
                        }
                        Log.i(TAG, "relaxed[" + source.name + "] "
                                + (usable > 0 ? "ok " + usable + " url(s)" : "empty")
                                + " in " + elapsed + "ms " + (reason == null ? "" : reason));
                        if (usable == 0) {
                            markRelaxedSourceDone(source, gen);
                        }
                    }
                });
            }
        });
    }

    private void enqueueFallbackProbe(MusicSource source, String url) {
        FallbackJob job = new FallbackJob();
        job.url = url;
        job.source = source;
        job.generation = generation;
        fallbackOrder.add(job);
        List<FallbackJob> sourceJobs = fallbackJobs.get(source.id);
        if (sourceJobs == null) {
            sourceJobs = new ArrayList<>();
            fallbackJobs.put(source.id, sourceJobs);
        }
        sourceJobs.add(job);
        probeFallbackLink(job);
    }

    private void probeFallbackLink(final FallbackJob job) {
        if (job.generation != generation) return;
        final MusicSource source = job.source;
        final long expected = currentSong == null ? 0 : currentSong.durationSec * 1000L;
        probeExecutor.execute(new Runnable() {
            @Override
            public void run() {
                // A relaxed link may already play in MediaPlayer further down the line; this probe
                // only answers "does it produce audio, and how long is it?".
                int actual = MediaProbe.duration(job.url, playbackHeaders(source));
                if (job.generation != generation) return;
                final int measured = actual;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (job.generation != generation) return;
                        job.done = true;
                        if (measured <= 0) {
                            Log.w(TAG, "relaxed probe failed source=" + source.name + " " + job.url);
                            markRelaxedSourceDone(source, job.generation);
                            return;
                        }
                        long delta = expected > 0 ? Math.abs(measured - expected) : 0L;
                        Log.i(TAG, "relaxed probe source=" + source.name + " duration="
                                + measured + " delta=" + delta + "ms");
                        rememberMismatch(job.url, source, delta, job.generation);
                        claimMismatch(job.generation);
                        markRelaxedSourceDone(source, job.generation);
                    }
                });
            }
        });
    }

    private void markRelaxedSourceDone(MusicSource source, int gen) {
        if (gen != generation) return;
        List<FallbackJob> jobs = fallbackJobs.get(source.id);
        if (jobs == null) jobs = Collections.emptyList();
        for (FallbackJob job : jobs) {
            if (!job.done) return;
        }
        for (int i = 0; i < activeSources.size(); i++) {
            if (!activeSources.get(i).id.equals(source.id)) continue;
            if (i + 1 < activeSources.size() && !fallbackJobs.containsKey(activeSources.get(i + 1).id)) {
                // Escalation: this source could not help, bring the next one forward.
                startFallbackJob(i + 1, gen);
            }
            break;
        }
        boolean allStarted = fallbackJobs.size() >= activeSources.size();
        if (allStarted) {
            boolean allDone = true;
            for (FallbackJob job : fallbackOrder) {
                if (!job.done) {
                    allDone = false;
                    break;
                }
            }
            relaxedExhausted = allDone;
            if (allDone) tryLastResort(gen);
        }
    }

    private void claimMismatch(int gen) {
        if (gen != generation || (prepared && !standInActive()) || playingProbeIndex >= 0) return;
        if (mismatchCandidate == null || mismatchCandidate.gen != gen) return;
        tryLastResort(gen);
    }

    /**
     * Records the best unusable stream seen so far. "Best" means the one most likely to be the
     * same song: the smallest duration difference wins, because a version that is 5s off is a
     * better fallback than a 30s DJ edit.
     */
    private void rememberMismatch(String url, MusicSource source, long deltaMs, int gen) {
        if (gen != generation || url == null || url.isEmpty()) return;
        Mismatched candidate = new Mismatched(url, source, deltaMs, gen);
        if (mismatchCandidate == null || mismatchCandidate.gen != generation) {
            mismatchCandidate = candidate;
            Log.i(TAG, "remembered fallback candidate source=" + source.name
                    + " delta=" + deltaMs + "ms");
            return;
        }
        if (deltaMs < mismatchCandidate.deltaMs) {
            mismatchCandidate = candidate;
            mismatchOrigins.clear();
            Log.i(TAG, "better fallback candidate source=" + source.name
                    + " delta=" + deltaMs + "ms");
        }
    }

    /**
     * Plays the remembered mismatched stream, tagged as degraded so the lyrics switch to manual
     * scrolling and the UI explains why. A stream that is already known to be playable (from the
     * strict pass) goes straight to the player; one only measured by the relaxed pass is first
     * proved to be a real audio stream, because a mislabeled page must not become "prepared".
     */
    private void tryLastResort(int gen) {
        if (gen != generation) return;
        if (prepared && !standInActive()) return;
        if (playingProbeIndex >= 0) return;
        if (mismatchCandidate != null && mismatchCandidate.gen == generation) {
            Mismatched candidate = mismatchCandidate;
            Log.i(TAG, "all sources failed; trying last-resort stream from " + candidate.source.name
                    + " (delta " + candidate.deltaMs + "ms)");
            sourceStatus = "所有音源时长不符，改用替代版预览…";
            loading = true;
            broadcastState(false);
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (gen != generation || (prepared && !standInActive())) return;
                    preparePlayer(candidate.url, candidate.source, gen, -1, true);
                }
            }, RETRY_DELAY_MS);
            return;
        }
        // Nothing usable from the relaxed pass ever arrived: work through whatever the strict
        // pass already proved playable, closest-timed first.
        if (!rejectedProbes.isEmpty()) {
            List<Probe> sorted = new ArrayList<>(rejectedProbes);
            Collections.sort(sorted, (a, b) -> Long.compare(a.deltaMs, b.deltaMs));
            for (Probe probe : sorted) {
                if (probe.triedAsFallback) continue;
                probe.triedAsFallback = true;
                Log.i(TAG, "last resort after relaxed pass: " + probe.source.name
                        + " delta=" + probe.deltaMs + "ms");
                sourceStatus = "改用已通过的替代版预览…";
                loading = true;
                broadcastState(false);
                preparePlayer(probe.url, probe.source, gen, -1, true);
                return;
            }
        }
        fail(failureSummary());
    }

    private String failureSummary() {
        if (durationRejects > 0) {
            return "联网音源都没有可用的音频（已尝试 " + durationRejects
                    + " 个候选），请检查网络或稍后重试";
        }
        return "暂时没有找到可用的音源，请检查网络或稍后重试";
    }

    /**
     * Opens {@code url} and starts it. The strict duration comparison happens here, in
     * {@code onPrepared}, because that is where the real media length first exists.
     *
     * @param lastResort true for a stream that is being played <em>despite</em> a duration
     *                   mismatch. It is accepted as an explicitly labelled substitution, and the
     *                   gate is skipped instead of rejecting the one stream that can produce
     *                   sound -- the bug that used to leave the player silent.
     */
    /**
     * Addresses this service is allowed to hand to MediaPlayer.
     *
     * <p>HTTP(S) is what a network source produces. A downloaded song arrives instead as a
     * {@code content://} row of the Downloads collection (or, on older devices, a {@code file://}
     * URI or a bare path). The old form of this guard accepted HTTP only, so every local song was
     * rejected as "音源地址为空" before its player was ever created and the tap ended in the source
     * pool instead of playing the bytes already on disk.</p>
     */
    private static boolean isPlayableAddress(String url) {
        if (url == null) return false;
        String value = url.trim();
        if (value.isEmpty()) return false;
        return value.startsWith("http://") || value.startsWith("https://")
                || value.startsWith("file://") || value.startsWith("content://")
                || value.startsWith("/");
    }

    private void preparePlayer(final String url, final MusicSource source, final int gen,
                               final int sourceIndex, final boolean lastResort) {
        // Last line of defence: a source may hand back an empty or malformed URL (a playlist
        // entry with no songmid, an API that answered 200 with no url). setDataSource("") would
        // throw on a background callback, so it is rejected here as an ordinary attempt failure.
        if (!isPlayableAddress(url)) {
            Log.w(TAG, "rejecting unusable url from "
                    + (source == null ? "?" : source.name) + ": \"" + url + "\"");
            onAttemptFailed(source, gen, sourceIndex, sourceUrlIndex, "音源地址为空", lastResort);
            return;
        }
        // The exact stream the user rejected for this song must never be opened again, however it
        // arrives here (a stale RouteCache entry, a preloaded neighbour, a re-race that picks the
        // same upload). Checked at this single choke point because the URL only exists by now.
        if (SourceBlacklist.isUrlBlocked(this, currentSong, url)) {
            Log.i(TAG, "skipping user-rejected url from " + (source == null ? "?" : source.name)
                    + ": " + (url.length() > 60 ? url.substring(0, 60) + "…" : url));
            onAttemptFailed(source, gen, sourceIndex, sourceUrlIndex, "已被你拉黑的版本",
                    lastResort);
            return;
        }
        // 缓存替代正在出声时，不要停它等新流：把替代播放器挪到 standInPlayer 继续播，
        // 新流 onPrepared 通过全部校验后再从同一进度无缝切换（失败则替代继续播/恢复）。
        final boolean handingOver = cacheStandIn && player != null && prepared;
        if (handingOver) {
            standInPlayer = player;
            player = null;
            cacheStandIn = false;
            bindStandInDuringTransfer(standInPlayer);
        } else {
            releasePlayer();
        }
        final boolean background = handingOver || standInPlayer != null;
        preparingUrl = url;
        final int token = ++prepareToken;
        // 后台升级不抢 UI：替代还在播时不显示加载态，播放键保持暂停图标。
        if (!background) loading = true;
        if (!background) prepared = false;
        broadcastState(false);
        try {
            final MediaPlayer mp = new MediaPlayer();
            player = mp;
            if (audioSessionId != 0) {
                try {
                    mp.setAudioSessionId(audioSessionId);
                } catch (Exception e) {
                    Log.w(TAG, "setAudioSessionId failed: " + e.getMessage());
                }
            }
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build();
            mp.setAudioAttributes(attributes);
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);

            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mediaPlayer) {
                    if (gen != generation || token != prepareToken || mediaPlayer != player) {
                        try {
                            mediaPlayer.release();
                        } catch (Exception ignored) {
                        }
                        return;
                    }
                    cancelPrepareTimeout();
                    // 升级期间用户如果按了暂停，新流准备好后保持暂停，不要自己又响起来。
                    final boolean standInWasPaused = standInPlayer != null && !playing;
                    int actual = 0;
                    try {
                        actual = mediaPlayer.getDuration();
                    } catch (Exception ignored) {
                    }
                    int expected = currentSong == null ? 0 : currentSong.durationSec * 1000;
                    if (actual <= 0) {
                        // Nothing audible: a stream of unknown length cannot be a preview.
                        Log.w(TAG, "prepared without duration, discarding: " + url);
                        releasePlayer();
                        onAttemptFailed(source, gen, sourceIndex, -1, "音频为空", lastResort);
                        return;
                    }

                    // ---- strict duration gate ------------------------------------------
                    // A wrong duration means wrong content (clip, extended edit, sped-up mix)
                    // and therefore drifted lyrics, so it is never accepted as a normal result.
                    // It is not thrown away either: every such stream stays playable and is
                    // ranked by how close it is, so the closest one can serve as a preview.
                    if (!lastResort && source.isStrictDuration() && expected > 0) {
                        int delta = Math.abs(actual - expected);
                        int tolerance = source.durationToleranceMs();
                        Log.i(TAG, "duration-check source=" + source.name
                                + " expected=" + expected + "ms actual=" + actual + "ms delta="
                                + delta + "ms tolerance=" + tolerance + "ms");
                        if (delta > tolerance) {
                            durationRejects++;
                            Log.w(TAG, "duration-check REJECT source=" + source.name
                                    + " delta=" + delta + "ms > " + tolerance + "ms");
                            recordRejected(new Probe(url, source, delta, actual, gen));
                            releasePlayer();
                            sourceUrlIndex++;
                            if (sourceUrlIndex < sourceUrls.size()) {
                                sourceStatus = "「" + source.name + "」时长差 " + (delta / 1000.0)
                                        + " 秒，换下一个候选…";
                                broadcastState(false);
                                mainHandler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (gen == generation) {
                                            prepareCurrentUrl(source, gen, sourceIndex);
                                        }
                                    }
                                }, 120L);
                            } else {
                                sourceStatus = "「" + source.name + "」音频时长与原曲相差 "
                                        + (delta / 1000.0) + " 秒，切换音源…";
                                broadcastState(false);
                                skipToNextSource(gen, sourceIndex, source, "时长不符");
                            }
                            return;
                        }
                    }

                    boolean clip = looksLikePreview(actual, expected);
                    if (clip && !source.fallback && !lastResort) {
                        Log.i(TAG, "source " + source.name + " returned preview " + actual + "ms");
                        sourceStatus = "源「" + source.name + "」仅返回试听，切换中…";
                        broadcastState(false);
                        releasePlayer();
                        // A trial clip is still audible, so it stays a candidate: the user asked
                        // for sound over silence, and the banner says what it is.
                        recordRejected(new Probe(url, source, Math.abs(actual - expected), actual, gen));
                        skipToNextSource(gen, sourceIndex, source, "试听片段");
                        return;
                    }
                    prepared = true;
                    loading = false;
                    playing = !standInWasPaused;
                    preview = clip;
                    error = "";
                    // This song demonstrably *is* playable, so any cached "nothing found" verdict
                    // is wrong now and must not block the next tap.
                    if (NegativeCache.isCached(PlaybackService.this, currentSong)) {
                        NegativeCache.invalidate(PlaybackService.this, currentSong);
                    }
                    // The strict gate (or the relaxed/last-resort path) accepted this stream:
                    // the race is decided, everyone still resolving is no longer needed.
                    // 缓存替代不是竞速结果：它出声时既不结束竞速，也不取消整体加载预算。
                    final boolean standIn = source == CACHE_SOURCE;
                    if (!standIn) {
                        cancelOverallTimeout();
                        cancelFallbackStagger();
                        playingProbeIndex = -1;
                    }
                    durationMs = actual;
                    if (!standIn) {
                        if (raceWinner < 0 && raceActive) onRaceWon(source, sourceIndex);
                        else cancelRace();
                    }
                    // Degraded mode: the stream is audible but its timeline does not match the
                    // original recording, so the UI must stop auto-following the lyrics.
                    // 时长不匹配不再作为「仅供预览」限制：最后兜底的单一音源也按正常播放处理，
                    // 歌词页保持自动跟随与正常展示（用户 2026-12-26 要求移除该功能）。
                    durationMismatch = false;
                    if (false && lastResort) {
                        degradedSourceName = source.name;
                        degradedDeltaMs = expected > 0 ? Math.abs(actual - expected) : 0L;
                        Log.w(TAG, "playing DEGRADED stream source=" + source.name
                                + " delta=" + degradedDeltaMs + "ms actual=" + actual + "ms");
                    } else {
                        degradedSourceName = "";
                        degradedDeltaMs = 0;
                    }
                    // 无缝接管：新流从缓存替代播放器当前进度继续（而不是从 0 重播）。
                    int handoverPos = -1;
                    if (standInPlayer != null) {
                        try {
                            handoverPos = Math.max(0, standInPlayer.getCurrentPosition());
                        } catch (Exception ignored) {
                        }
                        resumePositionMs = 0;
                        if (handoverPos > 0) {
                            try {
                                mediaPlayer.seekTo(handoverPos);
                                lastPositionMs = handoverPos;
                                Log.i(TAG, "seamless handover at " + handoverPos + "ms of "
                                        + actual + "ms");
                            } catch (Exception e) {
                                Log.w(TAG, "handover seek failed: " + e.getMessage());
                            }
                        }
                    }
                    // Cold-start resume: seek to the saved offset before the first frame of
                    // audio plays. Consumed once, so replaying this song later starts at 0.
                    if (handoverPos < 0 && resumePositionMs > 0) {
                        int target = resumePositionMs;
                        resumePositionMs = 0;
                        if (target > 0 && target < actual - 1000) {
                            try {
                                mediaPlayer.seekTo(target);
                                lastPositionMs = target;
                                resumedFromMs = target;
                                Log.i(TAG, "resumed at " + target + "ms of " + actual + "ms");
                            } catch (Exception e) {
                                Log.w(TAG, "resume seek failed: " + e.getMessage());
                            }
                        }
                    }
                    // 替代播放器换下来：此时才停它，保证切换无空窗也不叠音。
                    if (standInPlayer != null) releaseStandIn();
                    applyPlaybackSpeed(mediaPlayer);
                    prepareCrossfadeIn(mediaPlayer);
                    if (playing) {
                        try {
                            mediaPlayer.start();
                        } catch (Exception e) {
                            crossfadeRequested = false;
                            fail("播放器启动失败");
                            return;
                        }
                        finishCrossfadeIn(mediaPlayer);
                    } else {
                        stopTicker();
                    }
                    activeSource = source;
                    if (playing) requestAudioFocus();
                    scheduleTicker();
                    if (standIn) {
                        sourceStatus = "缓存播放中 · 正在获取高音质…";
                    } else if (lastResort) {
                        sourceStatus = "替代版预览 · " + source.playbackLabel();
                    } else {
                        // 不再播报「竞速胜出 · 某某源」；准备完成后状态行保持干净。
                        sourceStatus = clip ? "试听片段" : "";
                    }
                    // Only a normally accepted stream is worth remembering; a substituted version
                    // must not poison the cache for the next play. A cached stand-in is a local
                    // file path, never a resolvable URL, so it must not enter the route cache.
                    Context ctx = PlaybackService.this;
                    if (!lastResort) {
                        if (!standIn) RouteCache.put(ctx, currentSong, source, url);
                        cachedPlayback = false;
                    } else {
                        if (cachedPlayback) RouteCache.remove(ctx, currentSong);
                        cachedPlayback = false;
                    }
                    // Playback actually started: this is the moment worth remembering as a
                    // listening-history event (not the tap, not a failed resolve).
                    if (currentSong != null) RecentStore.record(ctx, currentSong);
                    Log.i(TAG, "prepared source=" + source.name + " url=" + sourceUrlIndex
                            + " duration=" + durationMs + " preview=" + preview
                            + " mismatch=" + durationMismatch
                            + (durationMismatch ? " delta=" + degradedDeltaMs + "ms" : ""));
                    broadcastState(false);
                    updateNotification();
                    // A non-original stream (video upload, cover, live take) usually carries an
                    // intro the studio LRC knows nothing about, so the first vocal line is
                    // measured and the timeline shifted by that amount.
                    activeStreamUrl = url;
                    activeStreamSource = source;
                    // Publish the download bridge at the same instant the stream becomes real.
                    // A cache-served local file has nothing to download, so its bridge stays off.
                    nowPlaying = source == CACHE_SOURCE ? null
                            : new NowPlaying(url, playbackHeaders(source), currentSong);
                    // 播放成功即异步把音频落盘，下次同一首歌直接本地直出。
                    // 只缓存完整正片：试听片段与降级替代流不进缓存。
                    if (!clip && source != CACHE_SOURCE && UserPrefs.allowAutoCache(PlaybackService.this)) {
                        AudioCache.storeAsync(PlaybackService.this, currentSong, url,
                                playbackHeaders(source));
                    }
                    // Asked AFTER the fields above are set: sources that identify the upload from
                    // the stream URL (B站) can only answer once activeStreamUrl points at this
                    // stream, and calling it earlier made every subtitle lookup see an empty URL.
                    retryLyricsIfEmpty(source, gen);
                    // Belt and braces: a deferred pass may already have given up while the race
                    // was still running, so make sure one more ask is scheduled from the exact
                    // moment the stream became real.
                    deferSourceLyricsRetry(currentSong, gen);
                    activeStreamIsFallback = durationMismatch || lastResort;
                    if (activeStreamIsFallback) {
                        alignLyricsToAudio(source, url, gen);
                    }
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                    if (gen != generation || token != prepareToken || mediaPlayer != player) {
                        return true;
                    }
                    cancelPrepareTimeout();
                    releasePlayer();
                    onAttemptFailed(source, gen, sourceIndex, sourceUrlIndex,
                            "播放器错误：" + what + "/" + extra, lastResort);
                    return true;
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mediaPlayer) {
                    if (mediaPlayer != player) return;
                    playing = false;
                    prepared = false;
                    try {
                        lastPositionMs = mediaPlayer.getDuration();
                    } catch (Exception ignored) {
                    }
                    stopTicker();
                    overlay.setPosition(lastPositionMs);
                    broadcastState(false);
                    updateNotification();
                    // End of track: the play mode decides whether anything follows.
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            onTrackFinished(gen);
                        }
                    }, 150L);
                }
            });

            // A local file takes a different entry point on purpose: setDataSource(path) reads the
            // file directly, while the Uri overload would build a content/file request with the
            // headers map attached, which is meaningless for local bytes and fails on some ROMs.
            String localPath = Song.localPathOf(url);
            if (localPath != null) {
                File file = new File(localPath);
                if (!file.exists() || !file.canRead()) {
                    // A path that vanished (file manager cleanup, uninstalled SD card) must report
                    // as a normal failure instead of a player error later.
                    releasePlayer();
                    onAttemptFailed(source, gen, sourceIndex, sourceUrlIndex, "本地文件不存在",
                            lastResort);
                    return;
                }
                mp.setDataSource(localPath);
            } else {
                mp.setDataSource(getApplicationContext(), Uri.parse(url),
                        playbackHeaders(source));
            }
            final long timeoutMs = lastResort ? FALLBACK_PROBE_TIMEOUT_MS : PREPARE_TIMEOUT_MS;
            prepareTimeout = new Runnable() {
                @Override
                public void run() {
                    if (gen != generation || token != prepareToken || prepared) return;
                    Log.w(TAG, "prepare timeout " + (timeoutMs / 1000) + "s source=" + source.name
                            + (lastResort ? " (fallback)" : ""));
                    if (lastResort) {
                        // The replacement stream did not open in time. Whatever else is known to
                        // be playable gets its turn instead of leaving the user with a dead player.
                        Log.w(TAG, "fallback stream timed out, trying the next known-good one");
                    }
                    releasePlayer();
                    onAttemptFailed(source, gen, sourceIndex, sourceUrlIndex, "加载超时", lastResort);
                }
            };
            mainHandler.postDelayed(prepareTimeout, timeoutMs);
            mp.prepareAsync();
        } catch (Exception e) {
            cancelPrepareTimeout();
            releasePlayer();
            onAttemptFailed(source, gen, sourceIndex, sourceUrlIndex, messageOf(e), lastResort);
        }
    }

    /**
     * One preparation attempt did not produce audio. Strict attempts walk the candidates of the
     * current source and then the pool; a failed last-resort attempt immediately tries the
     * next-best stream that is already known to be playable.
     */
    private void onAttemptFailed(MusicSource source, int gen, int sourceIndex,
                                 int failedUrlIndex, String reason, boolean lastResort) {
        if (gen != generation) return;
        try {
            DiagLog.log("source_fail", (source != null ? source.name : "?") + " | " + reason
                    + (lastResort ? " (lastResort)" : "") + " | 歌曲="
                    + (currentSong != null ? currentSong.title : "?"));
        } catch (Throwable ignored) {
        }
        // Remember the exact link that failed, never the platform: a dead CDN URL is evidence
        // about that one URL only. The next play of this song skips it and still asks the same
        // source for its other versions.
        if (preparingUrl != null && !preparingUrl.isEmpty()) {
            SourceHealth.recordLinkFailure(preparingUrl);
        }
        if (lastResort) {
            if (mismatchCandidate != null && mismatchCandidate.url != null
                    && mismatchCandidate.url.equals(preparingUrl)) {
                // Never retry the same stream: it just failed.
                mismatchOrigins.add(mismatchCandidate.source.id);
            }
            mismatchCandidate = null;
            sourceStatus = "替代版流不可用，改用其他替代源…";
            loading = true;
            broadcastState(false);
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (gen == generation) tryLastResort(gen);
                }
            }, RETRY_DELAY_MS);
            return;
        }
        if (failedUrlIndex >= 0) sourceUrlIndex = failedUrlIndex + 1;
        if (sourceUrlIndex < sourceUrls.size()) {
            prepareCurrentUrl(source, gen, sourceIndex);
        } else {
            onSourceFailed(gen, sourceIndex, source, reason);
        }
        // A preparation test ended without a strict match: the race may now be over even when
        // no source produced another candidate, so the pool must not wait for anything else.
        if (raceActive && raceWinner < 0) onRaceAttemptDone(sourceIndex, gen);
    }

    /** Keeps the closest-timed replacement stream; earlier records stay available as backups. */
    private void recordRejected(Probe probe) {
        if (probe == null || probe.url == null || probe.url.isEmpty()) return;
        if (probed.containsKey(probe.url)) return;
        probed.put(probe.url, probe);
        rejectedProbes.add(probe);
        rememberMismatch(probe.url, probe.source, probe.deltaMs, probe.gen);
    }

    /**
     * Second chance once audio is actually playing.
     *
     * <p>Two cases land here, and the source still comes first in both:</p>
     *
     * <ul>
     *   <li>The source carried lyrics but they were not available yet when
     *       {@link #backgroundLyrics} looked (B站 subtitle list is fetched after the stream opens,
     *       so it can lose the race by a few hundred milliseconds). Asking the source again — with
     *       a short backoff — recovers the higher-priority text.</li>
     *   <li>Both were empty: the catalogue gets one broader attempt, because the song is now
     *       provably real and a mid that drifted may still be fixable.</li>
     * </ul>
     */
    private void retryLyricsIfEmpty(MusicSource source, int gen) {
        if (!lyrics.isEmpty() || networkExecutor == null) return;
        final Song song = currentSong;
        if (song == null) return;
        final MusicSource streamSource = source != null ? source : activeStreamSource;
        networkExecutor.execute(new Runnable() {
            @Override
            public void run() {
                // Give the source time to finish opening (subtitle list arrives after the audio
                // URL on B站), then ask it once more before the catalogue is consulted.
                if (streamSource != null) {
                    for (int i = 0; i < 6; i++) {
                        if (gen != generation) return;
                        try {
                            String text = streamSource.lyricsFor(song, activeStreamUrl);
                            if (text != null && !text.trim().isEmpty()) {
                                Log.i(TAG, "late source lyrics from " + streamSource.name
                                        + " (" + text.length() + " chars)");
                                if (gen != generation) return;
                                final String lrc = text;
                                mainHandler.post(() -> {
                                    if (gen == generation) applySourceLyrics(lrc);
                                });
                                return;
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "late source lyric failed: " + e.getMessage());
                        }
                        try {
                            Thread.sleep(400L);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
                if (gen != generation) return;
                String raw = ApiClient.getLyricsFallback(song);
                if (raw == null || raw.trim().isEmpty()) return;
                if (gen != generation) return;
                mainExecutorApply(raw);
            }
        });
    }

    private void mainExecutorApply(final String raw) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (lyrics.isEmpty()) applyLyrics(raw);
            }
        });
    }

    /**
     * Headers for MediaPlayer. The default QQ Referer only makes sense for QQ-hosted CDNs; every
     * other platform rejects a foreign Referer, so source-specific headers always win.
     */
    private Map<String, String> playbackHeaders(MusicSource source) {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", Http.UA);
        headers.put("Accept", "*/*");
        Map<String, String> extra = source == null ? null : source.playbackHeaders();
        if (extra != null) headers.putAll(extra);
        if (!headers.containsKey("Referer")) headers.put("Referer", Http.QQ_REFERER);
        return headers;
    }

    private boolean looksLikePreview(int actualMs, int expectedMs) {
        if (actualMs <= 0 || expectedMs <= 0) return false;
        if (actualMs <= 65000 && expectedMs > 100000) return true;
        return expectedMs > 110000 && actualMs < expectedMs * 0.72;
    }

    /**
     * The user says the current audio is the wrong version (e.g. a cover).
     *
     * <p>Records the rejection as precisely as possible — <b>this platform's specific upload</b>,
     * pinned by the track id and the exact stream URL — then re-runs the pool without that
     * recording. The platform itself is never banned: its other uploads of the same song, and
     * every other song on that platform, stay fully available. That is the fix for the report
     * where rejecting one B站 track made every B站 track unplayable.</p>
     */
    private void reportWrongSource(String wrongArtist) {
        if (currentSong == null || activeSource == null) {
            error = "当前没有正在播放的音源";
            broadcastState(false);
            return;
        }
        Song song = currentSong;
        MusicSource bad = activeSource;
        // The id of the upload actually served, so the rejection follows that one video rather
        // than the whole platform. B站 keeps the last served BVID; other sources carry the
        // catalogue id in the song itself.
        String trackId = Song.trackIdForReport(bad, song);
        String url = activeStreamUrl == null ? "" : activeStreamUrl;
        SourceBlacklist.add(this, song, bad, wrongArtist, trackId, url);
        // The exact stream must never come back through either cache, in this session or the next.
        if (!url.isEmpty()) SourceHealth.recordLinkFailure(url);
        RouteCache.remove(this, song);
        PreloadCache.get().invalidate(song);
        Log.i(TAG, "user reported wrong source " + bad.name + " for " + song.title
                + " trackId=" + trackId + " url=" + (url.isEmpty() ? "" : url.substring(0,
                Math.min(60, url.length()))));
        reswitch(false);
    }

    /**
     * Restarts resolution for the current song, rotating to a different source.
     *
     * <p>"重新搜索" is not a re-run of the same race — that would only elect the same fastest
     * source again and look broken. We remember the source that just played and skip it, so each
     * tap walks the rest of the pool and the user actually hears another version. After three
     * distinct sources we wrap back to the start.</p>
     */
    private void reswitch(boolean clearMismatchForSong) {
        if (currentSong == null) return;
        String key = RouteCache.keyOf(currentSong);
        if (!key.equals(rotationSongKey)) {
            rotatedSourceIds.clear();
            rotationSongKey = key;
        }
        // Remember the source that was playing so this round skips it.
        if (activeSource != null && !rotatedSourceIds.contains(activeSource.id)) {
            rotatedSourceIds.add(activeSource.id);
        }
        if (rotatedSourceIds.size() >= ROTATION_LIMIT) rotatedSourceIds.clear();

        if (clearMismatchForSong) {
            // An explicit "search again" means "the song, as I asked for it": drop the recalled
            // replacement so every source is retried honestly from scratch.
            mismatchCandidate = null;
            mismatchOrigins.clear();
            rejectedProbes.clear();
            probed.clear();
        }
        // The user is overriding every cached verdict for this song: the cached URL would replay
        // the very source we are trying to rotate away from, and the preloaded/warm slots too.
        NegativeCache.invalidate(this, currentSong);
        RouteCache.remove(this, currentSong);
        PreloadCache.get().invalidate(currentSong);
        Log.i(TAG, "re-resolving '" + currentSong.title + "', rotating past " + rotatedSourceIds);
        beginSong(currentSong);
    }

    /**
     * "强制重试" from the player: drop every trace of the previous verdict for this song and walk
     * the pool for real.
     *
     * <p>Three things would otherwise defeat it: the negative cache (which is the whole point),
     * the per-URL dead-link memory (a link blamed minutes ago may work now), and the platform
     * breakers (a source cooling down is exactly what the user is trying to re-test). This is
     * the one place where bypassing all of that is the correct behaviour, because it is an
     * explicit user command rather than an automatic decision.</p>
     */
    private void forceRetry() {
        Song song = currentSong;
        if (song == null) return;
        bypassNegativeCache = true;
        NegativeCache.invalidate(this, song);
        SourceHealth.reset();
        mismatchCandidate = null;
        mismatchOrigins.clear();
        rejectedProbes.clear();
        probed.clear();
        RouteCache.remove(this, song);
        Log.i(TAG, "FORCE RETRY for '" + song.title + "': cache, dead links and breakers cleared");
        error = "";
        loading = true;
        broadcastState(false);
        beginSong(song);
    }

    // ---- 播放倍速 ---------------------------------------------------------------

    private void setPlaybackSpeed(float speed) {
        if (speed < 0.5f || speed > 3.0f) return;
        playbackSpeed = speed;
        getSharedPreferences(PREFS_SPEED, MODE_PRIVATE).edit().putFloat("value", speed).apply();
        MediaPlayer mp = activePlayer();
        if (mp != null && prepared) {
            try {
                mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed));
            } catch (Exception e) {
                Log.w(TAG, "set speed failed: " + e.getMessage());
            }
        }
        broadcastState(false);
    }

    /** 切换均衡器预设，即时生效并持久化。 */
    private void setEqPreset(int preset) {
        AudioEffects.savePreset(this, preset);
        if (audioEffects != null) audioEffects.applyPreset(preset);
        AudioEffects.saveDeviceProfile(this);
        broadcastState(false);
    }

    /** 切换自动 EQ。开启时按当前歌曲画像套预设；关闭时回到手动预设。 */
    private void setEqAuto(boolean on) {
        AudioEffects.setAuto(this, on);
        AudioEffects.saveDeviceProfile(this);
        if (audioEffects != null) {
            int preset = on ? autoEqForCurrentSong() : AudioEffects.loadPreset(this);
            audioEffects.applyPreset(preset);
        }
        broadcastState(false);
    }

    /** 当前歌曲的自动 EQ 预设（仅缓存命中且有画像时有效），否则 -1。 */
    private int autoEqForCurrentSong() {
        if (currentSong == null || !AudioEffects.isAuto(this)) return -1;
        return AudioCache.autoEqFor(this, currentSong);
    }

    /** Applies the saved speed to a freshly prepared player before it starts. */
    private void applyPlaybackSpeed(MediaPlayer mp) {
        if (mp == null || playbackSpeed == 1.0f) return;
        try {
            mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(playbackSpeed));
        } catch (Exception e) {
            Log.w(TAG, "apply speed failed: " + e.getMessage());
        }
    }

    /**
     * @param minutes 0=取消，-1=播完当前曲，正数=倒计时分钟数。
     */
    private void setSleepTimer(int minutes) {
        mainHandler.removeCallbacks(sleepTicker);
        MediaPlayer cur = activePlayer();
        if (cur != null && playing) {
            try { cur.setVolume(effectiveVolume(), effectiveVolume()); } catch (Exception ignored) {}
        }
        if (minutes == 0) {
            sleepMode = 0;
            sleepRemainingMs = 0L;
            sleepDeadline = 0L;
        } else if (minutes == -1) {
            sleepMode = 2;
            sleepRemainingMs = 0L;
            sleepDeadline = 0L;
        } else if (minutes == -2) {
            sleepMode = 3;
            sleepRemainingMs = 0L;
            sleepDeadline = 0L;
        } else {
            sleepMode = 1;
            sleepRemainingMs = Math.max(1L, minutes) * 60_000L;
            sleepDeadline = System.currentTimeMillis() + sleepRemainingMs;
            mainHandler.post(sleepTicker);
        }
        Log.i(TAG, "sleep timer set: mode=" + sleepMode + " minutes=" + minutes);
        broadcastState(false);
    }

    /** 到点淡出 3 秒再暂停，避免突然静音吓人。 */
    private void fadeOutAndPause() {
        cancelSleepTimer();
        final MediaPlayer mp = activePlayer();
        if (mp == null || !playing) {
            broadcastState(false);
            return;
        }
        final float from = effectiveVolume();
        VolumeRamp.ramp(mp, from, 0.04f, 3000, mainHandler, VolumeRamp.EASE_OUT, () -> {
            if (sleepMode != 0) return; // user cancelled during fade
            if (playing) pauseInternal();
            // Restore in case the same player is resumed later; respect loudness/duck state.
            VolumeRamp.set(mp, effectiveVolume());
            broadcastState(false);
        });
    }

    private void cancelSleepTimer() {
        mainHandler.removeCallbacks(sleepTicker);
        MediaPlayer cur = activePlayer();
        if (cur != null && playing) {
            try { cur.setVolume(effectiveVolume(), effectiveVolume()); } catch (Exception ignored) {}
        }
        sleepMode = 0;
        sleepRemainingMs = 0L;
        sleepDeadline = 0L;
    }

    private void togglePlayback() {
        final MediaPlayer active = activePlayer();
        if (active == null || !prepared) return;
        try {
            if (playing) {
                active.pause();
                playing = false;
                lastPositionMs = active.getCurrentPosition();
                stopTicker();
            } else {
                requestAudioFocus();
                active.start();
                playing = true;
                scheduleTicker();
            }
            broadcastState(false);
            updateNotification();
        } catch (Exception e) {
            fail("播放控制失败");
        }
    }

    private void pauseInternal() {
        final MediaPlayer active = activePlayer();
        if (active == null || !prepared || !playing) return;
        try {
            active.pause();
            playing = false;
            lastPositionMs = active.getCurrentPosition();
            stopTicker();
            broadcastState(false);
            updateNotification();
        } catch (Exception ignored) {
        }
    }

    private void seekTo(int ms) {
        final MediaPlayer active = activePlayer();
        if (active == null || !prepared) return;
        int clamped = Math.max(0, Math.min(ms, durationMs > 0 ? durationMs : ms));
        try {
            active.seekTo(clamped);
            lastPositionMs = clamped;
            overlay.setPosition(clamped);
            broadcastState(false);
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------------------------
    // Queue / play mode
    // ---------------------------------------------------------------------------------

    /**
     * End of track. The mode decides what happens: single loop restarts, list loop and shuffle
     * find another track, sequential stops. Every branch keeps the queue and index in sync so the
     * UI's next/previous state stays truthful.
     */
    /** 睡眠「播完本批歌」：顺序/循环队列走到最后一首、单曲循环或队列将回绕时结束。 */
    private boolean isQueueEndForSleep() {
        if (queue.isEmpty() || queueIndex < 0) return true;
        if (queue.size() == 1 || queueIndex >= queue.size() - 1) return true;
        try {
            int next = playMode.nextIndex(queueIndex, queue.size(), random);
            return next < 0 || next <= queueIndex;
        } catch (Exception e) {
            return false;
        }
    }

    private void onTrackFinished(int gen) {
        if (gen != generation) return;
        // 睡眠定时"播完当前曲"：本曲结束就停，不再进下一首。
        if (sleepMode == 2 || (sleepMode == 3 && isQueueEndForSleep())) {
            cancelSleepTimer();
            playing = false;
            prepared = false;
            sourceStatus = "播放完毕 · 睡眠定时已生效";
            broadcastState(false);
            updateNotification();
            return;
        }
        if (!queue.isEmpty() && queueIndex >= 0) {
            int next = playMode.nextIndex(queueIndex, queue.size(), random);
            if (next < 0) {
                Log.i(TAG, "queue finished (sequential), stopping");
                playing = false;
                sourceStatus = "播放完毕";
                broadcastState(false);
                updateNotification();
                return;
            }
            if (next == queueIndex) {
                Log.i(TAG, "single loop: replaying " + currentSong.title);
                beginSong(currentSong);
            } else {
                Log.i(TAG, "auto next " + queueIndex + " -> " + next + " (" + playMode.name() + ")");
                queueIndex = next;
                saveQueue();
                beginSong(queue.get(queueIndex));
            }
            return;
        }
        if (playMode == PlayMode.LOOP_ONE && currentSong != null) {
            beginSong(currentSong);
            return;
        }
        playing = false;
        prepared = false;
        broadcastState(false);
        updateNotification();
    }

    private void nextTrack() {
        if (queue.isEmpty()) return;
        if (queueIndex < 0) queueIndex = 0;
        int next = playMode.nextIndex(queueIndex, queue.size(), random);
        if (next < 0) {
            error = "已是最后一首（顺序播放）";
            broadcastState(false);
            return;
        }
        queueIndex = next;
        saveQueue();
        beginSong(queue.get(queueIndex));
    }

    private void previousTrack() {
        if (queue.isEmpty()) return;
        // A deliberate "previous" mid-track restarts the song first, like every player does.
        if (lastPositionMs > 5000) {
            seekTo(0);
            return;
        }
        if (queueIndex < 0) queueIndex = 0;
        int previous = playMode.previousIndex(queueIndex, queue.size(), random);
        if (previous < 0 || previous == queueIndex) {
            seekTo(0);
            return;
        }
        queueIndex = previous;
        saveQueue();
        beginSong(queue.get(queueIndex));
    }

    /**
     * Cold start: turn the restored queue back into audio.
     *
     * <p>Guarded on every side. It refuses when something is already playing (the service was
     * only re-attached, not restarted), when the queue never got restored, and when the user
     * switched resume off in settings. The saved offset was read during {@code restoreQueue()} and
     * is applied by the prepared listener, so this method does not deal with positions at all.</p>
     */
    private void resumeLastSession() {
        if (prepared || playing || loading) {
            Log.i(TAG, "resume skipped: something is already playing");
            broadcastState(true);
            return;
        }
        if (queue.isEmpty() || queueIndex < 0 || queueIndex >= queue.size()) {
            Log.i(TAG, "resume skipped: no queue to restore");
            broadcastState(true);
            return;
        }
        if (!getSharedPreferences(PREFS_QUEUE, MODE_PRIVATE).getBoolean(KEY_RESUME_ENABLED, true)) {
            Log.i(TAG, "resume skipped: disabled in settings");
            broadcastState(true);
            return;
        }
        Song song = queue.get(queueIndex);
        Log.i(TAG, "auto-resume '" + song.title + "' at " + resumePositionMs + "ms");
        beginSong(song);
    }

    private void playAtIndex(int index) {
        if (queue.isEmpty()) return;
        if (index < 0 || index >= queue.size()) return;
        if (index == queueIndex && prepared) return;
        queueIndex = index;
        saveQueue();
        beginSong(queue.get(queueIndex));
    }

    /** 插播：把这首歌放到当前曲之后，不打断当前播放。 */
    private void playNextSong(String songJson) {
        List<Song> parsed = Song.decodeList(songJson);
        if (parsed.isEmpty()) return;
        Song song = parsed.get(0);
        List<Song> next = new ArrayList<>(queue);
        int at = queueIndex >= 0 ? queueIndex + 1 : 0;
        next.add(Math.min(at, next.size()), song);
        queue = next;
        saveQueue();
        broadcastState(true);
        updateNotification();
        Log.i(TAG, "play next: " + song.title);
    }

    /** 队列拖拽：把 from 位置的歌曲移动到 to，正在播放的歌曲索引随之更新。 */
    private void moveQueueSong(int from, int to) {
        if (from < 0 || to < 0 || from >= queue.size() || to >= queue.size()
                || from == to) return;
        List<Song> next = new ArrayList<>(queue);
        Song moved = next.remove(from);
        next.add(to, moved);
        queue = next;
        // Keep pointing at the same song after the move.
        if (queueIndex == from) queueIndex = to;
        else if (from < queueIndex && to >= queueIndex) queueIndex--;
        else if (from > queueIndex && to <= queueIndex) queueIndex++;
        saveQueue();
        broadcastState(true);
        updateNotification();
        Log.i(TAG, "queue moved " + from + " -> " + to + ", current=" + queueIndex);
    }

    /** 队列删除：删掉指定位置；删的是当前曲则播放下一首（或停止）。 */
    private void removeQueueSong(int index) {
        if (index < 0 || index >= queue.size()) return;
        List<Song> next = new ArrayList<>(queue);
        next.remove(index);
        queue = next;
        if (queue.isEmpty()) {
            queueIndex = -1;
            saveQueue();
            fail("播放列表已清空");
            return;
        }
        if (index < queueIndex) queueIndex--;
        else if (index == queueIndex) {
            if (queueIndex >= queue.size()) queueIndex = 0;
            saveQueue();
            beginSong(queue.get(queueIndex));
            return;
        }
        saveQueue();
        broadcastState(true);
        updateNotification();
        Log.i(TAG, "queue removed " + index + ", current=" + queueIndex);
    }

    /**
     * Warm the links for the songs around {@code center} (two each side, nearest first).
     *
     * <p>Fired on every song change. It returns immediately: everything happens on
     * {@link PreloadCache}'s own two threads, and no audio bytes are fetched — only the URLs. The
     * search-and-mint round trip is what this removes from a skip; the media connection itself is
     * still opened by the player when the song actually starts.</p>
     */
    private void schedulePreload(final int center) {
        if (!UserPrefs.allowAutoPreload(this)) return;
        List<Song> snapshot = new ArrayList<>(queue);
        PreloadCache.get().schedule(snapshot, center,
                song -> !song.isLocalFile() && song.hasMid(),
                this::resolveForPreload);
        // The next track gets a second treatment the window cannot give it: a live player.
        scheduleWarm(snapshot, center);
        // 音乐档案预热：当前曲稳定播放 4 秒后，后台预拉下一首的专辑文案，并按流量策略预分析下一首音轨参数
        final int warmCenter = center;
        mainHandler.postDelayed(() -> {
            try {
                if (!serviceRunning || queue == null || queue.isEmpty()) return;
                int cur = queueIndex;
                if (cur < 0 || cur >= queue.size()) return;
                int nextIdx = playMode.nextIndex(cur, queue.size(), random);
                if (nextIdx < 0 || nextIdx >= queue.size()) nextIdx = (cur + 1) % queue.size();
                Song next = queue.get(nextIdx);
                if (next == null) return;
                MusicDossierApi.warmUpAsync(PlaybackService.this, next);
                if (UserPrefs.allowAutoPreload(PlaybackService.this) && !next.isLocalFile()) {
                    AudioFeatureAnalyzer.warmUpAsync(PlaybackService.this, next);
                }
            } catch (Throwable ignored) {
            }
        }, 4000L);
    }

    /**
     * Prepares a spare player for the track the "next" button would reach.
     *
     * <p>Runs off the main thread. The warm player only ever covers the <b>immediate</b> next
     * track — one decoder is affordable, four are not — and everything about it is guarded by
     * {@link PrewarmPlayer}'s own state machine, so this method can be called on every song
     * change without stacking work.</p>
     */
    private void scheduleWarm(final List<Song> snapshot, final int center) {
        if (snapshot == null || center < 0 || center >= snapshot.size()) return;
        final int nextIndex = playMode.nextIndex(center, snapshot.size(), random);
        if (nextIndex < 0 || nextIndex >= snapshot.size()) return;
        final Song next = snapshot.get(nextIndex);
        if (next == null || next.isLocalFile() || !next.hasMid()) return;
        final String songKey = RouteCache.keyOf(next);
        if (songKey.isEmpty()) return;
        // Already warm for exactly this song: nothing to do, and doing it again is what used to
        // release the working player.
        if (PrewarmPlayer.get().isReadyFor(songKey)) return;
        // canPrepareFor() is the slot's own admission test: it refuses only a prepare that is
        // already opening THIS song, and lets a newer target supersede a stale one. Asking it
        // rather than re-implementing the rules here is what keeps the two in step.
        if (!PrewarmPlayer.get().canPrepareFor(songKey)) {
            Log.i("Prewarm", "跳过预热调度：状态为 " + PrewarmPlayer.get().stateLabel());
            return;
        }
        if (networkExecutor == null) return;
        networkExecutor.execute(() -> {
            try {
                if (!serviceRunning) return;
                if (queueIndex != center) {
                    Log.i("Prewarm", "放弃预热：播放位置已变化");
                    return;
                }
                String url = null;
                String sourceId = null;
                PreloadCache.Link cached = PreloadCache.get().lookup(next);
                if (cached != null) {
                    url = cached.url;
                    sourceId = cached.sourceId;
                } else {
                    PreloadCache.Resolved resolved = resolveForPreload(next);
                    if (resolved != null) {
                        url = resolved.url;
                        sourceId = resolved.sourceId;
                        PreloadCache.get().put(next, url, sourceId);
                    }
                }
                if (url == null || url.isEmpty()) {
                    Log.e("Prewarm", "预热失败原因: 解析不到直链 key=" + songKey);
                    return;
                }
                if (!serviceRunning || queueIndex != center) {
                    Log.i("Prewarm", "放弃预热：解析完成后位置已变化");
                    return;
                }
                PrewarmPlayer.get().prepare(getApplicationContext(),
                        PrewarmPlayer.mediaAttributes(), songKey, url, sourceId, audioSessionId);
            } catch (Exception e) {
                Log.e("Prewarm", "预热失败原因: 调度异常 " + e, e);
            }
        });
    }

    private PreloadCache.Resolved resolveForPreload(Song song) {
        // Same gates the foreground race applies, so a preloaded link is one the race would
        // genuinely have accepted: blacklisted sources are skipped, cooling-down sources are
        // skipped, placeholders and undecodable containers are never cached.
        java.util.Set<String> blocked = SourceBlacklist.blockedSources(this, song);
        List<MusicSource> pool = sourceRepository == null
                ? Collections.emptyList() : sourceRepository.playbackSources();
        for (MusicSource source : pool) {
            if (blocked.contains(source.id)) continue;
            if (SourceHealth.isOpen(source.id)) continue;
            try {
                List<String> urls = source.candidates(song);
                if (urls == null) continue;
                for (String url : urls) {
                    if (url == null || url.isEmpty()) continue;
                    if (source.isPlaceholder(url)) continue;
                    if (KuwoParser.isUnplayableFormat(url)) continue;
                    return new PreloadCache.Resolved(url, source.id);
                }
            } catch (Exception e) {
                Log.i(TAG, "preload " + source.name + " failed for " + song.title
                        + ": " + e.getMessage());
            }
        }
        return null;
    }

    private void cyclePlayMode() {
        playMode = playMode.next();
        PlayMode.save(this, playMode);
        Log.i(TAG, "play mode -> " + playMode.name());
        broadcastState(false);
        updateNotification();
    }

    private void saveQueue() {
        try {
            List<Song> snapshot = queue.size() > MAX_PERSISTED
                    ? new ArrayList<>(queue.subList(0, MAX_PERSISTED))
                    : queue;
            int index = Math.min(queueIndex, snapshot.size() - 1);
            getSharedPreferences(PREFS_QUEUE, MODE_PRIVATE).edit()
                    .putString(KEY_QUEUE_JSON, Song.encodeList(snapshot))
                    .putInt(KEY_QUEUE_INDEX, index)
                    // The position travels with the queue so a cold start can resume mid-track.
                    // Only meaningful for the song at `index`, which is exactly how it is read.
                    .putInt(KEY_POSITION_MS, Math.max(0, lastPositionMs))
                    .putString(KEY_SAVED_MID, currentSong == null ? "" : currentSong.mid)
                    .putLong(KEY_SAVED_AT, System.currentTimeMillis())
                    .commit();
        } catch (Exception e) {
            Log.w(TAG, "saveQueue failed", e);
        }
    }

    /**
     * Persists the playback position, throttled.
     *
     * <p>The ticker fires several times a second; writing SharedPreferences that often would be
     * pointless I/O. A two-second cadence plus an explicit save on pause/stop is plenty: the
     * worst case after a crash is resuming two seconds early, which is invisible to the user.</p>
     */
    private void savePositionThrottled() {
        if (prepared && player != null && playing) {
            try {
                lastPositionMs = player.getCurrentPosition();
            } catch (Exception ignored) {
            }
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastPositionSaveAt < POSITION_SAVE_INTERVAL_MS) return;
        lastPositionSaveAt = now;
        saveQueue();
    }

    private long lastPositionSaveAt = 0L;

    private void restoreQueue() {
        if (!queue.isEmpty()) return;
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_QUEUE, MODE_PRIVATE);
            String raw = prefs.getString(KEY_QUEUE_JSON, "");
            List<Song> restored = Song.decodeList(raw);
            if (restored.isEmpty()) return;
            queue = restored;
            queueIndex = Math.max(0, Math.min(prefs.getInt(KEY_QUEUE_INDEX, 0), restored.size() - 1));
            // Resuming is only offered for the song that was actually playing: if the saved index
            // moved (or the queue was edited elsewhere) a stale offset would seek into the wrong
            // track, so it is dropped rather than guessed.
            String savedMid = prefs.getString(KEY_SAVED_MID, "");
            Song atIndex = restored.get(queueIndex);
            boolean sameSong = savedMid == null || savedMid.isEmpty()
                    || savedMid.equals(atIndex.mid);
            if (sameSong) {
                resumePositionMs = Math.max(0, prefs.getInt(KEY_POSITION_MS, 0));
            } else {
                resumePositionMs = 0;
            }
            Log.i(TAG, "restored queue " + restored.size() + "@" + queueIndex
                    + " position=" + resumePositionMs + "ms");
        } catch (Exception e) {
            Log.w(TAG, "restoreQueue failed", e);
        }
    }

    /**
     * Offset to seek to once the restored song has been prepared, 0 when nothing was saved.
     * Consumed exactly once by the prepared listener so a later manual replay starts at 0.
     */
    private int resumePositionMs = 0;

    /**
     * Non-zero for the stream that actually performed a resume seek, so the UI can say
     * "已为您续播上次内容" exactly once per app launch and then clear it back to 0.
     */
    private int resumedFromMs = 0;

    private void applyLyrics(String rawLrc) {
        lyricText = rawLrc == null ? "" : rawLrc;
        // 歌词离线囤词：凡成功拿到的歌词都落一份到应用私有目录，下次离线直接可用。
        if (!lyricText.trim().isEmpty() && currentSong != null) {
            saveCachedLyrics(currentSong, lyricText);
        }
        lyrics = parseLyricsWithShift(lyricText, lyricShiftMs);
        overlay.setLyrics(lyrics);
        overlay.setPosition(lastPositionMs);
        // The onset may have been measured while this LRC request was still in flight.
        if (measuredOnsetMs > 0 && lyricShiftMs == 0 && !lyrics.isEmpty()) {
            applyLyricShift(measuredOnsetMs, generation, lyricToken);
        } else if (measuredOnsetMs == 0 && !onsetAnalysisStarted && prepared
                && activeStreamSource != null && !activeStreamUrl.isEmpty()
                && activeStreamIsFallback) {
            // Lyrics arrived before the analysis ran: start it now, it no longer has to wait.
            alignLyricsToAudio(activeStreamSource, activeStreamUrl, generation);
        }
        broadcastState(true);
    }

    // ---------------------------------------------------------------------------------
    // 歌词离线囤词：按歌曲身份缓存 LRC/YRC（含 <<<VKEYS_TRANS>>> 译文），应用私有目录
    // ---------------------------------------------------------------------------------

    private File lyricCacheFile(Song song) {
        if (song == null) return null;
        String seed = (song.mid == null ? "" : song.mid) + "|" + (song.id == null ? "" : song.id)
                + "|" + (song.title == null ? "" : song.title) + "|" + (song.artist == null ? "" : song.artist);
        try {
            byte[] dig = java.security.MessageDigest.getInstance("MD5")
                    .digest(seed.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : dig) hex.append(String.format("%02x", b & 0xFF));
            File dir = new File(getFilesDir(), "lyrics");
            if (!dir.exists()) dir.mkdirs();
            return new File(dir, hex.substring(0, 24) + ".lrc");
        } catch (Exception e) {
            return null;
        }
    }

    private void saveCachedLyrics(Song song, String text) {
        File f = lyricCacheFile(song);
        if (f == null) return;
        try {
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f, false);
            fos.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            fos.close();
        } catch (Exception ignored) {
        }
    }

    private String loadCachedLyrics(Song song) {
        File f = lyricCacheFile(song);
        if (f == null || !f.isFile()) return "";
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 512 * 1024)];
            java.io.FileInputStream fis = new java.io.FileInputStream(f);
            int n = fis.read(b);
            fis.close();
            return n > 0 ? new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8) : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** Parses the LRC/YRC, attaches translations, and applies an intro shift. */
    private static List<LrcLine> parseLyricsWithShift(String raw, long shiftMs) {
        if (raw == null) return new ArrayList<>();
        String lyric = raw;
        String trans = "";
        int split = raw.indexOf("\n<<<VKEYS_TRANS>>>\n");
        if (split >= 0) {
            lyric = raw.substring(0, split);
            trans = raw.substring(split + "\n<<<VKEYS_TRANS>>>\n".length());
        }
        List<LrcLine> parsed = YrcParser.isYrc(lyric)
                ? YrcParser.parse(lyric) : LrcParser.parse(lyric);
        if (!trans.trim().isEmpty()) {
            List<LrcLine> transLines = LrcParser.parse(trans);
            for (int i = 0; i < parsed.size() && i < transLines.size(); i++) {
                parsed.get(i).translation = transLines.get(i).text;
            }
        }
        if (shiftMs == 0 || parsed.isEmpty()) return parsed;
        List<LrcLine> shifted = new ArrayList<>(parsed.size());
        for (LrcLine line : parsed) {
            int delta = (int) Math.max(0, line.timeMs + shiftMs);
            LrcLine copy;
            if (line.chars != null) {
                List<int[]> shiftedChars = new ArrayList<>();
                for (int[] c : line.chars) {
                    shiftedChars.add(new int[]{(int) Math.max(0, c[0] + shiftMs), c[1]});
                }
                copy = new LrcLine(delta, line.text, shiftedChars);
            } else {
                copy = new LrcLine(delta, line.text);
            }
            copy.translation = line.translation;
            shifted.add(copy);
        }
        return shifted;
    }

    /**
     * Finds where the first voice starts in the audio that is actually playing and shifts the
     * lyric timeline by the difference. Runs entirely on {@link #vadExecutor}; the decoded head
     * is analysed by three independent detectors whose onsets are voted on.
     *
     * <p>The measurement does not depend on the lyrics: the onset is stored as
     * {@link #measuredOnsetMs} and applied by {@link #applyLyricShift} as soon as lyrics exist.
     * Lyrics arrive asynchronously, so waiting for them here would silently skip every song
     * whose LRC request finished after playback started.</p>
     *
     * <p>Only a stream that starts <em>later</em> than the lyric's first line is corrected: an
     * earlier start means the lyrics themselves lead the recording, which a shift cannot fix
     * and which manual scrolling already handles.</p>
     */
    private void alignLyricsToAudio(final MusicSource source, final String url, final int gen) {
        if (vadExecutor == null || source == null || url == null || url.isEmpty()) return;
        if (onsetAnalysisStarted) return;
        onsetAnalysisStarted = true;
        final Map<String, String> headers = playbackHeaders(source);
        final int token = ++lyricToken;
        try {
            vadExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (gen != generation || token != lyricToken) return;
                        long started = SystemClock.elapsedRealtime();
                        short[] pcm = PcmDecoder.decodeHead(url, VoiceOnsetDetector.WINDOW_SECONDS,
                                headers);
                        if (pcm.length == 0) {
                            Log.i(TAG, "vad: no pcm decoded, skipping alignment");
                            return;
                        }
                        VoiceOnsetDetector.Result result = VoiceOnsetDetector.analyze(pcm);
                        final long shift = VoiceOnsetDetector.shiftFrom(result);
                        Log.i(TAG, "vad: " + result.reason + " shift=" + shift
                                + "ms analysed=" + pcm.length + " samples in "
                                + (SystemClock.elapsedRealtime() - started) + "ms");
                        if (shift <= 0) return;
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                onOnsetMeasured(shift, gen, token);
                            }
                        });
                    } catch (Throwable t) {
                        // Analysis is a best-effort enhancement: never disturb playback.
                        Log.w(TAG, "vad analysis failed", t);
                    }
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "vad scheduling failed: " + e.getMessage());
        }
    }

    /** Main-thread handover of a measured shift; applies now or when the lyrics show up. */
    private void onOnsetMeasured(long shiftMs, int gen, int token) {
        if (gen != generation || token != lyricToken) return;
        if (shiftMs <= 0) return;
        measuredOnsetMs = shiftMs;
        if (lyrics.isEmpty()) {
            Log.i(TAG, "vad: shift " + shiftMs + "ms recorded, waiting for lyrics");
            return;
        }
        applyLyricShift(shiftMs, gen, token);
    }

    /** Applies a measured onset shift on the main thread and tells the user. */
    private void applyLyricShift(long shiftMs, int gen, int token) {
        if (gen != generation || token != lyricToken || lyrics.isEmpty()) return;
        // A stream that starts earlier than the lyrics cannot be repaired by shifting forward.
        if (shiftMs <= 0) return;
        if (shiftMs == lyricShiftMs) return;
        lyricShiftMs = shiftMs;
        lyrics = parseLyricsWithShift(lyricText, lyricShiftMs);
        overlay.setLyrics(lyrics);
        overlay.setPosition(lastPositionMs);
        sourceStatus = "歌词已智能对齐（偏差 " + (shiftMs / 1000.0) + " 秒）· "
                + (activeSource == null ? "" : activeSource.playbackLabel());
        Log.i(TAG, "lyrics shifted by " + shiftMs + "ms for source "
                + (activeSource == null ? "?" : activeSource.name));
        broadcastState(true);
        updateNotification();
    }

    private void fail(String reason) {
        // 缓存替代还在播时，高音质解析全部失败也不打断用户。
        if (cacheStandIn && player != null) {
            cancelRace();
            cancelOverallTimeout();
            cancelFallbackStagger();
            loading = false;
            error = "";
            sourceStatus = "";
            Log.i(TAG, "high-quality resolve failed; attached cached stand-in keeps playing");
            broadcastState(false);
            updateNotification();
            return;
        }
        // 升级尝试期间缓存被移到 standInPlayer：把它恢复为当前播放器继续播。
        if (restoreStandIn()) {
            cancelRace();
            cancelOverallTimeout();
            cancelFallbackStagger();
            loading = false;
            Log.i(TAG, "high-quality resolve failed; cached stand-in keeps playing");
            return;
        }
        cancelOverallTimeout();
        cancelFallbackStagger();
        cancelRace();
        error = reason == null || reason.trim().isEmpty() ? failureSummary() : reason;
        loading = false;
        sourceStatus = "";
        stopTicker();
        releaseStandIn();
        dropFadeOut();
        releasePlayer();
        playing = false;
        prepared = false;
        preview = false;
        durationMismatch = false;
        rememberNegativeResult();
        broadcastState(false);
        updateNotification();
    }

    /**
     * A song just went through the entire pool -- every source, every quality rung, the trial rung
     * and the relaxed pass -- and produced nothing. That verdict is worth keeping for a while:
     * replaying the same song would cost the listener another half minute for the same answer.
     *
     * <p>It is only stored when the round was <em>informative</em>: at least half of the sources
     * that ran answered cleanly "not in my catalogue". If most of them simply could not be
     * reached, the empty result says nothing about the song and caching it would wrongly tell the
     * user "暂无可用音源" the moment the network came back.</p>
     */
    private void rememberNegativeResult() {
        Song song = currentSong;
        if (song == null) return;
        // A retry the user explicitly asked for must not be swallowed by the very cache it is
        // trying to disprove.
        if (bypassNegativeCache) {
            Log.i(TAG, "not caching a failed round: this attempt was a forced retry");
            return;
        }
        int ran = Math.max(1, runSources.size());
        int clean = cleanNoMatchSources.size();
        if (clean * 2 < ran) {
            Log.i(TAG, "not caching a failed round for '" + song.title + "': only " + clean
                    + "/" + ran + " sources answered cleanly, the rest errored");
            return;
        }
        NegativeCache.put(this, song, clean);
    }

    private void toggleOverlay() {
        // The switch follows the user's preference, not whether the window happens to exist:
        // the window is suppressed while this app is in the foreground.
        if (overlay.isEnabledInPrefs()) {
            overlay.hide();
            broadcastState(false);
        } else {
            showOverlay();
        }
    }

    private void showOverlay() {
        overlay.rememberEnabled(true);
        if (Foreground.isForeground()) {
            // 应用内不显示悬浮歌词；离开应用时由 foregroundWatcher 自动显示。
            broadcastState(false);
            return;
        }
        if (overlay.show()) {
            overlay.setLyrics(lyrics);
            overlay.setPosition(lastPositionMs);
            broadcastState(false);
        } else {
            overlay.rememberEnabled(false);
            error = "请在系统设置中允许“显示在其他应用上层”";
            broadcastState(false);
        }
    }

    private void scheduleTicker() {
        mainHandler.removeCallbacks(ticker);
        mainHandler.post(ticker);
    }

    private void stopTicker() {
        mainHandler.removeCallbacks(ticker);
    }

    private void cancelPrepareTimeout() {
        if (prepareTimeout != null) {
            mainHandler.removeCallbacks(prepareTimeout);
            prepareTimeout = null;
        }
    }

    private void cancelOverallTimeout() {
        if (overallTimeout != null) {
            mainHandler.removeCallbacks(overallTimeout);
            overallTimeout = null;
        }
    }

    private void cancelFallbackStagger() {
        if (fallbackStagger != null) {
            mainHandler.removeCallbacks(fallbackStagger);
            fallbackStagger = null;
        }
    }

    private void releasePlayer() {
        cancelPrepareTimeout();
        if (standInPlayer == null) stopTicker();
        if (player != null) {
            try {
                player.reset();
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        // 如果替代播放器还在出声（高音质候选失败），不要把 UI 状态清成"未播放"。
        if (standInPlayer == null) {
            prepared = false;
            playing = false;
        }
    }

    /** True while a cached stand-in is the audible source (attached or detached for handover). */
    private boolean standInActive() {
        return cacheStandIn || standInPlayer != null;
    }

    /** The player currently producing sound: the candidate, or the cached stand-in. */
    private MediaPlayer activePlayer() {
        return player != null ? player : standInPlayer;
    }

    /** Stops and drops the cached stand-in, if any. Also clears the stand-in flag. */
    private void releaseStandIn() {
        MediaPlayer mp = standInPlayer;
        standInPlayer = null;
        cacheStandIn = false;
        if (mp != null) {
            try {
                if (mp.isPlaying()) mp.stop();
            } catch (Exception ignored) {
            }
            try {
                mp.reset();
            } catch (Exception ignored) {
            }
            try {
                mp.release();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Re-binds a detached cached stand-in so that it still finishes the track (auto next) or
     * dies quietly while a replacement stream is being prepared. Its old listeners belong to the
     * original prepare token and would ignore events after the handover began.
     */
    private void bindStandInDuringTransfer(final MediaPlayer mp) {
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                if (mediaPlayer != standInPlayer) return true;
                Log.w(TAG, "stand-in playback error " + what + "/" + extra);
                final boolean wasPrepared = prepared;
                releaseStandIn();
                if (wasPrepared && player == null) {
                    prepared = false;
                    playing = false;
                    broadcastState(false);
                    updateNotification();
                }
                return true;
            }
        });
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer mediaPlayer) {
                if (mediaPlayer != standInPlayer) return;
                int dur = 0;
                try {
                    dur = mediaPlayer.getDuration();
                } catch (Exception ignored) {
                }
                releaseStandIn();
                // A candidate may already be mid-prepare in the background; its events are
                // stale for this track now (generation is unchanged, so cancel it explicitly).
                cancelRace();
                loading = false;
                playing = false;
                prepared = false;
                lastPositionMs = dur;
                stopTicker();
                overlay.setPosition(lastPositionMs);
                broadcastState(false);
                updateNotification();
                final int current = generation;
                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        onTrackFinished(current);
                    }
                }, 150L);
            }
        });
    }

    /**
     * Promotes a still-living detached stand-in back to the active player after the high-quality
     * pipeline gave up. Returns false when there is no stand-in to restore.
     */
    private boolean restoreStandIn() {
        if (standInPlayer == null) return false;
        final MediaPlayer mp = standInPlayer;
        standInPlayer = null;
        cancelPrepareTimeout();
        cancelRace();
        if (player != null) {
            try {
                player.reset();
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        player = mp;
        cacheStandIn = true;
        prepared = true;
        playing = true;
        loading = false;
        preview = false;
        durationMismatch = false;
        degradedSourceName = "";
        degradedDeltaMs = 0L;
        error = "";
        sourceStatus = "";
        activeSource = CACHE_SOURCE;
        activeStreamSource = CACHE_SOURCE;
        activeStreamUrl = "";
        nowPlaying = null;
        try {
            int dur = mp.getDuration();
            if (dur > 0) durationMs = dur;
        } catch (Exception ignored) {
        }
        try {
            if (!mp.isPlaying()) mp.start();
        } catch (Exception ignored) {
        }
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                if (mediaPlayer != player) return true;
                releaseStandInAndPlayer();
                return true;
            }
        });
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer mediaPlayer) {
                if (mediaPlayer != player) return;
                playing = false;
                prepared = false;
                try {
                    lastPositionMs = mediaPlayer.getDuration();
                } catch (Exception ignored) {
                }
                stopTicker();
                overlay.setPosition(lastPositionMs);
                broadcastState(false);
                updateNotification();
                final int current = generation;
                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        onTrackFinished(current);
                    }
                }, 150L);
            }
        });
        scheduleTicker();
        broadcastState(false);
        updateNotification();
        return true;
    }

    /** Drops the currently playing cached stand-in after an unrecoverable player error. */
    private void releaseStandInAndPlayer() {
        releaseStandIn();
        releasePlayer();
        prepared = false;
        playing = false;
        loading = false;
        broadcastState(false);
        updateNotification();
    }

    private void ensureForeground() {
        if (!foregroundStarted) {
            startForeground(NOTIFICATION_ID, buildNotification());
            foregroundStarted = true;
        }
    }

    // ---------------------------------------------------------------------------------
    // Media session (what turns the notification into a real media card)
    // ---------------------------------------------------------------------------------

    private MediaSessionCompat mediaSession;
    /** Bitmaps for the notification, decoded off the main thread and kept current. */
    private final java.util.Map<String, android.graphics.Bitmap> coverCache =
            new java.util.HashMap<>();

    /**
     * Creates the session once and keeps it in sync with playback.
     *
     * <p>Without an active session whose token is handed to {@code MediaStyle}, EMUI/HarmonyOS
     * renders this as an ordinary notification - a collapsed row with no cover and no transport
     * buttons in the shade or on the lock screen. The callbacks mirror the intents the
     * notification already sends, so both paths do exactly the same thing.</p>
     */
    private void ensureMediaSession() {
        if (mediaSession != null) return;
        try {
            mediaSession = new MediaSessionCompat(this, "VKeysMusic");
            mediaSession.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
                    | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
            mediaSession.setCallback(new MediaSessionCompat.Callback() {
                @Override
                public void onPlay() {
                    if (!playing) togglePlayback();
                }

                @Override
                public void onPause() {
                    if (playing) togglePlayback();
                }

                @Override
                public void onSkipToNext() {
                    nextTrack();
                }

                @Override
                public void onSkipToPrevious() {
                    previousTrack();
                }

                @Override
                public void onStop() {
                    shutdown();
                }

                @Override
                public void onSeekTo(long positionMs) {
                    seekTo((int) Math.max(0, Math.min(Integer.MAX_VALUE, positionMs)));
                }
            });
            mediaSession.setActive(true);
            refreshMediaSession();
            Log.i(TAG, "media session created");
        } catch (Throwable e) {
            Log.w(TAG, "media session unavailable: " + e);
            mediaSession = null;
        }
    }

    /** Pushes the current track, playback state and transport actions into the session. */
    private void refreshMediaSession() {
        if (mediaSession == null) return;
        try {
            Song song = currentSong;
            MediaMetadataCompat.Builder metadata = new MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE,
                            song == null ? "VKeys 音乐" : song.title)
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST,
                            song == null ? "" : song.artist)
                    .putString(MediaMetadataCompat.METADATA_KEY_ALBUM,
                            song == null ? "" : song.album)
                    .putLong(MediaMetadataCompat.METADATA_KEY_DURATION,
                            durationMs > 0 ? durationMs : Math.max(0, song == null
                                    ? 0 : song.durationSec * 1000L));
            if (song != null && !song.cover.isEmpty()) {
                android.graphics.Bitmap art = coverCache.get(song.cover);
                if (art != null) {
                    metadata.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art);
                    metadata.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, art);
                } else {
                    loadCoverAsync(song.cover);
                }
            }
            mediaSession.setMetadata(metadata.build());

            int state = playing ? PlaybackStateCompat.STATE_PLAYING
                    : (prepared ? PlaybackStateCompat.STATE_PAUSED
                    : (loading ? PlaybackStateCompat.STATE_BUFFERING
                    : PlaybackStateCompat.STATE_NONE));
            PlaybackStateCompat.Builder playback = new PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY
                            | PlaybackStateCompat.ACTION_PAUSE
                            | PlaybackStateCompat.ACTION_PLAY_PAUSE
                            | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                            | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackStateCompat.ACTION_STOP
                            | PlaybackStateCompat.ACTION_SEEK_TO)
                    .setState(state, lastPositionMs,
                            playing ? 1f : 0f);
            mediaSession.setPlaybackState(playback.build());
        } catch (Throwable e) {
            Log.w(TAG, "refreshMediaSession failed: " + e);
        }
    }

    /** Decodes one cover and re-posts the notification once it is ready. */
    private void loadCoverAsync(final String url) {
        if (url == null || url.isEmpty() || coverLoading.contains(url)) return;
        coverLoading.add(url);
        new Thread(() -> {
            android.graphics.Bitmap bitmap = null;
            if (url.startsWith("file://") || url.startsWith("content://") || url.startsWith("/")) {
                // A downloaded song's artwork is a file on this device. java.net.URL cannot open a
                // content:// URI at all, and casting a file:// connection to HttpURLConnection threw
                // — which is why the notification and the lock screen stayed blank for every local
                // file even when its list row showed the right picture.
                android.net.Uri source = url.startsWith("/")
                        ? android.net.Uri.fromFile(new java.io.File(url))
                        : android.net.Uri.parse(url);
                try (java.io.InputStream in = getContentResolver().openInputStream(source)) {
                    if (in != null) bitmap = android.graphics.BitmapFactory.decodeStream(in);
                } catch (Exception e) {
                    Log.i(TAG, "local artwork unreadable for " + url + ": " + e.getMessage());
                } finally {
                    coverLoading.remove(url);
                }
            } else {
                java.net.HttpURLConnection conn = null;
                try {
                    conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    conn.setConnectTimeout(6000);
                    conn.setReadTimeout(8000);
                    conn.setRequestProperty("User-Agent", Http.UA);
                    conn.setRequestProperty("Referer", Http.QQ_REFERER);
                    try (java.io.InputStream in = conn.getInputStream()) {
                        bitmap = android.graphics.BitmapFactory.decodeStream(in);
                    }
                } catch (Exception ignored) {
                    // No cover is acceptable: the card simply shows its default artwork.
                } finally {
                    if (conn != null) conn.disconnect();
                    coverLoading.remove(url);
                }
            }
            final android.graphics.Bitmap art = bitmap;
            if (art == null) return;
            mainHandler.post(() -> {
                coverCache.put(url, art);
                if (art.getByteCount() > 2 * 1024 * 1024) {
                    // Very large art slows down notification rendering on EMUI; keep it bounded.
                    android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(
                            art, 512, 512, true);
                    coverCache.put(url, scaled);
                }
                refreshMediaSession();
                updateNotification();
            });
        }, "vkeys-cover").start();
    }

    /** URLs whose cover is being fetched, so one missing image is not retried in a loop. */
    private final java.util.Set<String> coverLoading =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private Notification buildNotification() {
        Intent contentIntent = new Intent(this, PlayerActivity.class);
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 10, contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = currentSong == null ? "VKeys 音乐" : currentSong.title;
        String text;
        if (currentSong == null) text = "搜索一首歌，开始播放";
        else if (loading) text = sourceStatus.isEmpty() ? "正在加载…" : sourceStatus;
        else if (!error.isEmpty()) text = error;
        else {
            text = currentSong.artist + (playing ? "  ·  正在播放" : "  ·  已暂停")
                    + "  ·  " + playMode.label;
            if (durationMismatch) text = "替代版预览 · " + currentSong.artist;
            if (queue.size() > 1 && queueIndex >= 0) {
                text = text + " (" + (queueIndex + 1) + "/" + queue.size() + ")";
            }
        }

        ensureMediaSession();
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID);
        builder.setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(content)
                .setColor(0xFFFA2D48)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW);

        // Cover art is what makes a media card look like a player instead of an alert.
        Song song = currentSong;
        if (song != null && !song.cover.isEmpty()) {
            android.graphics.Bitmap art = coverCache.get(song.cover);
            if (art != null) builder.setLargeIcon(art);
        } else if (song != null) {
            builder.setLargeIcon(defaultArtwork());
        }

        NotificationCompat.Action prev = new NotificationCompat.Action(
                R.drawable.ic_prev_white, "上一首", servicePendingIntent(ACTION_PREV, 13));
        NotificationCompat.Action toggle = new NotificationCompat.Action(
                playing ? R.drawable.ic_pause_white : R.drawable.ic_play_white,
                playing ? "暂停" : "播放", servicePendingIntent(ACTION_TOGGLE, 11));
        NotificationCompat.Action next = new NotificationCompat.Action(
                R.drawable.ic_next_white, "下一首", servicePendingIntent(ACTION_NEXT, 14));
        builder.addAction(prev).addAction(toggle).addAction(next);

        // The lock switch lives in the shade as well as on the overlay itself: a locked lyric is
        // not touchable by definition, so the notification is the only way to unlock it without
        // going back into the app.
        if (overlay != null && overlay.isShowing()) {
            boolean locked = overlay.isLocked();
            NotificationCompat.Action lock = new NotificationCompat.Action(
                    R.drawable.ic_lock_white, locked ? "解锁歌词" : "锁定歌词",
                    servicePendingIntent(ACTION_TOGGLE_OVERLAY_LOCK, 15));
            builder.addAction(lock);
            // A locked overlay passes every touch through, so the shade must also carry an
            // explicit exit. ACTION_HIDE_OVERLAY was defined but had no UI caller until now.
            NotificationCompat.Action closeLyrics = new NotificationCompat.Action(
                    R.drawable.ic_close_white, "关闭歌词",
                    servicePendingIntent(ACTION_HIDE_OVERLAY, 16));
            builder.addAction(closeLyrics);
        }
        boolean hasLockAction = overlay != null && overlay.isShowing();

        // MediaStyle + the session token is the part EMUI recognises as a media card: it then
        // renders the cover, the transport row, and mirrors it onto the lock screen.
        androidx.media.app.NotificationCompat.MediaStyle style =
                new androidx.media.app.NotificationCompat.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2);
        if (hasLockAction) {
            // Keep the collapsed row to the three transport buttons; the lock shows when expanded.
            style.setShowActionsInCompactView(0, 1, 2);
        }
        if (mediaSession != null) style.setMediaSession(mediaSession.getSessionToken());
        builder.setStyle(style);

        Notification notification = builder.build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            notification.flags |= Notification.FLAG_NO_CLEAR;
        }
        refreshMediaSession();
        return notification;
    }

    /** A neutral placeholder so the card never renders with a blank square. */
    private android.graphics.Bitmap defaultArtwork() {
        try {
            return android.graphics.BitmapFactory.decodeResource(getResources(),
                    R.mipmap.ic_launcher);
        } catch (Exception e) {
            return null;
        }
    }

    private PendingIntent servicePendingIntent(String action, int requestCode) {
        Intent intent = new Intent(this, PlaybackService.class).setAction(action);
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void updateNotification() {
        if (!foregroundStarted) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification());
        } catch (Exception e) {
            Log.w(TAG, "updateNotification failed", e);
        }
    }

    private void broadcastState(boolean includeLyrics) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyOverlayVisibilityNow();
        } else {
            mainHandler.post(new Runnable() {
                @Override public void run() { applyOverlayVisibilityNow(); }
            });
        }
        Intent state = new Intent(BROADCAST_STATE);
        state.setPackage(getPackageName());
        state.putExtra(EXTRA_PLAYING, playing);
        state.putExtra(EXTRA_PREPARED, prepared);
        // 缓存替代出声时后台升级不算"加载中"：播放键保持暂停图标，不闪加载圈。
        state.putExtra(EXTRA_LOADING, loading && !standInActive());
        state.putExtra(EXTRA_POSITION_MS, lastPositionMs);
        // Reported once: the first broadcast after a resume seek carries the offset that was
        // restored, and the receiver clears it in the next state so the Toast cannot repeat.
        state.putExtra(EXTRA_RESUMED_FROM_MS, resumedFromMs);
        resumedFromMs = 0;
        state.putExtra(EXTRA_DURATION_MS, durationMs);
        state.putExtra(EXTRA_OVERLAY_ON, overlay != null && overlay.isEnabledInPrefs());
        state.putExtra(EXTRA_OVERLAY_LOCKED, overlay != null && overlay.isLocked());
        state.putExtra(EXTRA_ERROR, error);
        state.putExtra(EXTRA_SOURCE_STATUS, sourceStatus);
        state.putExtra(EXTRA_PREVIEW, preview);
        state.putExtra(EXTRA_DURATION_MISMATCH, durationMismatch);
        state.putExtra(EXTRA_MISMATCH_SOURCE, degradedSourceName == null ? "" : degradedSourceName);
        state.putExtra(EXTRA_MISMATCH_DELTA_MS, (int) Math.min(Integer.MAX_VALUE, degradedDeltaMs));
        state.putExtra(EXTRA_RESOLVED_SOURCE_ID,
                activeSource == null || activeSource == CACHE_SOURCE ? "" : activeSource.id);
        state.putExtra(EXTRA_RESOLVED_SOURCE_NAME,
                activeSource == null || activeSource == CACHE_SOURCE ? "" : activeSource.name);
        state.putExtra(EXTRA_HAS_NEXT, playMode.hasNext(queueIndex, queue.size()));
        state.putExtra(EXTRA_HAS_PREV, playMode.hasPrevious(queueIndex, queue.size()));
        state.putExtra(EXTRA_PLAY_MODE, playMode.id);
        state.putExtra(EXTRA_PLAY_MODE_LABEL, playMode.label);
        state.putExtra(EXTRA_PLAY_MODE_GLYPH, playMode.label);
        state.putExtra(EXTRA_PLAY_MODE_ICON, playMode.iconRes);
        state.putExtra(EXTRA_QUEUE_SIZE, queue.size());
        state.putExtra(EXTRA_QUEUE_POSITION, queueIndex);
        if (includeLyrics && !queue.isEmpty()) {
            // The queue panel only refreshes with a full state, so it is shipped with the lyrics
            // payload (a handful of KB) instead of on every 400ms position tick.
            List<String> titles = new ArrayList<>();
            List<String> artists = new ArrayList<>();
            for (Song song : queue) {
                titles.add(song == null ? "" : song.title);
                artists.add(song == null ? "" : song.artist);
            }
            state.putStringArrayListExtra(EXTRA_QUEUE_TITLES, new ArrayList<>(titles));
            state.putStringArrayListExtra(EXTRA_QUEUE_ARTISTS, new ArrayList<>(artists));
        }
        state.putExtra(EXTRA_SLEEP_MODE, sleepMode);
        state.putExtra(EXTRA_SLEEP_REMAINING_MS, sleepRemainingMs);
        state.putExtra(EXTRA_SPEED_VALUE, playbackSpeed);
        if (currentSong != null) {
            state.putExtra(EXTRA_SONG_ID, currentSong.id);
            state.putExtra(EXTRA_MID, currentSong.mid);
            state.putExtra(EXTRA_TITLE, currentSong.title);
            state.putExtra(EXTRA_ARTIST, currentSong.artist);
            state.putExtra(EXTRA_ALBUM, currentSong.album);
            state.putExtra(EXTRA_COVER, currentSong.cover);
            state.putExtra(EXTRA_PAY, currentSong.pay);
            state.putExtra(EXTRA_DURATION_SEC, currentSong.durationSec);
        }
        if (includeLyrics) state.putExtra(EXTRA_LYRICS, lyricText);
        sendBroadcast(state);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "音乐播放", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("播放控制与桌面歌词");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private boolean requestAudioFocus() {
        if (audioManager == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build();
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(attributes)
                        // false => system sends AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK to our own
                        // listener and lets us apply a smooth duck, instead of hard-pausing.
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(focusListener, mainHandler)
                        .build();
            }
            return audioManager.requestAudioFocus(focusRequest)
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }
        return audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Exception ignored) {
        }
    }

    private void shutdown() {
        generation++;
        cancelOverallTimeout();
        cancelFallbackStagger();
        cancelSleepTimer();
        dropFadeOut();
        releasePlayer();
        releaseStandIn();
        if (overlay != null) {
            overlay.hide();
            overlay.rememberEnabled(false);
        }
        abandonAudioFocus();
        releaseMediaSession();
        if (foregroundStarted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
            foregroundStarted = false;
        }
        if (networkExecutor != null) networkExecutor.shutdownNow();
        if (sourceExecutor != null) sourceExecutor.shutdownNow();
        if (probeExecutor != null) probeExecutor.shutdownNow();
        if (lyricExecutor != null) lyricExecutor.shutdownNow();
        stopSelf();
    }

    /** Ends the media card cleanly so the shade does not keep a ghost session around. */
    private void releaseMediaSession() {
        if (mediaSession == null) return;
        try {
            mediaSession.setActive(false);
            mediaSession.setCallback(null);
            mediaSession.release();
        } catch (Throwable ignored) {
        }
        mediaSession = null;
    }

    @Override
    public void onDestroy() {
        serviceRunning = false;
        generation++;
        cancelOverallTimeout();
        cancelFallbackStagger();
        cancelSleepTimer();
        cancelRace();
        dropFadeOut();
        releasePlayer();
        releaseStandIn();
        Foreground.removeListener(foregroundWatcher);
        if (overlay != null) overlay.hide();
        abandonAudioFocus();
        releaseMediaSession();
        if (networkExecutor != null) networkExecutor.shutdownNow();
        if (sourceExecutor != null) sourceExecutor.shutdownNow();
        if (probeExecutor != null) probeExecutor.shutdownNow();
        if (lyricExecutor != null) lyricExecutor.shutdownNow();
        if (vadExecutor != null) vadExecutor.shutdownNow();
        // The preload pool holds its own threads and a window of URLs; both are process-local
        // and meaningless once the service is gone. The warm player is a real MediaPlayer with an
        // open CDN connection, so it must be released here or it leaks the audio decoder.
        PreloadCache.get().shutdown();
        PrewarmPlayer.get().reset("服务销毁");
        if (audioEffects != null) audioEffects.release();
        if (eqDeviceReceiverRegistered) {
            try {
                unregisterReceiver(eqDeviceReceiver);
            } catch (Exception ignored) {
            }
            eqDeviceReceiverRegistered = false;
        }
        if (noisyRegistered) {
            try {
                unregisterReceiver(noisyReceiver);
            } catch (Exception ignored) {
            }
            noisyRegistered = false;
        }
        mainHandler.removeCallbacks(crossAppResumeTick);
        pausedByCrossApp = false;
        pausedByInterrupt = false;
        if (btReceiverRegistered) {
            try { unregisterReceiver(btAutoResumeReceiver); } catch (Exception ignored) { }
            btReceiverRegistered = false;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static String messageOf(Throwable throwable) {
        if (throwable == null) return "未知错误";
        String message = throwable.getMessage();
        if (message == null || message.trim().isEmpty()) return throwable.getClass().getSimpleName();
        String sanitized = sanitizeReason(message);
        return sanitized.length() > 90 ? sanitized.substring(0, 90) : sanitized;
    }

    /**
     * Upstream APIs answer with their own internal Chinese error strings (VKeys' "系统运行错误"
     * being the notorious one). Those must never reach a toast, so any message that carries
     * server-internal wording is replaced by a neutral, actionable line.
     */
    private static String sanitizeReason(String message) {
        String clean = message.replace('\n', ' ').replace('\r', ' ').trim();
        for (String leak : UPSTREAM_NOISE) {
            if (clean.contains(leak)) return "该音源暂不可用";
        }
        return clean;
    }

    private static final String[] UPSTREAM_NOISE = {
            "系统运行错误", "系统错误", "服务器内部", "Internal Server Error",
            "系统繁忙", "系统异常"
    };

    private static String value(String input) {
        return input == null ? "" : input.trim();
    }

    /** A stream that carries the right song but the wrong length, kept for last-resort playback. */
    private static final class Mismatched {
        final String url;
        final MusicSource source;
        final long deltaMs;
        final int gen;

        Mismatched(String url, MusicSource source, long deltaMs, int gen) {
            this.url = url;
            this.source = source;
            this.deltaMs = deltaMs;
            this.gen = gen;
        }
    }

    /** A stream that produced audio but failed the duration gate during the strict pass. */
    private static final class Probe {
        final String url;
        final MusicSource source;
        final long deltaMs;
        final int actualMs;
        final int gen;
        /** Already handed to the player once as a preview. */
        boolean triedAsFallback;

        Probe(String url, MusicSource source, long deltaMs, int actualMs, int gen) {
            this.url = url;
            this.source = source;
            this.deltaMs = deltaMs;
            this.actualMs = actualMs;
            this.gen = gen;
        }

        boolean sameStreamAs(Mismatched candidate) {
            return candidate != null && candidate.url != null && candidate.url.equals(url);
        }
    }

    /** One relaxed-pass link: probe it, and when it fails, move on without waiting for the rest. */
    private static final class FallbackJob {
        String url;
        MusicSource source;
        int generation;
        boolean done;
    }
}

