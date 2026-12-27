package com.vkeys.music;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen player.
 *
 * <p>Two pages live in a {@link ViewPager2}: the transport page (artwork, metadata, controls) and
 * a dedicated lyrics page that owns the full height. They share one state source — this activity
 * receives the service broadcasts and pushes the values into both pages — so there is no
 * cross-page plumbing and no Fragment lifecycle to synchronise.</p>
 *
 * <p>The background is a blurred version of the artwork tinted to a deep, non-black colour
 * (see {@link ImmersiveBackground}), rebuilt once per song on a background thread.</p>
 */
public class PlayerActivity extends Activity {
    private static final int PAGE_ARCHIVE = 0;
    private static final int PAGE_PLAYER = 1;
    private static final int PAGE_LYRICS = 2;

    /** Explicit full-page params so a page can never be laid out smaller than the pager. */
    private static final ViewGroup.LayoutParams FRAME_MATCH =
            new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);

    // ── Page 0 ──
    private View playerPage;
    private ImageButton backButton;
    private ImageButton reportButton;
    private ImageButton overlayButton;
    private ImageButton moreButton;
    private ImageButton favoriteButton;
    private ImageButton downloadButton;
    private ImageButton playButton;
    private ProgressBar playLoading;
    private ImageButton prevButton;
    private ImageButton nextButton;
    private ImageButton playModeButton;
    private ImageButton queueButton;
    private SeekBar seekBar;
    private TextView titleView;
    private TextView artistView;
    private TextView currentTime;
    private TextView totalTime;
    private TextView sourceStatus;
    private TextView mismatchBanner;
    private CoverImageView cover;
    /** QQ-Music-style vinyl layered over the cover; the cover still loads/tints the background. */
    private VinylDiscView vinyl;
    private LyricsView inlineLyrics;

    // ── Page 1 ──
    private View lyricsPage;
    private View archivePage;
    private MusicArchiveView musicArchiveView;
    private View dotArchive;
    private LyricsView lyricsView;
    private TextView overlayLabel;
    private TextView overlayLockLabel;
    private TextView fontLabel;
    private TextView lyricsSongLabel;

    // ── Shell ──
    private ViewPager2 pager;
    private View playerRoot;
    private View dotPlayer;
    private View dotLyrics;
    private AuroraView playerAurora;
    private PagerAdapter pagerAdapter;

    private String resolvedSourceName = "";
    /** 睡眠定时：0=关，1=倒计时，2=播完当前曲。 */
    private int sleepMode = 0;
    private long sleepRemainingMs = 0L;
    /** 播放倍速，默认 1x。 */
    private float playbackSpeed = 1.0f;
    private final List<String> queueTitles = new ArrayList<>();
    private final List<String> queueArtists = new ArrayList<>();
    private QueueRecyclerAdapter queueAdapter = null;
    private int queueIndex = -1;
    private PlayMode playMode = PlayMode.LOOP_ALL;
    private Song currentSong;
    private Dialog queueDialog;

    private boolean receiverRegistered = false;
    private boolean seeking = false;
    private boolean mismatchMode = false;
    private boolean prepared = false;
    private boolean playing = false;
    private boolean loading = false;
    private boolean favorited = false;
    private boolean pendingOverlayPermission = false;
    private int durationMs = 0;
    private String lastCover = "";
    /** Previous title|artist, so a track change can be told apart from a mere progress update. */
    private String lastTrackKey = "";
    /**
     * Last queue the player handed to the service. Kept so a failed resolution can be retried
     * through {@link PlaybackLauncher#onPlaybackFailed} without touching the service's own queue.
     */
    private List<Song> activeQueue = new ArrayList<>();
    /** Error text already shown as a Toast, so one failure is reported exactly once. */
    private String handledError = "";

    /** One thread per screen: the palette/blur pass must never touch the main thread. */
    private ExecutorService backgroundExecutor;
    /** Timestamp of the artwork already rendered, so a repeated state tick is a no-op. */
    private String backgroundKey = "";

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null) handleState(intent);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        backgroundExecutor = Executors.newSingleThreadExecutor();
        bind();
        buildPager();
        registerReceiver();
        wire();
        applyImmersiveBackground(null);
    }

    private void bind() {
        pager = findViewById(R.id.playerPager);
        playerRoot = findViewById(R.id.playerRoot);
        dotPlayer = findViewById(R.id.dotPlayer);
        dotLyrics = findViewById(R.id.dotLyrics);
        dotArchive = findViewById(R.id.dotArchive);
        playerAurora = findViewById(R.id.playerAurora);
    }

    /** Inflates both pages once and wires the pager. */
    private void buildPager() {
        // ViewPager2 requires each page to fill the pager. A layout inflated with a null parent
        // silently degrades match_parent to wrap_content, which makes the pager throw
        // "Pages must fill the whole ViewPager2". Inflating against the pager keeps the params
        // the XML declares, and FRAME_MATCH is applied as a hard guarantee.
        playerPage = getLayoutInflater().inflate(R.layout.page_player, pager, false);
        lyricsPage = getLayoutInflater().inflate(R.layout.page_lyrics, pager, false);
        musicArchiveView = new MusicArchiveView(this);
        archivePage = musicArchiveView;
        playerPage.setLayoutParams(FRAME_MATCH);
        lyricsPage.setLayoutParams(FRAME_MATCH);
        archivePage.setLayoutParams(FRAME_MATCH);

        // Page 0
        backButton = playerPage.findViewById(R.id.backButton);
        reportButton = playerPage.findViewById(R.id.reportButton);
        overlayButton = playerPage.findViewById(R.id.overlayButton);
        moreButton = playerPage.findViewById(R.id.moreButton);
        favoriteButton = playerPage.findViewById(R.id.favoriteButton);
        downloadButton = playerPage.findViewById(R.id.downloadButton);
        playButton = playerPage.findViewById(R.id.playButton);
        playLoading = playerPage.findViewById(R.id.playLoading);
        prevButton = playerPage.findViewById(R.id.prevButton);
        nextButton = playerPage.findViewById(R.id.nextButton);
        playModeButton = playerPage.findViewById(R.id.playModeButton);
        queueButton = playerPage.findViewById(R.id.queueButton);
        seekBar = playerPage.findViewById(R.id.playerSeek);
        titleView = playerPage.findViewById(R.id.playerTitle);
        artistView = playerPage.findViewById(R.id.playerArtist);
        // 单击曲名 → 全网搜索歌名；作者栏用 Span 分段，斜杠两边各自可点进不同歌手主页。
        titleView.setOnClickListener(v -> openSongTitleSearch());
        artistView.setMovementMethod(LinkMovementMethod.getInstance());
        currentTime = playerPage.findViewById(R.id.playerCurrentTime);
        totalTime = playerPage.findViewById(R.id.playerTotalTime);
        sourceStatus = playerPage.findViewById(R.id.sourceStatus);
        mismatchBanner = playerPage.findViewById(R.id.lyricsMismatchBanner);
        cover = playerPage.findViewById(R.id.playerCover);
        // The cover is now an invisible 1dp decoder: it still loads the bitmap and drives the
        // immersive background tint, while the vinyl is what the user actually sees and taps.
        vinyl = playerPage.findViewById(R.id.playerVinyl);
        if (vinyl != null) {
            vinyl.setSpinEnabled(Appearance.vinylSpin(this));
            attachCoverGestures(vinyl, () -> {
                bounce(vinyl);
                pager.postDelayed(() -> pager.setCurrentItem(PAGE_LYRICS, true), 110L);
            });
        }
        // Compact lyric window on the player page: current line plus immediate context.
        inlineLyrics = playerPage.findViewById(R.id.inlineLyrics);
        inlineLyrics.setCompact(true);
        inlineLyrics.setOnClickListener(v -> pager.setCurrentItem(PAGE_LYRICS, true));

        // Page 1
        lyricsView = lyricsPage.findViewById(R.id.playerLyrics);
        // 点歌词行跳到该行时间（跟随/手动滚动两种状态都支持）。
        lyricsView.setOnLyricClickListener(timeMs ->
                PlaybackLauncher.sendIntAction(this, PlaybackService.ACTION_SEEK,
                        PlaybackService.EXTRA_SEEK_MS, timeMs));
        // 歌词页消费了触摸（为了让点击能收到 UP），横滑由这里接管切回播放页。
        lyricsView.setOnHorizontalSwipeListener(direction ->
                pager.setCurrentItem(PAGE_PLAYER, true));
        overlayLabel = lyricsPage.findViewById(R.id.overlayLabel);
        overlayLockLabel = lyricsPage.findViewById(R.id.overlayLockLabel);
        fontLabel = lyricsPage.findViewById(R.id.fontLabel);
        lyricsSongLabel = lyricsPage.findViewById(R.id.lyricsSongLabel);
        // Personalisation lives on the lyrics page as well as in settings, because that is where
        // the user is looking when they want to change how the lyrics look.
        View personalize = lyricsPage.findViewById(R.id.lyricsPersonalize);
        if (personalize != null) {
            personalize.setOnClickListener(v ->
                    startActivity(new Intent(this, AppearanceActivity.class)));
        }

        // The lyric font chosen in "我的" applies to both lyric surfaces. This must run after
        // both lyric views are bound, otherwise the full-page one is still null.
        android.graphics.Typeface lyricFace = FontManager.lyricTypeface(this);
        lyricsView.setLyricTypeface(lyricFace);
        inlineLyrics.setLyricTypeface(lyricFace);
        // The chip doubles as the current-value preview, so it must show the saved face too.
        fontLabel.setText(FontManager.label(this));
        if (lyricFace != null) fontLabel.setTypeface(lyricFace);

        pagerAdapter = new PagerAdapter();
        pager.setAdapter(pagerAdapter);
        // 三页顺序：左(0)=音乐档案卡，中(1)=默认播放面，右(2)=歌词界面（右滑进档案，左滑进歌词）。
        pager.setCurrentItem(PAGE_PLAYER, false);
        pager.setOffscreenPageLimit(1);
        // Slightly stiffer than the default so a swipe settles quickly instead of drifting.
        RecyclerView inner = (RecyclerView) pager.getChildAt(0);
        if (inner != null) {
            inner.setItemAnimator(null);
            inner.setOverScrollMode(View.OVER_SCROLL_NEVER);
        }
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateDots(position);
                if (position == PAGE_ARCHIVE) bindArchiveNow();
            }
        });
        updateDots(PAGE_PLAYER);

        // Artwork → immersive background. The listener fires whenever a new bitmap lands.
        cover.setOnArtworkAvailable(bitmap -> {
            if (vinyl != null && bitmap != null) vinyl.setBitmap(bitmap);
            String key = lastCover;
            if (key.equals(backgroundKey)) return;
            backgroundKey = key;
            applyImmersiveBackground(bitmap);
        });

        playEntranceAnimation();
    }

    private void registerReceiver() {
        IntentFilter filter = new IntentFilter(PlaybackService.BROADCAST_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
        receiverRegistered = true;
    }

    /** 播放/暂停的统一入口，供按钮与封面双击共用。 */
    private void togglePlay() {
        if (loading) {
            toast("正在获取音源…");
            return;
        }
        if (!prepared) {
            toast("当前无歌曲");
            return;
        }
        PlaybackLauncher.sendAction(this, PlaybackService.ACTION_TOGGLE);
    }

    /**
     * 封面手势：单击进歌词、双击播放/暂停；左右滑由 ViewPager2 切页。
     *
     * <p>播放页本身是 ViewPager2（左右滑切换播放/歌词页），所以这里只在封面区域接管水平手势：
     * 一旦检测到明显横向意图就请求父级不拦截，避免被 ViewPager2 抢去切页；竖向滑动不接管，
     * 仍交给页面正常滚动。双击交给 GestureDetector，不影响单击封面（保留）。</p>
     */
    private void attachCoverGestures(View cover, final Runnable onSingleTap) {
        if (cover == null) return;
        cover.setClickable(true);
        final GestureDetector detector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (onSingleTap != null) onSingleTap.run();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        togglePlay();
                        return true;
                    }
                });
        // 横滑完全交给外层 ViewPager2（左滑音乐档案、右滑歌词界面），不再把封面横滑拦截为切歌；
        // 单击进歌词、双击播放/暂停由 GestureDetector 处理，ViewPager 拦截横滑时会自动取消点击。
        cover.setOnTouchListener((v, event) -> {
            detector.onTouchEvent(event);
            return true;
        });
    }

    private float downX;
    private float downY;
    private boolean swipeHandled;

    private void wire() {
        backButton.setOnClickListener(v -> finish());
        playButton.setOnClickListener(v -> togglePlay());
        prevButton.setOnClickListener(v ->
                PlaybackLauncher.sendAction(this, PlaybackService.ACTION_PREV));
        nextButton.setOnClickListener(v ->
                PlaybackLauncher.sendAction(this, PlaybackService.ACTION_NEXT));
        playModeButton.setOnClickListener(v -> {
            playMode = playMode.next();
            renderPlayMode();
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_CYCLE_PLAY_MODE);
        });
        queueButton.setOnClickListener(v -> showQueuePanel());
        moreButton.setOnClickListener(v -> showMoreMenu());
        favoriteButton.setOnClickListener(v -> toggleFavorite());
        downloadButton.setOnClickListener(v -> downloadCurrent());
        overlayButton.setOnClickListener(v -> toggleOverlay());
        overlayLabel.setOnClickListener(v -> toggleOverlay());
        reportButton.setOnClickListener(v -> confirmReportSource());
        overlayLockLabel.setOnClickListener(
                v -> PlaybackLauncher.sendAction(this, PlaybackService.ACTION_TOGGLE_OVERLAY_LOCK));
        // Font switching is live now: the WenKai subset ships inside the APK (assets/fonts), the
        // preference already backed the row in 我的, and both lyric views accept a typeface — this
        // entry used to be the last "next version" placeholder left in the player.
        fontLabel.setOnClickListener(v -> chooseLyricFont());

        // The visible artwork is the vinyl (it carries its own click listener, bound above), so a
        // second listener on the now-invisible cover would only double-fire the page turn.
        cover.setClickable(false);

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) currentTime.setText(formatTime(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
                // The thumb grows a little under the finger: the bar is 2dp, so a 1.6x vertical
                // scale reads as "the handle is picked up" without making the track look fat.
                bar.animate().scaleX(1.02f).scaleY(1.6f).setDuration(140)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                bar.animate().scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator()).start();
                Intent intent = new Intent(PlayerActivity.this, PlaybackService.class)
                        .setAction(PlaybackService.ACTION_SEEK)
                        .putExtra(PlaybackService.EXTRA_SEEK_MS, bar.getProgress());
                try {
                    startService(intent);
                } catch (Exception ignored) {
                }
            }
        });
        setupSectionMarks();
        ScreenSize.applyPlayerResponsive(this, playerPage);
    }

    // ---------------------------------------------------------------------------------
    // Section markers (chorus / climax)
    // ---------------------------------------------------------------------------------

    private TextView chipChorus, chipClimax;
    private String sectionKey = "";

    private void seekToMsFromMark(int ms) {
        Intent intent = new Intent(PlayerActivity.this, PlaybackService.class)
                .setAction(PlaybackService.ACTION_SEEK)
                .putExtra(PlaybackService.EXTRA_SEEK_MS, ms);
        try { startService(intent); } catch (Exception ignored) { }
    }

    private void applySectionMarksToBar(SectionMarks m) {
        if (m == null || seekBar == null) return;
        int durMs = seekBar.getMax() > 0 ? seekBar.getMax() : m.durationSec * 1000;
        if (seekBar instanceof FluidSeekBar) {
            ((FluidSeekBar) seekBar).setSectionMarks(m.chorusSec * 1000L, m.climaxSec * 1000L, durMs);
        }
        if (chipChorus != null) {
            chipChorus.setVisibility(View.VISIBLE);
            chipChorus.setText("副歌 " + formatTime(m.chorusSec * 1000));
        }
        if (chipClimax != null) {
            chipClimax.setVisibility(View.VISIBLE);
            chipClimax.setText("高潮 " + formatTime(m.climaxSec * 1000));
        }
    }

    private void refreshSectionMarks() {
        final Song s = currentSong;
        if (s == null || seekBar == null) return;
        String key = (s.mid == null ? "" : s.mid) + "|" + s.title + "|" + s.artist;
        if (key.equals(sectionKey)) return;
        sectionKey = key;
        if (seekBar instanceof FluidSeekBar) ((FluidSeekBar) seekBar).clearSectionMarks();
        if (chipChorus != null) chipChorus.setVisibility(View.GONE);
        if (chipClimax != null) chipClimax.setVisibility(View.GONE);
        SectionMarks cached = SectionMarks.loadCachedSync(this, s);
        if (cached != null) { applySectionMarksToBar(cached); return; }
        SectionMarks.analyzeAsync(this, s, m -> {
            if (isFinishing() || currentSong == null) return;
            String now = (currentSong.mid == null ? "" : currentSong.mid) + "|" + currentSong.title + "|" + currentSong.artist;
            if (now.equals(sectionKey)) applySectionMarksToBar(m);
        });
    }

    private void setupSectionMarks() {
        chipChorus = playerPage.findViewById(R.id.chipChorus);
        chipClimax = playerPage.findViewById(R.id.chipClimax);
        if (chipChorus != null) chipChorus.setOnClickListener(v -> {
            SectionMarks m = currentSong == null ? null : SectionMarks.loadCachedSync(this, currentSong);
            if (m != null) seekToMsFromMark(m.chorusSec * 1000);
        });
        if (chipClimax != null) chipClimax.setOnClickListener(v -> {
            SectionMarks m = currentSong == null ? null : SectionMarks.loadCachedSync(this, currentSong);
            if (m != null) seekToMsFromMark(m.climaxSec * 1000);
        });
        if (seekBar instanceof FluidSeekBar) {
            ((FluidSeekBar) seekBar).setOnMarkerTapListener((kind, ms) -> seekToMsFromMark((int) ms));
        }
    }

    // ---------------------------------------------------------------------------------
    // Immersive background
    // ---------------------------------------------------------------------------------

    /**
     * Rebuilds the blurred/tinted background. Cheap enough to call on every artwork change and
     * intentionally asynchronous, so the palette pass never stutters the pager.
     */
    private void applyImmersiveBackground(Bitmap artwork) {
        final int accent = ThemeColors.accent(this);
        // A user-chosen backdrop wins over the artwork tint: that is the whole point of picking it.
        if (CustomBackdrop.enabled(this)) {
            final Bitmap custom = CustomBackdrop.load(this);
            if (custom != null) {
                backgroundExecutor.execute(() -> {
                    final ImmersiveBackground.Result result =
                            ImmersiveBackground.build(custom, accent);
                    runOnUiThread(() -> setBackground(result));
                });
                return;
            }
        }
        if (artwork == null) {
            setBackground(ImmersiveBackground.fallback(accent));
            return;
        }
        final Bitmap source = artwork;
        backgroundExecutor.execute(() -> {
            final ImmersiveBackground.Result result = ImmersiveBackground.build(source, accent);
            runOnUiThread(() -> setBackground(result));
        });
    }

    private void setBackground(ImmersiveBackground.Result result) {
        if (isFinishing() || result == null) return;
        Drawable drawable = result.drawable;
        playerRoot.setBackground(drawable);
        // 主键光球、进度条、极光叠层与黑胶光环都继承封面主色，整页色调统一。
        playButton.setBackground(AccentDrawable.of(this, result.accent));
        if (playerAurora != null) playerAurora.setAccent(result.accent);
        if (seekBar instanceof FluidSeekBar) ((FluidSeekBar) seekBar).setAccent(result.accent);
        if (vinyl != null) vinyl.setAccent(result.accent);
    }

    // ---------------------------------------------------------------------------------
    // Favourite
    // ---------------------------------------------------------------------------------

    private void toggleFavorite() {
        if (currentSong == null) {
            toast("当前没有歌曲");
            return;
        }
        favorited = Favorites.toggle(this, currentSong);
        renderFavorite(true);
    }

    /** Updates the heart. {@code animate} adds a spring-like pop on a real user action. */
    private void renderFavorite(boolean animate) {
        favoriteButton.setImageResource(
                favorited ? R.drawable.ic_heart_fill : R.drawable.ic_heart_outline);
        favoriteButton.setColorFilter(favorited ? ThemeColors.accent(this) : 0xF2FFFFFF);
        if (!animate) return;
        ObjectAnimator pop = ObjectAnimator.ofPropertyValuesHolder(favoriteButton,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.3f, 0.92f, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.3f, 0.92f, 1f));
        pop.setDuration(320L);
        pop.start();
    }

    // ---------------------------------------------------------------------------------
    // Menus
    // ---------------------------------------------------------------------------------

    /**
     * Bottom sheet for the "更多" button, built in code so it inherits the app's dark rounded
     * look instead of the platform's translucent list dialog (which clashed with the player).
     */
    private void showMoreMenu() {
        final Dialog sheet = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        View content = buildMoreSheet(sheet);

        // Full-screen transparent scrim so the dimmed blank area belongs to the dialog and a
        // tap there dismisses the sheet. The window used to wrap only the sheet's own height,
        // which let blank-area touches fall through to the player underneath and close nothing.
        FrameLayout scrim = new FrameLayout(this);
        scrim.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        scrim.setBackgroundColor(Color.TRANSPARENT);
        scrim.setOnClickListener(v -> sheet.dismiss());
        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        contentLp.gravity = Gravity.BOTTOM;
        scrim.addView(content, contentLp);

        sheet.setContentView(scrim);
        Window window = sheet.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.dimAmount = 0.5f;
            lp.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            window.setAttributes(lp);
        }
        sheet.setCanceledOnTouchOutside(true);
        sheet.show();
    }

    /** Builds the sheet view: a drag handle, a title and the rows. */
    private View buildMoreSheet(final Dialog sheet) {
        int pad = dp(20);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        root.setPadding(pad, dp(10), pad, dp(18));
        root.setClickable(true);

        FrameLayout handle = new FrameLayout(this);
        handle.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(24)));
        View grabber = new View(this);
        grabber.setBackgroundResource(R.drawable.bg_pager_dot_active);
        FrameLayout.LayoutParams gLp = new FrameLayout.LayoutParams(dp(36), dp(4));
        gLp.gravity = Gravity.CENTER;
        handle.addView(grabber, gLp);
        final float[] startY = new float[1];
        handle.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY[0] = event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = event.getRawY() - startY[0];
                    if (dy < 0f) dy = 0f;
                    root.setTranslationY(dy);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float dy = event.getRawY() - startY[0];
                    if (event.getActionMasked() == MotionEvent.ACTION_UP && dy > dp(56)) {
                        sheet.dismiss();
                    } else {
                        root.animate().translationY(0f).setDuration(160).start();
                    }
                    return true;
                }
                default:
                    return false;
            }
        });
        root.addView(handle);

        TextView title = new TextView(this);
        title.setText("更多");
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(16);
        title.setPadding(0, 0, 0, dp(4));
        root.addView(title);

        // 1. 声音与播放（当下怎么放）
        root.addView(moreSectionLabel("声音与播放"));
        root.addView(moreRow(R.drawable.ic_play_fill, "播放倍速",
                playbackSpeed == 1.0f ? "正常速度 1.0x" : "当前 " + playbackSpeed + "x · 点击调整",
                v -> {
                    sheet.dismiss();
                    showSpeedDialog();
                }));
        int cfMs = PlaybackService.readCrossfadeMs(this);
        String cfSub = cfMs <= 0 ? "已关闭 · 切歌直接衔接" : (cfMs + "ms 淡入淡出 · 预热完成时无缝衔接");
        root.addView(moreRow(R.drawable.ic_play_fill, "淡入淡出", cfSub, v -> {
            sheet.dismiss();
            showCrossfadeDialog();
        }));
        root.addView(moreRow(R.drawable.ic_history, "睡眠定时",
                sleepMode == 0 ? "定时停止 · 最后 5 分钟可渐弱" : sleepLabel(),
                v -> {
                    sheet.dismiss();
                    new SettingsPanels(this, null).uShowSleepDialog();
                }));

        // 2. 收藏与分享（这首歌怎么带走）
        root.addView(moreSectionLabel("收藏与分享"));
        root.addView(moreRow(R.drawable.ic_playlist, "加入歌单",
                "把当前这首歌收进本机歌单", v -> {
                    sheet.dismiss();
                    if (currentSong == null) {
                        toast("当前没有歌曲");
                        return;
                    }
                    PlaylistPicker.show(this, currentSong);
                }));
        root.addView(moreRow(R.drawable.ic_font, "歌词海报",
                "挑一句歌词生成高清卡片，保存相册或分享", v -> {
                    sheet.dismiss();
                    showLyricPosterPicker();
                }));
        root.addView(moreRow(R.drawable.ic_play_fill, "高潮铃声工坊",
                "截取副歌或高潮做成铃声，可一键设为手机铃声", v -> {
                    sheet.dismiss();
                    RingtoneDialog.show(this, currentSong);
                }));

        // 3. 音源修复（合并原报错换源与换一个音源）
        root.addView(moreSectionLabel("音源修复"));
        root.addView(moreRow(R.drawable.md_search, "换源与播放修复",
                "报错拉黑重搜 / 手动换一个版本", v -> {
                    sheet.dismiss();
                    showSourceRepairSheet();
                }));
        return root;
    }

    private TextView moreSectionLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11.5f);
        t.setTextColor(getColor(R.color.text_muted));
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    private void showCrossfadeDialog() {
        final int[] vals = {0, 300, 1500, 3000};
        final String[] names = {"关闭淡入淡出", "300ms 顺滑衔接", "1.5s 自然过渡", "3s 氛围交融"};
        final int cur = PlaybackService.readCrossfadeMs(this);
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        TextView t = new TextView(this);
        t.setText("淡入淡出");
        t.setTextSize(16f);
        t.setTextColor(getColor(R.color.text_primary));
        t.setPadding(0, 0, 0, dp(6));
        box.addView(t);
        TextView sub = new TextView(this);
        sub.setText("自动连播时旧歌渐弱、新歌渐入；需下一首已预热就绪时生效，没预热时直接切歌保证不断档。");
        sub.setTextSize(11.5f);
        sub.setTextColor(getColor(R.color.text_secondary));
        sub.setPadding(0, 0, 0, dp(10));
        sub.setLineSpacing(dp(3), 1f);
        box.addView(sub);
        for (int i = 0; i < vals.length; i++) {
            final int val = vals[i];
            final String label = names[i];
            TextView row = new TextView(this);
            boolean on = (cur == val) || (val == 300 && cur > 0 && cur < 600);
            row.setText(names[i] + (cur == val ? "   ✓" : ""));
            row.setTextSize(14f);
            row.setTextColor(on ? ThemeColors.accent(this) : getColor(R.color.text_primary));
            row.setGravity(Gravity.CENTER);
            row.setBackgroundResource(R.drawable.bg_font_row);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
            lp.bottomMargin = dp(6);
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                PlaybackService.writeCrossfadeMs(this, val);
                toast(val == 0 ? "已关闭淡入淡出" : "已设为「" + label + "」");
                d.dismiss();
            });
            box.addView(row);
        }
        d.setContentView(box);
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.55f);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.86f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void showSourceRepairSheet() {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        TextView t = new TextView(this);
        t.setText("换源与播放修复");
        t.setTextSize(16f);
        t.setTextColor(getColor(R.color.text_primary));
        t.setPadding(0, 0, 0, dp(12));
        box.addView(t);
        TextView a = new TextView(this);
        a.setText("报错拉黑重搜\n当前音源版本不对？拉黑它并全网重搜");
        a.setTextSize(14f);
        a.setLineSpacing(dp(3), 1f);
        a.setTextColor(getColor(R.color.text_primary));
        a.setGravity(Gravity.CENTER_VERTICAL);
        a.setPadding(dp(14), dp(10), dp(14), dp(10));
        a.setBackgroundResource(R.drawable.bg_font_row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        lp.bottomMargin = dp(8);
        a.setLayoutParams(lp);
        a.setOnClickListener(v -> { d.dismiss(); confirmReportSource(); });
        box.addView(a);
        TextView b = new TextView(this);
        b.setText("换一个版本\n跳过当前音源，换成一个不同的版本");
        b.setTextSize(14f);
        b.setLineSpacing(dp(3), 1f);
        b.setTextColor(getColor(R.color.text_primary));
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setBackgroundResource(R.drawable.bg_font_row);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        b.setLayoutParams(bp);
        b.setOnClickListener(v -> {
            d.dismiss();
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_RESWITCH);
            toast("正在换一个音源…");
        });
        box.addView(b);
        d.setContentView(box);
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.55f);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.86f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** One icon + text row of the bottom sheet. */
    private View moreRow(int iconRes, String label, String subtitle,
                         View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int vPad = dp(14);
        row.setPadding(dp(4), vPad, dp(4), vPad);
        row.setBackgroundResource(R.drawable.bg_card_ripple);
        row.setOnClickListener(click);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(4);
        row.setLayoutParams(rLp);

        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(ThemeColors.accent(this));
        int iconSize = dp(22);
        icon.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
        row.addView(icon);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.setPadding(dp(14), 0, 0, 0);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextColor(getColor(R.color.text_primary));
        name.setTextSize(15);
        texts.addView(name);

        TextView desc = new TextView(this);
        desc.setText(subtitle);
        desc.setTextColor(getColor(R.color.text_muted));
        desc.setTextSize(11);
        desc.setPadding(0, dp(3), 0, 0);
        texts.addView(desc);
        row.addView(texts);
        return row;
    }

    private void updateDots(int page) {
        dotPlayer.setBackgroundResource(page == PAGE_PLAYER
                ? R.drawable.bg_pager_dot_active : R.drawable.bg_pager_dot);
        dotLyrics.setBackgroundResource(page == PAGE_LYRICS
                ? R.drawable.bg_pager_dot_active : R.drawable.bg_pager_dot);
        if (dotArchive != null) {
            dotArchive.setBackgroundResource(page == PAGE_ARCHIVE
                    ? R.drawable.bg_pager_dot_active : R.drawable.bg_pager_dot);
        }
    }

    /** 把当前歌曲与歌词交给音乐档案页；同曲重复进入只增量刷新不重复请求。 */
    private void bindArchiveNow() {
        if (musicArchiveView == null || currentSong == null) return;
        java.util.List<LrcLine> lines = lyricsView != null ? lyricsView.getLines() : null;
        musicArchiveView.bindSong(currentSong, lines);
    }

    private void toggleOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !Settings.canDrawOverlays(this)) {
            pendingOverlayPermission = true;
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                toast("请允许悬浮窗权限，返回后自动开启");
            } catch (Exception e) {
                toast("请手动在系统设置中授予悬浮窗权限");
            }
            return;
        }
        PlaybackLauncher.sendAction(this, PlaybackService.ACTION_TOGGLE_OVERLAY);
    }

    private void applyMismatchMode(boolean mismatch, String sourceLabel, int deltaMs) {
        if (mismatch == mismatchMode && mismatch) {
            mismatchBanner.setText(bannerText(sourceLabel, deltaMs));
            return;
        }
        mismatchMode = mismatch;
        if (mismatch) {
            mismatchBanner.setText(bannerText(sourceLabel, deltaMs));
            mismatchBanner.setVisibility(View.VISIBLE);
            lyricsView.setManualScroll(true);
            inlineLyrics.setManualScroll(true);
        } else {
            mismatchBanner.setVisibility(View.GONE);
            lyricsView.setManualScroll(false);
            inlineLyrics.setManualScroll(false);
        }
    }

    private String bannerText(String sourceLabel, int deltaMs) {
        StringBuilder sb = new StringBuilder("音源时长与歌词不匹配，仅供预览");
        if (!sourceLabel.isEmpty()) sb.append(" · 替代源：").append(sourceLabel);
        if (deltaMs > 0) {
            sb.append(" · 相差 ").append(String.format(Locale.US, "%.0f", deltaMs / 1000.0))
                    .append(" 秒");
        }
        return sb.toString();
    }

    /** Mode icon: tinted with the accent unless it sits on the default list-loop. */
    private void renderPlayMode() {
        if (playModeButton == null) return;
        playModeButton.setImageResource(iconForMode(playMode));
        playModeButton.setColorFilter(playMode == PlayMode.LOOP_ALL
                ? 0xD9FFFFFF : ThemeColors.accent(this));
        playModeButton.setContentDescription(playMode.label);
    }

    private int iconForMode(PlayMode mode) {
        switch (mode) {
            case LOOP_ONE:
                return R.drawable.ic_repeat_one;
            case SHUFFLE:
                return R.drawable.ic_shuffle;
            case SEQUENTIAL:
                return R.drawable.ic_skip_next;
            case LOOP_ALL:
            default:
                return R.drawable.ic_repeat;
        }
    }

    // ---------------------------------------------------------------------------------
    // Queue panel
    // ---------------------------------------------------------------------------------

    private void showQueuePanel() {
        if (queueDialog != null && queueDialog.isShowing()) {
            queueDialog.dismiss();
            return;
        }
        View panel = getLayoutInflater().inflate(R.layout.panel_queue, null, false);
        androidx.recyclerview.widget.RecyclerView list =
                panel.findViewById(R.id.queueList);
        TextView empty = panel.findViewById(R.id.queueEmpty);
        TextView meta = panel.findViewById(R.id.queueMeta);
        TextView modeChip = panel.findViewById(R.id.queueModeChip);
        panel.findViewById(R.id.queueClose).setOnClickListener(v -> queueDialog.dismiss());
        modeChip.setOnClickListener(v -> {
            playMode = playMode.next();
            renderPlayMode();
            renderQueueHeader(modeChip, meta);
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_CYCLE_PLAY_MODE);
        });

        final QueueRecyclerAdapter adapter = new QueueRecyclerAdapter(position -> {
            queueDialog.dismiss();
            PlaybackLauncher.sendIntAction(this, PlaybackService.ACTION_PLAY_INDEX,
                    PlaybackService.EXTRA_QUEUE_INDEX, position);
        });
        list.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        list.setAdapter(adapter);
        queueAdapter = adapter;
        // 拖拽排序 + 侧滑删除：改的是播放队列顺序，由 service 统一处理保证与播放索引一致。
        new androidx.recyclerview.widget.ItemTouchHelper(
                new androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
                        androidx.recyclerview.widget.ItemTouchHelper.UP
                                | androidx.recyclerview.widget.ItemTouchHelper.DOWN,
                        androidx.recyclerview.widget.ItemTouchHelper.LEFT
                                | androidx.recyclerview.widget.ItemTouchHelper.RIGHT) {
                    @Override
                    public boolean onMove(androidx.recyclerview.widget.RecyclerView rv,
                                          androidx.recyclerview.widget.RecyclerView.ViewHolder from,
                                          androidx.recyclerview.widget.RecyclerView.ViewHolder to) {
                        int a = from.getAdapterPosition();
                        int b = to.getAdapterPosition();
                        if (a < 0 || b < 0 || a == b) return false;
                        // Optimistic local move; service keeps the authoritative order in sync.
                        String title = queueTitles.remove(a);
                        String artist = queueArtists.remove(a);
                        queueTitles.add(b, title);
                        queueArtists.add(b, artist);
                        int oldIndex = queueIndex;
                        if (queueIndex == a) queueIndex = b;
                        else if (a < oldIndex && b >= oldIndex) queueIndex--;
                        else if (a > oldIndex && b <= oldIndex) queueIndex++;
                        adapter.notifyItemMoved(a, b);
                        PlaybackLauncher.sendTwoIntAction(PlayerActivity.this,
                                PlaybackService.ACTION_QUEUE_MOVE,
                                PlaybackService.EXTRA_QUEUE_FROM, a,
                                PlaybackService.EXTRA_QUEUE_TO, b);
                        return true;
                    }

                    @Override
                    public void onSwiped(androidx.recyclerview.widget.RecyclerView.ViewHolder h,
                                         int direction) {
                        int position = h.getAdapterPosition();
                        if (position < 0) return;
                        queueTitles.remove(position);
                        if (position < queueArtists.size()) queueArtists.remove(position);
                        adapter.notifyItemRemoved(position);
                        if (queueTitles.isEmpty()) {
                            empty.setVisibility(View.VISIBLE);
                            list.setVisibility(View.GONE);
                        }
                        renderQueueHeader(modeChip, meta);
                        PlaybackLauncher.sendIntAction(PlayerActivity.this,
                                PlaybackService.ACTION_QUEUE_REMOVE,
                                PlaybackService.EXTRA_QUEUE_INDEX, position);
                    }
                }).attachToRecyclerView(list);
        boolean hasItems = !queueTitles.isEmpty();
        list.setVisibility(hasItems ? View.VISIBLE : View.GONE);
        empty.setVisibility(hasItems ? View.GONE : View.VISIBLE);
        renderQueueHeader(modeChip, meta);
        if (hasItems) {
            list.scrollToPosition(Math.max(0, queueIndex));
        }

        int height = Math.min(Math.round(getResources().getDisplayMetrics().heightPixels * 0.66f),
                dp(520));
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0.55f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.gravity = Gravity.BOTTOM;
            window.setAttributes(params);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, height);
        }
        dialog.setOnDismissListener(d -> {
            queueDialog = null;
            queueAdapter = null;
        });
        dialog.show();
        queueDialog = dialog;
    }

    private void refreshQueueDialog() {
        // 面板打开时就地更新，不重建 Dialog：否则拖拽/侧滑会被广播打断、面板闪动。
        if (queueDialog != null && queueDialog.isShowing()) {
            if (queueAdapter != null) queueAdapter.notifyDataSetChanged();
        }
    }

    private void renderQueueHeader(TextView modeChip, TextView meta) {
        if (modeChip != null) {
            modeChip.setText(playMode.label);
            modeChip.setTextColor(playMode == PlayMode.LOOP_ALL
                    ? getColor(R.color.text_secondary) : ThemeColors.accent(this));
        }
        if (meta != null) {
            if (queueTitles.isEmpty()) {
                meta.setText("当前没有播放队列");
            } else {
                meta.setText(queueTitles.size() + " 首 · 当前第 "
                        + (queueIndex + 1) + " 首 · 点击任意歌曲跳转");
            }
        }
    }

    /** RecyclerView adapter for the queue panel: swipe/drag handled by ItemTouchHelper. */
    private final class QueueRecyclerAdapter
            extends androidx.recyclerview.widget.RecyclerView.Adapter<QueueRecyclerAdapter.Holder> {
        private final java.util.function.IntConsumer onClick;

        QueueRecyclerAdapter(java.util.function.IntConsumer onClick) {
            this.onClick = onClick;
        }

        @Override
        public Holder onCreateViewHolder(android.view.ViewGroup parent, int viewType) {
            View row = getLayoutInflater().inflate(R.layout.item_queue, parent, false);
            return new Holder(row);
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            boolean current = position == queueIndex;
            holder.index.setText(current ? "▶" : String.valueOf(position + 1));
            holder.index.setTextColor((current ? ThemeColors.accent(PlayerActivity.this) : getColor(R.color.text_muted)));
            holder.title.setText(queueTitles.get(position));
            holder.title.setTextColor((current ? ThemeColors.accent(PlayerActivity.this) : getColor(R.color.text_primary)));
            holder.artist.setText(position < queueArtists.size() ? queueArtists.get(position) : "");
            holder.now.setVisibility(current ? View.VISIBLE : View.GONE);
        }

        @Override
        public int getItemCount() {
            return queueTitles.size();
        }

        final class Holder extends androidx.recyclerview.widget.RecyclerView.ViewHolder {
            final TextView index;
            final TextView title;
            final TextView artist;
            final TextView now;

            Holder(View itemView) {
                super(itemView);
                index = itemView.findViewById(R.id.queueItemIndex);
                title = itemView.findViewById(R.id.queueItemTitle);
                artist = itemView.findViewById(R.id.queueItemArtist);
                now = itemView.findViewById(R.id.queueItemNow);
                itemView.setOnClickListener(v -> {
                    int pos = getAdapterPosition();
                    if (pos != androidx.recyclerview.widget.RecyclerView.NO_POSITION
                            && onClick != null) onClick.accept(pos);
                });
            }
        }
    }

    private final class QueueAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return queueTitles.size();
        }

        @Override
        public Object getItem(int position) {
            return queueTitles.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView != null ? convertView
                    : getLayoutInflater().inflate(R.layout.item_queue, parent, false);
            boolean current = position == queueIndex;
            TextView index = row.findViewById(R.id.queueItemIndex);
            TextView title = row.findViewById(R.id.queueItemTitle);
            TextView artist = row.findViewById(R.id.queueItemArtist);
            TextView now = row.findViewById(R.id.queueItemNow);
            index.setText(current ? "▶" : String.valueOf(position + 1));
            index.setTextColor((current ? ThemeColors.accent(PlayerActivity.this) : getColor(R.color.text_muted)));
            title.setText(queueTitles.get(position));
            title.setTextColor((current ? ThemeColors.accent(PlayerActivity.this) : getColor(R.color.text_primary)));
            artist.setText(position < queueArtists.size() ? queueArtists.get(position) : "");
            now.setVisibility(current ? View.VISIBLE : View.GONE);
            return row;
        }
    }

    private void confirmReportSource() {
        if (!prepared || resolvedSourceName.isEmpty()) {
            toast("当前没有正在播放的音源");
            return;
        }
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("听到的是谁唱的？（可留空）");
        input.setSingleLine(true);
        input.setTextColor(getColor(R.color.text_primary));
        input.setHintTextColor(getColor(R.color.text_muted));
        int pad = dp(16);
        input.setPadding(pad, pad, pad, pad);

        new android.app.AlertDialog.Builder(this)
                .setTitle("音源版本有误？")
                .setMessage("当前音源：" + resolvedSourceName
                        + "\n\n演唱者/版本不对？拉黑这个音源后会立刻删除缓存并重新全网搜索。")
                .setView(input)
                .setNegativeButton("取消", null)
                .setNeutralButton("仅重新搜索", (dialog, which) ->
                        PlaybackLauncher.sendAction(this, PlaybackService.ACTION_RESWITCH))
                .setPositiveButton("拉黑并重搜", (dialog, which) -> {
                    String wrong = input.getText().toString();
                    PlaybackLauncher.sendAction(this, PlaybackService.ACTION_REPORT_WRONG_SOURCE,
                            PlaybackService.EXTRA_WRONG_ARTIST, wrong);
                    toast("已拉黑 " + resolvedSourceName + "，重新搜索中…");
                })
                .show();
    }

    /**
     * Shown when a song came back with no playable stream at all: the negative cache says so, or
     * the pool really was exhausted. Offers the one action that dismisses every automatic
     * short-circuit, which is the only useful thing a user can do at that point.
     */
    private void showNoSourceRetry() {
        if (isFinishing() || isDestroyed()) return;
        new android.app.AlertDialog.Builder(this)
                .setTitle("没有可用的音源")
                .setMessage("这首歌在全网音源里暂时都找不到可播放的版本。\n\n"
                        + "可以点「强制重试」清空缓存重新查找一次。")
                .setNegativeButton("知道了", null)
                .setPositiveButton("强制重试", (dialog, which) -> forceRetryCurrentSong())
                .show();
    }

    /**
     * Downloads the stream that is playing right now.
     *
     * <p>The URL is read from the service at the instant of the tap rather than from the last
     * broadcast: a CDN signature can expire within minutes, so the freshest link is the only one
     * worth downloading. No stream means the song was never resolved, and the user gets the
     * documented message instead of a silent button.</p>
     */
    private void downloadCurrent() {
        PlaybackService.NowPlaying stream = PlaybackService.currentStream();
        if (stream == null || stream.song == null) {
            toast("暂无可下载的音源");
            return;
        }
        if (downloading) return;
        downloading = true;
        startDownloadSpinner();
        AudioDownloader.download(this, stream.url, stream.song, stream.headers,
                (result, message) -> {
                    downloading = false;
                    stopDownloadSpinner();
                    if (!isFinishing() && !isDestroyed()) toast(message);
                    android.util.Log.i("VKeysPlayer", "download result=" + result + " " + message);
                });
    }

    private boolean downloading = false;
    private android.widget.ProgressBar downloadSpinner;

    /**
     * Swaps the download glyph for a small indeterminate ring while the file is on its way.
     *
     * <p>Overlaid in the button's own frame rather than replacing the layout: the top bar is a
     * horizontal row of 44dp icons, and inserting a differently-sized view there would push the
     * title around. The ring is removed the moment the result arrives.</p>
     */
    private void startDownloadSpinner() {
        if (downloadButton == null || downloadSpinner != null) return;
        downloadButton.setColorFilter(0x33FFFFFF);
        downloadButton.setEnabled(false);
        android.widget.ProgressBar ring = new android.widget.ProgressBar(this);
        ring.setIndeterminate(true);
        ring.setIndeterminateTintList(
                android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE));
        if (downloadButton.getParent() instanceof android.view.ViewGroup) {
            android.view.ViewGroup parent = (android.view.ViewGroup) downloadButton.getParent();
            android.widget.FrameLayout.LayoutParams lp =
                    new android.widget.FrameLayout.LayoutParams(dp(18), dp(18),
                            android.view.Gravity.CENTER);
            parent.addView(ring, lp);
            downloadSpinner = ring;
        }
    }

    private void stopDownloadSpinner() {
        if (downloadButton != null) {
            downloadButton.setColorFilter(0xF2FFFFFF);
            downloadButton.setEnabled(true);
        }
        if (downloadSpinner != null) {
            if (downloadSpinner.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) downloadSpinner.getParent()).removeView(downloadSpinner);
            }
            downloadSpinner = null;
        }
    }

    // ---------------------------------------------------------------------------------
    // State
    // ---------------------------------------------------------------------------------

    /**
     * "强制重试": the one command that outranks every automatic decision the router makes.
     *
     * <p>It exists because of the negative-result cache. When a song is cached as "no source",
     * the next tap answers instantly with that verdict; this button is how the user says "I do
     * not believe you, try again", so it clears the cache, the dead-link memory and the platform
     * breakers before walking the pool once more.</p>
     */
    private void forceRetryCurrentSong() {
        toast("正在强制重试：清空缓存、重置熔断…");
        PlaybackLauncher.sendAction(this, PlaybackService.ACTION_FORCE_RETRY);
    }

    /**
     * Lyric typeface chooser, opened from the chip on the lyrics page.
     *
     * <p>All bundled faces are open-source (SIL OFL) subsets of the same 3970-character set
     * (ASCII + GB2312 level-1 + CJK punctuation); rare characters fall back to the system font
     * through normal font fallback. The picker itself lives in {@link LyricFontPicker} so this
     * page and 我的 share one dialog instead of two drifting copies.</p>
     */
    /** 单击曲名：用当前歌名做一次全网搜索。 */
    private void openSongTitleSearch() {
        String title = titleView == null || titleView.getText() == null
                ? "" : titleView.getText().toString().trim();
        if (title.isEmpty() || "还没有播放歌曲".equals(title)) return;
        Intent intent = new Intent(this, SearchActivity.class);
        intent.putExtra(SearchActivity.EXTRA_QUERY, title);
        startActivity(intent);
    }

    /**
     * 作者栏渲染：按斜杠/顿号等拆开，每位歌手一个可点击 Span，点谁进谁的主页；
     * 单歌手时整行可点。可点击文字用主题橙色，和普通分隔符号视觉上区分开。
     */
    private void renderArtist(final String artist) {
        if (artistView == null) return;
        if (artist.isEmpty()) {
            artistView.setText("");
            return;
        }
        final String[] names = ArtistPages.split(artist);
        SpannableString spannable = new SpannableString(artist);
        int cursor = 0;
        for (final String name : names) {
            int start = artist.indexOf(name, cursor);
            if (start < 0) continue;
            int end = start + name.length();
            final String target = name;
            spannable.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    ArtistPages.open(PlayerActivity.this, target);
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            spannable.setSpan(new ForegroundColorSpan(ThemeColors.accent(this)),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            cursor = end;
        }
        artistView.setText(spannable);
    }

    /** 播放倍速选择弹窗。 */
    private void showSpeedDialog() {
        final float[] speeds = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog);
        box.setPadding(dp(18), dp(18), dp(18), dp(10));
        TextView title = new TextView(this);
        title.setText("播放倍速");
        title.setTextSize(17);
        title.setTextColor(getColor(R.color.text_primary));
        title.setPadding(0, 0, 0, dp(12));
        box.addView(title);
        for (final float speed : speeds) {
            TextView row = new TextView(this);
            row.setText(speed == 1.0f ? "1.0x  正常" : speed + "x");
            row.setTextSize(14);
            row.setTextColor(Math.abs(speed - playbackSpeed) < 0.01f
                    ? ThemeColors.accent(this) : getColor(R.color.text_primary));
            row.setPadding(dp(18), dp(13), dp(18), dp(13));
            row.setBackgroundResource(R.drawable.bg_font_row);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                Intent intent = new Intent(this, PlaybackService.class)
                        .setAction(PlaybackService.ACTION_SET_SPEED)
                        .putExtra(PlaybackService.EXTRA_SPEED, speed);
                try {
                    startService(intent);
                    toast("已设为 " + speed + "x");
                } catch (Exception ignored) {
                }
                dialog.dismiss();
            });
            box.addView(row);
        }
        dialog.setContentView(box);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0.62f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.86f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            window.setAttributes(params);
        }
    }

    /** 睡眠定时的简短状态文案，用于"更多"菜单副标题。 */
    private String sleepLabel() {
        if (sleepMode == 0) return "设定时间后自动停止播放";
        if (sleepMode == 2) return "播完当前曲后停止 · 点击取消";
        if (sleepMode == 3) return "播完这批歌后停止";
        long sec = (sleepRemainingMs + 999) / 1000;
        return String.format(java.util.Locale.ROOT, "剩余 %02d:%02d · 点击取消",
                (int) (sec / 60), (int) (sec % 60));
    }

    /** 睡眠定时选择弹窗：应用内统一卡片风格。 */
    private void showSleepDialog() {
        new SettingsPanels(this, null).uShowSleepDialog();
    }

    private void chooseLyricFont() {
        LyricFontPicker.show(this, this::applyLyricFont);
    }

    /** Pushes the saved selection into both lyric surfaces and the chip that shows it. */
    private void applyLyricFont() {
        android.graphics.Typeface face = FontManager.lyricTypeface(this);
        if (lyricsView != null) lyricsView.setLyricTypeface(face);
        if (inlineLyrics != null) inlineLyrics.setLyricTypeface(face);
        if (fontLabel != null) {
            fontLabel.setText(FontManager.label(this));
            fontLabel.setTypeface(face);
        }
    }

    private void handleState(Intent state) {
        String title = state.getStringExtra(PlaybackService.EXTRA_TITLE);
        if (title != null && !title.trim().isEmpty()) {
            titleView.setText(title);
            String artist = value(state.getStringExtra(PlaybackService.EXTRA_ARTIST));
            renderArtist(artist);
            lyricsSongLabel.setText(artist.isEmpty() ? title : title + " · " + artist);
            // A new track fades its chrome in. Without this the cover, title and artist swapped
            // in one frame and the page looked like it had blinked.
            String trackKey = title + "|" + artist;
            boolean newTrack = !trackKey.equals(lastTrackKey);
            if (newTrack) {
                lastTrackKey = trackKey;
                crossfadeTrackChrome();
            }
            String coverUrl = value(state.getStringExtra(PlaybackService.EXTRA_COVER));
            if (!coverUrl.equals(lastCover)) {
                lastCover = coverUrl;
                ImageLoader.load(coverUrl, cover);
                // The cover no longer fades in visibly: it is an invisible decoder behind the
                // vinyl, so the fade belongs to the record.
                if (vinyl != null) vinyl.animate().alpha(1f).setDuration(300).start();
            }
            // The favourite heart must reflect the song that is playing, not the previous one.
            Song song = songFromState(state);
            if (song != null && (currentSong == null
                    || !equalMids(currentSong.mid, song.mid))) {
                currentSong = song;
                favorited = Favorites.isFavorite(this, song);
                renderFavorite(false);
            }
        }

        playing = state.getBooleanExtra(PlaybackService.EXTRA_PLAYING, false);
        if (vinyl != null) vinyl.setPlaying(playing && prepared);
        prepared = state.getBooleanExtra(PlaybackService.EXTRA_PREPARED, false);
        loading = state.getBooleanExtra(PlaybackService.EXTRA_LOADING, false);
        boolean preview = state.getBooleanExtra(PlaybackService.EXTRA_PREVIEW, false);
        boolean hasNext = state.getBooleanExtra(PlaybackService.EXTRA_HAS_NEXT, false);
        boolean hasPrev = state.getBooleanExtra(PlaybackService.EXTRA_HAS_PREV, false);
        int position = state.getIntExtra(PlaybackService.EXTRA_POSITION_MS, 0);
        durationMs = state.getIntExtra(PlaybackService.EXTRA_DURATION_MS, durationMs);
        String status = value(state.getStringExtra(PlaybackService.EXTRA_SOURCE_STATUS));
        if (resolvedSourceName.isEmpty()) {
            int dot = status.lastIndexOf('·');
            if (dot >= 0) {
                String tail = status.substring(dot + 1).trim();
                if (!tail.isEmpty() && !tail.endsWith("…")) resolvedSourceName = tail;
            }
        }
        String error = value(state.getStringExtra(PlaybackService.EXTRA_ERROR));
        // 「音源时长与歌词不匹配，仅供预览」已移除：始终按正常播放/正常歌词页处理。
        boolean mismatch = false;
        String mismatchSource = value(state.getStringExtra(PlaybackService.EXTRA_MISMATCH_SOURCE));
        int mismatchDelta = state.getIntExtra(PlaybackService.EXTRA_MISMATCH_DELTA_MS, 0);
        String fromService = value(state.getStringExtra(
                PlaybackService.EXTRA_RESOLVED_SOURCE_NAME));
        if (!fromService.isEmpty()) resolvedSourceName = fromService;
        sleepMode = state.getIntExtra(PlaybackService.EXTRA_SLEEP_MODE, 0);
        sleepRemainingMs = state.getLongExtra(PlaybackService.EXTRA_SLEEP_REMAINING_MS, 0L);
        playbackSpeed = state.getFloatExtra(PlaybackService.EXTRA_SPEED_VALUE, 1.0f);
        playMode = PlayMode.fromId(state.getIntExtra(PlaybackService.EXTRA_PLAY_MODE,
                playMode.id));
        renderPlayMode();
        queueIndex = state.getIntExtra(PlaybackService.EXTRA_QUEUE_POSITION, -1);
        if (state.hasExtra(PlaybackService.EXTRA_QUEUE_TITLES)) {
            queueTitles.clear();
            queueArtists.clear();
            ArrayList<String> titles = state.getStringArrayListExtra(
                    PlaybackService.EXTRA_QUEUE_TITLES);
            ArrayList<String> artists = state.getStringArrayListExtra(
                    PlaybackService.EXTRA_QUEUE_ARTISTS);
            if (titles != null) queueTitles.addAll(titles);
            if (artists != null) queueArtists.addAll(artists);
            refreshQueueDialog();
        }
        applyMismatchMode(mismatch, mismatchSource, mismatchDelta);
        String shownStatus = status;
        if (playbackSpeed != 1.0f) {
            shownStatus = shownStatus.isEmpty() ? playbackSpeed + "x"
                    : shownStatus + " · " + playbackSpeed + "x";
        }
        renderStatus(shownStatus, preview, loading, error);
        handleFailure(playing, prepared, loading, error);

        renderTransport(playing, prepared, loading, hasPrev, hasNext);

        boolean overlayOn = state.getBooleanExtra(PlaybackService.EXTRA_OVERLAY_ON, false);
        boolean overlayLocked = state.getBooleanExtra(PlaybackService.EXTRA_OVERLAY_LOCKED, false);
        overlayLabel.setText(overlayOn ? "桌面歌词 · 开" : "桌面歌词");
        overlayLabel.setTextColor(overlayOn
                ? ThemeColors.accent(this) : 0xCCFFFFFF);
        overlayButton.setAlpha(overlayOn ? 1f : 0.7f);
        overlayLockLabel.setVisibility(overlayOn ? View.VISIBLE : View.GONE);
        overlayLockLabel.setText(overlayLocked ? "已锁定" : "锁定");
        overlayLockLabel.setTextColor(overlayLocked
                ? ThemeColors.accent(this) : 0xCCFFFFFF);

        if (state.hasExtra(PlaybackService.EXTRA_LYRICS)) {
            String lrc = state.getStringExtra(PlaybackService.EXTRA_LYRICS);
            List<LrcLine> parsed = LrcParser.parse(lrc);
            lyricsView.setLyrics(parsed);
            if (pager != null && pager.getCurrentItem() == PAGE_ARCHIVE) bindArchiveNow();
            // Both views share the same parsed timeline, so the headline on the player page and
            // the full lyric screen can never disagree.
            inlineLyrics.setLyrics(parsed);
            // 外文歌词实时中文翻译：只补没有译文且非中文的行，结果写回同一份 LrcLine。
            final String transKey = currentSong != null
                    ? currentSong.mid + "|" + currentSong.title : "";
            LyricsTranslator.translateAsync(this, parsed, transKey, () -> {
                if (isFinishing() || isDestroyed()) return;
                lyricsView.refreshTranslations();
                inlineLyrics.refreshTranslations();
            });
        }
        lyricsView.setPosition(position);
        inlineLyrics.setPosition(position);
        if (musicArchiveView != null && pager != null && pager.getCurrentItem() == PAGE_ARCHIVE) {
            musicArchiveView.updatePosition(position);
        }

        if (!seeking) {
            if (durationMs > 0) {
                seekBar.setMax(durationMs);
                refreshSectionMarks();
                seekBar.setProgress(Math.min(position, durationMs));
                totalTime.setText(formatTime(durationMs));
            } else {
                seekBar.setProgress(0);
                totalTime.setText("--:--");
            }
            currentTime.setText(formatTime(position));
        }
    }

    /**
     * The status line doubles as the resolve-feedback surface: while a stream is being fetched
     * the user sees exactly that. Failures are handled by {@link #handleFailure}, which owns the
     * Toast so one error is never reported twice.
     */
    private void renderStatus(String status, boolean preview, boolean loading, String error) {
        if (!error.isEmpty()) {
            sourceStatus.setText(error);
            sourceStatus.setTextColor(getColor(R.color.danger));
            sourceStatus.setVisibility(View.VISIBLE);
        } else if (loading) {
            sourceStatus.setText("正在获取音源…");
            sourceStatus.setTextColor(0xCCFFFFFF);
            sourceStatus.setVisibility(View.VISIBLE);
        } else if (!status.isEmpty()) {
            sourceStatus.setText(status + (preview ? " · 试听" : ""));
            sourceStatus.setTextColor(0x99FFFFFF);
            sourceStatus.setVisibility(View.VISIBLE);
        } else {
            sourceStatus.setText("");
            sourceStatus.setVisibility(View.GONE);
        }
    }

    /**
     * Three-state centre control: a spinner replaces the disc icon while resolving, then play or
     * pause. The button stays tappable so a stuck-looking screen can always be re-tried.
     */
    private void renderTransport(boolean playing, boolean prepared, boolean loading,
                                 boolean hasPrev, boolean hasNext) {
        playLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
        playButton.setVisibility(loading ? View.INVISIBLE : View.VISIBLE);
        playButton.setImageResource(playing ? R.drawable.ic_pause_fill : R.drawable.ic_play_fill);
        playButton.setAlpha(prepared || loading ? 1f : 0.55f);
        prevButton.setAlpha(hasPrev ? 1f : 0.3f);
        nextButton.setAlpha(hasNext ? 1f : 0.3f);
    }

    /**
     * Single owner of failure feedback for this screen.
     *
     * <p>Plays a Toast and issues one automatic re-resolve through
     * {@link PlaybackLauncher#onPlaybackFailed}: the Kuwo link is minted per request, so asking
     * again is exactly what recovers from an expired signature. The retry budget is per song
     * inside the launcher, so a track that is genuinely unavailable reports once and stops.
     * The same error string is only handled once, even though the service re-broadcasts state.</p>
     */
    private void handleFailure(boolean playing, boolean prepared, boolean loading, String error) {
        if (!error.isEmpty()) {
            if (!error.equals(handledError) && !loading) {
                handledError = error;
                // The negative cache answered instead of the pool. An automatic retry would just
                // hit the same cached verdict again (and, after the launcher's budget, still fail),
                // so this one state is handled here: tell the user plainly and offer the explicit
                // "强制重试" override.
                if (error.contains("暂无可用音源")) {
                    PlaybackLauncher.onPlaybackStarted(currentSong);
                    toast(error);
                    showNoSourceRetry();
                    return;
                }
                PlaybackLauncher.onPlaybackFailed(this, activeQueue, queueIndex, error);
            }
            return;
        }
        // Any non-error state means the song made progress: the next failure is a new event.
        handledError = "";
        if (prepared || playing) PlaybackLauncher.onPlaybackStarted(currentSong);
    }

    private Song songFromState(Intent state) {        String mid = value(state.getStringExtra(PlaybackService.EXTRA_MID));
        String id = value(state.getStringExtra(PlaybackService.EXTRA_SONG_ID));
        String title = value(state.getStringExtra(PlaybackService.EXTRA_TITLE));
        if (mid.isEmpty() && id.isEmpty() && title.isEmpty()) return null;
        return new Song(id, mid, title,
                value(state.getStringExtra(PlaybackService.EXTRA_ARTIST)),
                value(state.getStringExtra(PlaybackService.EXTRA_ALBUM)),
                value(state.getStringExtra(PlaybackService.EXTRA_COVER)),
                value(state.getStringExtra(PlaybackService.EXTRA_PAY)),
                state.getIntExtra(PlaybackService.EXTRA_DURATION_SEC, 0));
    }

    private static boolean equalMids(String a, String b) {
        return (a == null ? "" : a).equals(b == null ? "" : b);
    }

    /** Re-reads the 个性化 settings so a return from that screen applies immediately. */
    private void applyAppearance() {
        if (vinyl != null) vinyl.setSpinEnabled(Appearance.vinylSpin(this));
        if (cover != null) cover.setCornerRadiusDp(Appearance.artCorner(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Appearance may have changed while 个性化 was on top; re-apply without recreating.
        applyAppearance();
        adoptQueueFromIntent(getIntent());
        if (pendingOverlayPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && Settings.canDrawOverlays(this)) {
            pendingOverlayPermission = false;
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_SHOW_OVERLAY);
        }
        if (PlaybackService.serviceRunning) {
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_SYNC);
        }
    }

    /**
     * Remembers the queue this screen was opened with. {@link PlaybackLauncher} attaches it to
     * every ACTION_PLAY intent, and the player is launched {@code SINGLE_TOP}, so the queue is
     * re-read here rather than once in {@code onCreate}.
     */
    private void adoptQueueFromIntent(Intent intent) {
        if (intent == null) return;
        String raw = intent.getStringExtra(PlaybackService.EXTRA_QUEUE_JSON);
        if (raw == null || raw.trim().isEmpty()) return;
        List<Song> decoded = Song.decodeList(raw);
        if (decoded.isEmpty()) return;
        activeQueue = new ArrayList<>(decoded);
        int index = intent.getIntExtra(PlaybackService.EXTRA_QUEUE_INDEX, -1);
        if (index >= 0) queueIndex = index;
    }

    @Override
    protected void onDestroy() {
        if (queueDialog != null && queueDialog.isShowing()) queueDialog.dismiss();
        if (backgroundExecutor != null) backgroundExecutor.shutdownNow();
        if (receiverRegistered) {
            try {
                unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }

    private String formatTime(int ms) {
        int total = Math.max(0, ms) / 1000;
        int seconds = total % 60;
        int minutes = (total / 60) % 60;
        int hours = total / 3600;
        if (hours > 0) return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    private String value(String text) {
        return text == null ? "" : text.trim();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ---------------------------------------------------------------------------------
    // Motion
    // ---------------------------------------------------------------------------------

    /** Press feedback: dip to 96%, then spring back a hair past 100%. */
    private void bounce(View view) {
        view.animate().cancel();
        view.animate().scaleX(0.96f).scaleY(0.96f)
                .setDuration(90L)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> view.animate()
                        .scaleX(1f).scaleY(1f)
                        .setDuration(240L)
                        .setInterpolator(new OvershootInterpolator(1.8f))
                        .start())
                .start();
    }

    /**
     * Entry transform: the page settles from 96% with a short rise while the artwork zooms the last
     * few percent. The default activity slide read as "another screen"; this reads as the same song
     * growing into place.
     */
    private void playEntranceAnimation() {
        View page = playerPage;
        if (page == null) return;
        page.setAlpha(0f);
        page.setScaleX(0.96f);
        page.setScaleY(0.96f);
        page.setTranslationY(dp(14));
        page.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(340L)
                .setInterpolator(new DecelerateInterpolator(1.8f))
                .start();

        // The vinyl is the visible artwork; the cover underneath stays fully transparent.
        View artwork = vinyl != null ? vinyl : cover;
        artwork.setAlpha(0f);
        artwork.setScaleX(0.86f);
        artwork.setScaleY(0.86f);
        artwork.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(400L)
                .setInterpolator(new DecelerateInterpolator(1.4f))
                .start();
    }

    /** New song: artwork and text fade in instead of blinking to different pixels. */
    private void crossfadeTrackChrome() {
        fadeChromeIn(vinyl != null ? vinyl : cover, 0.94f, 0);
        fadeChromeIn(titleView, 1f, dp(6));
        fadeChromeIn(artistView, 1f, dp(6));
    }

    private void fadeChromeIn(View view, float fromScale, int risePx) {
        if (view == null) return;
        view.animate().cancel();
        view.setAlpha(0f);
        view.setScaleX(fromScale);
        view.setScaleY(fromScale);
        view.setTranslationY(risePx);
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(300L)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    /** Two-page pager; the pages are plain views, so there is no Fragment to manage. */
    private final class PagerAdapter extends RecyclerView.Adapter<PagerAdapter.Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = viewType == PAGE_PLAYER ? playerPage
                    : (viewType == PAGE_LYRICS ? lyricsPage : archivePage);
            // Detach from any previous parent before the pager adopts it.
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            // Content is pushed by the broadcast handler, so binding is a no-op.
        }

        @Override
        public int getItemCount() {
            return 3;
        }

        @Override
        public int getItemViewType(int position) {
            return position;
        }

        final class Holder extends RecyclerView.ViewHolder {
            Holder(View itemView) {
                super(itemView);
            }
        }
    }
    /** 歌词海报第一步：弹出歌词列表让用户挑一句（自动带前后各一句衬托）。 */
    private void showLyricPosterPicker() {
        if (isFinishing() || isDestroyed()) return;
        final java.util.List<LrcLine> all = new java.util.ArrayList<>();
        if (lyricsView != null && lyricsView.getLines() != null) {
            for (LrcLine line : lyricsView.getLines()) {
                if (line != null && line.text != null && !line.text.trim().isEmpty()) all.add(line);
            }
        }
        if (all.isEmpty()) {
            toast("歌词还没加载出来，稍等片刻再试");
            return;
        }
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(18);
        root.setPadding(pad, dp(18), pad, dp(8));

        TextView title = new TextView(this);
        title.setText("选一句歌词做海报");
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(17);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("轻点一句生成卡片（自动带前后各一句衬托）");
        sub.setTextColor(getColor(R.color.text_muted));
        sub.setTextSize(12);
        sub.setPadding(0, dp(4), 0, dp(10));
        root.addView(sub);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < all.size(); i++) {
            final int idxLine = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundResource(R.drawable.bg_card_ripple);
            row.setPadding(dp(12), dp(11), dp(12), dp(11));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(4);
            row.setLayoutParams(rlp);

            TextView text = new TextView(this);
            text.setText(all.get(i).text.trim());
            text.setTextColor(getColor(R.color.text_primary));
            text.setTextSize(14);
            row.addView(text);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                String prev = idxLine > 0 ? all.get(idxLine - 1).text : "";
                String next = idxLine + 1 < all.size() ? all.get(idxLine + 1).text : "";
                generateAndPreviewPoster(prev, all.get(idxLine).text.trim(), next);
            });
            listBox.addView(row);
        }
        scroll.addView(listBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        root.addView(scroll, slp);

        TextView close = new TextView(this);
        close.setText("取消");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(getColor(R.color.text_secondary));
        close.setTextSize(14);
        close.setPadding(0, dp(13), 0, dp(13));
        close.setOnClickListener(v -> dialog.dismiss());
        root.addView(close);

        dialog.setContentView(root);
        dialog.show();
        android.view.Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0.6f;
            w.setAttributes(lp);
        }
    }

    private void generateAndPreviewPoster(final String prev, final String focus, final String next) {
        if (currentSong == null) {
            toast("当前没有正在播放的歌曲");
            return;
        }
        final String title = currentSong.title, artist = currentSong.artist, coverUrl = currentSong.cover;
        toast("正在绘制歌词海报…");
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            android.graphics.Bitmap cover = ImageLoader.bitmapSync(coverUrl);
            final android.graphics.Bitmap poster = LyricPoster.render(this, title, artist, cover, prev, focus, next);
            java.io.File png = null;
            try {
                png = LyricPoster.writeToSharedDir(this, poster);
            } catch (Exception e) {
                DiagLog.log("poster", "海报写盘失败: " + e.getMessage());
            }
            final java.io.File finalPng = png;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                showPosterPreview(poster, finalPng);
            });
        }, "lyric-poster-render").start();
    }

    private void showPosterPreview(android.graphics.Bitmap poster, final java.io.File png) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(16);
        root.setPadding(pad, dp(14), pad, dp(12));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("歌词海报预览");
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(16);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(tlp);
        head.addView(title);
        TextView closeBtn = new TextView(this);
        closeBtn.setText("关闭");
        closeBtn.setTextColor(getColor(R.color.text_secondary));
        closeBtn.setTextSize(13);
        closeBtn.setPadding(dp(12), dp(4), dp(4), dp(4));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        head.addView(closeBtn);
        root.addView(head);

        android.widget.ImageView image = new android.widget.ImageView(this);
        image.setImageBitmap(poster);
        image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(0x22000000);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (getResources().getDisplayMetrics().heightPixels * 0.62f));
        ilp.topMargin = dp(10);
        ilp.bottomMargin = dp(12);
        root.addView(image, ilp);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView save = new TextView(this);
        save.setText("保存到相册");
        save.setGravity(Gravity.CENTER);
        save.setTextSize(14);
        save.setTextColor(getColor(R.color.text_primary));
        save.setBackgroundResource(R.drawable.bg_button_ghost);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        slp.rightMargin = dp(10);
        save.setLayoutParams(slp);
        save.setOnClickListener(v -> {
            if (png != null) LyricPoster.saveToGallery(this, png);
            else toast("海报文件生成失败，请重试");
        });
        btns.addView(save);

        TextView share = new TextView(this);
        share.setText("分享海报");
        share.setGravity(Gravity.CENTER);
        share.setTextSize(14);
        share.setTextColor(android.graphics.Color.WHITE);
        share.setBackgroundResource(R.drawable.bg_button_primary);
        share.setLayoutParams(new LinearLayout.LayoutParams(0, dp(46), 1f));
        share.setOnClickListener(v -> {
            if (png != null) LyricPoster.share(this, png);
            else toast("海报文件生成失败，请重试");
        });
        btns.addView(share);
        root.addView(btns);

        dialog.setContentView(root);
        dialog.show();
        android.view.Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0.65f;
            w.setAttributes(lp);
        }
    }

}
