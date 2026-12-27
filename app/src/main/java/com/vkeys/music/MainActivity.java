package com.vkeys.music;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Home screen.
 *
 * <p>Layout hierarchy: a fixed top bar (search pill + settings), a horizontal category tab rail,
 * a scrolling {@link HomeFeedAdapter} feed, a floating mini player, and a fixed bottom
 * navigation bar. The feed and the mini player are constrained above the navigation so nothing
 * is ever hidden behind it.</p>
 */
public class MainActivity extends Activity {
    private static final String TAG = "VKeysHome";
    private static final int REQ_NOTIFICATION = 402;

    /** {@code mm:ss} for the resume confirmation. */
    private static String formatClock(int ms) {
        int total = Math.max(0, ms) / 1000;
        return String.format(java.util.Locale.ROOT, "%d:%02d", total / 60, total % 60);
    }

    /** Top tab rail: six content sections. */
    private static final String[] TABS = {
            "推荐", "排行榜", "我的歌单", "热门歌手", "分类曲风", "AI 推荐"};
    private static final int TAB_RECOMMEND = 0;
    private static final int TAB_CHARTS = 1;
    private static final int TAB_SCENES = 2;
    private static final int TAB_ARTISTS = 3;
    private static final int TAB_GENRES = 4;
    private static final int TAB_AI = 5;

    /**
     * Fixed first tile of 我的歌单: it has no stored id, its tracks are read live from
     * {@link Favorites} every time the tab is rendered.
     */
    private static final String LIKED_KEY = "liked";
    /** Pseudo playlist id of the 最近播放 tile; opens {@link RecentActivity}. */
    private static final String RECENT_KEY = "__recent__";
    /** Legacy saved-playlist ids entered the store as {@code qq_<dissid>}; no longer shown. */
    private static final String LEGACY_IMPORT_PREFIX = "qq_";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService ioExecutor;
    private PlaylistStore playlistStore;
    private SourceRepository sourceRepository;

    // 极光背景
    private AuroraView homeAurora;

    // Tab rail
    private LinearLayout tabContainer;
    private int selectedTab = TAB_RECOMMEND;

    // Feed
    private RecyclerView homeFeed;
    private HomeFeedAdapter feedAdapter;
    /** Grid data per tab, filled lazily and cached so a tab switch is instant. */
    private final List<HomeFeedAdapter.Tile> myPlaylistTiles = new ArrayList<>();
    private final List<HomeFeedAdapter.Tile> artistTiles = new ArrayList<>();
    private final List<HomeFeedAdapter.Tile> genreTiles = new ArrayList<>();
    private boolean artistsRequested = false;
    private boolean aiCardWarm = false;
    /** 首页 AI 标签页正在后台补全曲库信息，避免每次 buildFeed 重复启动。 */
    private boolean aiCompleting = false;

    // Mini player
    private TextView miniTitle;
    private TextView miniArtist;
    private ImageButton miniPlay;
    private ImageButton miniFavorite;
    private ImageButton miniQueue;
    private CoverImageView miniCover;
    private View miniPlayingDot;
    private Song currentSong;

    // Bottom nav
    private LinearLayout navHome;
    private LinearLayout navDiscover;
    private LinearLayout navRecent;
    private LinearLayout navMine;
    /** Floating 新建歌单 pill, only shown on the 我的歌单 tab. */
    private View createPlaylistButton;

    private List<Song> chartSongs = new ArrayList<>();
    /** Queue the last play() call used, so a failed resolution can be retried from here too. */
    private List<Song> lastQueue = new ArrayList<>();
    private int lastQueueIndex = -1;

    /** Remembers the queue before handing it to the service (retry needs it later). */
    private void play(List<Song> queue, int index) {
        lastQueue = new ArrayList<>(queue);
        lastQueueIndex = index;
        // Names-only entries (AI picks, charts without a mid) are completed first; entries that
        // already carry one start immediately and warm the rest of the queue in the background.
        ResolvingPlayback.playResilient(this, queue, index);
    }

    private boolean receiverRegistered = false;
    private boolean hasSong = false;
    private boolean playing = false;
    private boolean prepared = false;
    private boolean loading = false;
    private boolean hasNext = false;
    private boolean favorited = false;
    private String lastCover = "";
    private String lastError = "";

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (ACTION_AI_RECOMMENDATION_READY.equals(intent.getAction())) {
                if (homeFeed != null) buildFeed();
                // 新的 AI 列表落地后立即后台补全曲库信息（不要求用户先打开 AI 标签页）。
                ensureAiCompletion();
                return;
            }
            updatePlaybackUi(intent);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!PrivacyPolicy.isAgreed(this)) {
            startActivity(new Intent(this, SplashActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_main);
        ioExecutor = Executors.newFixedThreadPool(2);
        playlistStore = new PlaylistStore(this);
        sourceRepository = new SourceRepository(this);
        bindViews();
        buildTabs();
        buildFeed();
        wireActions();
        wireBottomNav();
        registerStateReceiver();
        requestNotificationPermission();
        // Warm the loopback stream proxy and the Bilibili fingerprint in the background.
        new Thread(() -> {
            LocalStreamProxy.get().start();
            BiliCookieStore.cookieHeader(this);
        }, "vkeys-warmup").start();
        loadChart();
        // 当天还没做过 AI 推荐且已登录时，后台静默自动跑一次；失败不标记，下次冷启动再试。
        AiAutoPusher.maybePush(this);
        // 一进首页就在后台把缓存里的 AI 推荐补全好（歌名 → 曲库 mid/封面/时长），
        // 这样用户滑到「AI 推荐」页时直接就是对应好的歌，不用当场等待或点开才补。
        ensureAiCompletion();
        // 每次冷启动都静默检查应用更新：线上有更新才弹确认卡片，失败不打扰。
        Updater.maybeAutoCheck(this);
    }

    /**
     * Cold-start resume.
     *
     * <p>Runs after the UI exists so the Toast has somewhere to land. The service restores the
     * saved queue and offset by itself; this only asks it to start playing when nothing is live.
     * {@code PlaybackService.serviceRunning} is the "warm" flag: when it is set the service is
     * already attached (an activity recreation, a shortcut), and resuming again would restart the
     * song the user is listening to.</p>
     */
    @Override
    protected void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        // A configuration change is not a cold start: the reminder must not pop on rotation.
        if (savedInstanceState != null) return;
        maybeShowSupportReminder();
        maybeAutoResume();
        // 官方群公告：从未弹过或距上次超过 3 天，冷启动后弹一次。
        mainHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed()) OfficialGroup.maybeShowOnLaunch(this);
        }, 700L);
    }

    /**
     * Starts the previous session when nothing is live.
     *
     * <p>Split out of {@code onPostCreate} so the weekly reminder can run regardless of whether
     * there is a queue to resume; the old single method returned early on an empty queue, which
     * would have silently skipped the reminder on a first-ever launch.</p>
     */
    private void maybeAutoResume() {
        if (PlaybackService.serviceRunning) {
            Log.i(TAG, "service already running, no auto-resume");
            return;
        }
        java.util.List<Song> saved = Song.decodeList(
                getSharedPreferences("playback_queue", MODE_PRIVATE)
                        .getString("queue_json", ""));
        if (saved.isEmpty()) return;
        miniTitle.setText("正在续播上次内容…");
        miniArtist.setText("");
        PlaybackLauncher.sendAction(this, PlaybackService.ACTION_RESUME_LAST);
    }

    /**
     * Weekly "support the developer" reminder.
     *
     * <p>Shown at most once every seven days, and only when the user has not opted out in
     * settings. The timestamp is written when the dialog is <b>dismissed by any means</b>
     * (button, back, outside tap), so a stray back press cannot make it reappear on the next
     * launch: that would be worse than no reminder at all.</p>
     */
    private void maybeShowSupportReminder() {
        if (!AboutSupportActivity.isReminderDue(this)) return;
        if (!getSharedPreferences("support", MODE_PRIVATE)
                .getBoolean("reminder_enabled", true)) {
            return;
        }
        android.app.Dialog dialog = AppDialog.confirm(this, "支持开发者",
                "独立开发不易，维护音源和修复 Bug 需要耗费大量精力，"
                        + "如果可以，欢迎赞赏支持，让这个 App 活得更久一点～",
                "去赞赏", () -> startActivity(new Intent(this, AboutSupportActivity.class)));
        // One listener for every exit path, so "last shown" records the dismissal rather than
        // only one particular button.
        if (dialog != null) dialog.setOnDismissListener(d -> AboutSupportActivity.markReminderShown(this));
    }

    // ---------------------------------------------------------------------------------
    // Views
    // ---------------------------------------------------------------------------------

    private void bindViews() {
        tabContainer = findViewById(R.id.tabContainer);
        homeFeed = findViewById(R.id.homeFeed);
        miniTitle = findViewById(R.id.miniTitle);
        miniArtist = findViewById(R.id.miniArtist);
        miniPlay = findViewById(R.id.miniPlay);
        miniFavorite = findViewById(R.id.miniFavorite);
        miniQueue = findViewById(R.id.miniQueue);
        miniCover = findViewById(R.id.miniCover);
        miniPlayingDot = findViewById(R.id.miniPlayingDot);
        navHome = findViewById(R.id.navHome);
        navDiscover = findViewById(R.id.navDiscover);
        navRecent = findViewById(R.id.navRecent);
        navMine = findViewById(R.id.navMine);
        createPlaylistButton = findViewById(R.id.createPlaylistButton);
        homeAurora = findViewById(R.id.homeAurora);
        if (homeAurora != null) homeAurora.setAccent(ThemeColors.accent(this));
    }

    /** 分类 Tab：选中项是一枚极光蓝玻璃胶囊（字号不变避免跳动），未选中是安静的文字。 */
    private void buildTabs() {
        tabContainer.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            TextView tab = new TextView(this);
            tab.setText(TABS[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setIncludeFontPadding(false);
            tab.setLetterSpacing(0.01f);
            tab.setPadding(dp(14), dp(8), dp(14), dp(8));
            tab.setOnClickListener(v -> selectTab(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            tabContainer.addView(tab, lp);
        }
        selectTab(0);
    }

    private void selectTab(int index) {
        selectedTab = index;
        for (int i = 0; i < tabContainer.getChildCount(); i++) {
            View child = tabContainer.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView tab = (TextView) child;
            boolean active = i == index;
            // Keep the selected tab centred in the rail so it never sits half off-screen.
            if (active) tabContainer.post(() -> centreTab(tab));
            tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tab.setTypeface(Typeface.create("sans-serif", active
                    ? Typeface.BOLD : Typeface.NORMAL));
            tab.setBackgroundResource(active ? R.drawable.bg_tab_active : 0);
            if (active) {
                tab.setTextColor(getColor(R.color.text_primary));
                tab.setAlpha(0.55f);
                tab.animate().alpha(1f).setDuration(220L).start();
            } else {
                tab.animate().cancel();
                tab.setAlpha(1f);
                tab.setTextColor(getColor(R.color.text_muted));
            }
        }
        ensureTabData(index);
        // The create-playlist pill belongs to 我的歌单 only; every other tab stays uncluttered.
        if (createPlaylistButton != null) {
            createPlaylistButton.setVisibility(index == TAB_SCENES ? View.VISIBLE : View.GONE);
        }
        if (homeFeed != null) {
            buildFeed();
        }
    }

    /** Scrolls the tab rail so the selected tab is roughly centred. */
    private void centreTab(View tab) {
        View parent = (View) tabContainer.getParent();
        if (!(parent instanceof android.widget.HorizontalScrollView)) return;
        android.widget.HorizontalScrollView scroll =
                (android.widget.HorizontalScrollView) parent;
        int target = tab.getLeft() - (scroll.getWidth() - tab.getWidth()) / 2;
        scroll.smoothScrollTo(Math.max(0, target), 0);
    }

    /**
     * Loads the data a tab needs the first time it is opened.
     *
     * <p>Lazy on purpose: fetching every tab's content at startup would triple the network work
     * for sections the user may never open.</p>
     */
    private void ensureTabData(int index) {
        // 我的歌单 / 最近曲目 are read straight from local storage when the feed is built, so
        // there is nothing to prefetch for them.
        if (index == TAB_ARTISTS && !artistsRequested) {
            artistsRequested = true;
            // Curated artists with distinct real portraits. The photograph ships inside the APK
            // (portraitRes), so the grid paints immediately and an offline launch still shows
            // faces; artist.cover is the remote fallback if the packaged image is missing.
            for (Curated.Artist artist : Curated.artists()) {
                artistTiles.add(new HomeFeedAdapter.Tile(artist.name, "热门歌曲", artist.cover,
                        artist.portraitRes, artist.name, HomeFeedAdapter.Tile.KIND_ARTIST,
                        ArtworkPlaceholder.GLYPH_MIC));
            }
        }
        if (index == TAB_GENRES) {
            ensureGenreTiles();
        }
    }

    private void ensureGenreTiles() {
        if (!genreTiles.isEmpty()) return;
        // Each genre owns a hue; the tile key (search keyword) is genre[1].
        for (String[] genre : DiscoverApi.GENRES) {
            genreTiles.add(new HomeFeedAdapter.Tile(genre[0], "", "",
                    Photos.genreRes(genre[0]), genre[1],
                    HomeFeedAdapter.Tile.KIND_GENRE,
                    ArtworkPlaceholder.glyphForGenre(genre[1])));
        }
    }

    /**
     * Rebuilds the 我的歌单 grid from local storage: the fixed "我喜欢的音乐" entry (red-heart
     * favourites) followed by every playlist the user created on this device, newest first.
     *
     * <p>Purely local: no playlist API is called here. The list is rebuilt on every tab switch and
     * on {@code onResume} so a playlist created or deleted elsewhere shows up immediately.</p>
     */
    private void rebuildPlaylistTiles() {
        myPlaylistTiles.clear();
        int liked = Favorites.list(this).size();
        List<Favorites.Entry> likedEntries = Favorites.list(this);
        myPlaylistTiles.add(new HomeFeedAdapter.Tile("我喜欢的音乐",
                liked == 0 ? "还没有收藏" : liked + " 首 · 红心收藏",
                likedCover(), Photos.fixedRes("liked"), LIKED_KEY,
                HomeFeedAdapter.Tile.KIND_PLAYLIST,
                ArtworkPlaceholder.GLYPH_HEART));
        for (Playlist playlist : playlistStore.getAll()) {
            // Imported playlists are listed exactly like hand-made ones: once imported their
            // tracks live on this device. Skipping "qq_" ids here was the second half of the
            // "import succeeded but nothing appeared" bug.
            myPlaylistTiles.add(new HomeFeedAdapter.Tile(playlist.name,
                    playlist.songs.size() == 0 ? "空歌单" : playlist.songs.size() + " 首",
                    playlistCover(playlist), playlist.id,
                    HomeFeedAdapter.Tile.KIND_PLAYLIST, ArtworkPlaceholder.GLYPH_NOTE));
        }
        // 最近播放 is the fourth local collection: it mirrors the 最近播放 page one-to-one, so
        // the two never disagree about what was played last.
        List<Song> recent = recentSongs();
        if (!recent.isEmpty()) {
            String cover = "";
            for (Song song : recent) {
                if (!song.cover.isEmpty()) {
                    cover = song.cover;
                    break;
                }
            }
            myPlaylistTiles.add(new HomeFeedAdapter.Tile("最近播放",
                    recent.size() + " 首 · 本机记录", cover, Photos.fixedRes("recent"), RECENT_KEY,
                    HomeFeedAdapter.Tile.KIND_RECENT, ArtworkPlaceholder.GLYPH_CLOCK));
        }
    }

    /** Cover of the most recently favourited song, used as the 我喜欢的音乐 artwork. */
    private String likedCover() {
        List<Favorites.Entry> entries = Favorites.list(this);
        return entries.isEmpty() ? "" : entries.get(0).cover;
    }

    /** A local playlist shows its first track's artwork, or nothing when it is still empty. */
    private String playlistCover(Playlist playlist) {
        for (Song song : playlist.songs) {
            if (!song.cover.isEmpty()) return song.cover;
        }
        return playlist.cover;
    }

    /** Tracks shown by the 我的歌单 detail page: favourites, or a stored playlist's own songs. */
    private List<Song> songsOfPlaylist(String playlistId) {
        List<Song> songs = new ArrayList<>();
        if (LIKED_KEY.equals(playlistId)) {
            for (Favorites.Entry entry : Favorites.list(this)) {
                songs.add(new Song("", entry.mid, entry.title, entry.artist, "", entry.cover, "",
                        entry.durationSec));
            }
            return songs;
        }
        Playlist playlist = playlistStore.find(playlistId);
        if (playlist != null) songs.addAll(playlist.songs);
        return songs;
    }

    private boolean isLikedPlaylist(String playlistId) {
        return LIKED_KEY.equals(playlistId);
    }

    private void buildFeed() {
        if (homeFeed == null) return;
        if (feedAdapter == null) {
            homeFeed.setLayoutManager(new LinearLayoutManager(this));
            feedAdapter = new HomeFeedAdapter(new FeedListener());
            homeFeed.setAdapter(feedAdapter);
            homeFeed.setItemAnimator(null);
            homeFeed.setHasFixedSize(false);
        }
        feedAdapter.submit(buildFeedItems());
    }

    /**
     * Assembles the feed for the selected tab.
     *
     * <p>Every tab is built from the same four row types (banner rail, section header, song row,
     * two-column grid), so switching tabs is a data swap rather than a different layout file.</p>
     */
    private List<HomeFeedAdapter.Item> buildFeedItems() {
        List<HomeFeedAdapter.Item> items = new ArrayList<>();
        List<HomeFeedAdapter.Banner> banners = new ArrayList<>();

        switch (selectedTab) {
            case TAB_CHARTS: {
                // 排行榜: the three headline boards, each one a real card with its own cover.
                // No "完整榜单见上方卡片" filler and no loading placeholder rows: the list simply
                // appears when the chart arrives.
                banners.add(chartBanner("热歌榜", "大家都在听", chartSongs,
                        ArtworkPlaceholder.GLYPH_ROCK, "热歌榜"));
                banners.add(chartBanner("新歌榜", "新歌抢先听", newSongs(), 
                        ArtworkPlaceholder.GLYPH_SPARKLE, "新歌榜"));
                banners.add(chartBanner("飙升榜", "上升最快", surgingSongs(),
                        ArtworkPlaceholder.GLYPH_FAST, "飙升榜"));
                items.add(HomeFeedAdapter.Item.banners(banners));
                if (!chartSongs.isEmpty()) {
                    int rank = 1;
                    List<Song> top = new ArrayList<>();
                    for (Song song : chartSongs) {
                        top.add(song);
                        if (++rank > 30) break;
                    }
                    items.add(HomeFeedAdapter.Item.section("今日热歌", ""));
                    for (Song song : top) {
                        items.add(HomeFeedAdapter.Item.song(song, ""));
                    }
                }
                return items;
            }
            case TAB_SCENES: {
                // 我的歌单: a fixed "我喜欢的音乐" entry plus locally created playlists, in a
                // two-column grid. Nothing here touches the network.
                rebuildPlaylistTiles();
                items.add(HomeFeedAdapter.Item.section("我的歌单", ""));
                items.add(HomeFeedAdapter.Item.grid(myPlaylistTiles));
                return items;
            }
            case TAB_ARTISTS: {
                // 热门歌手: 66 artist portraits, then the 30 genre tiles below to fill the page.
                items.add(HomeFeedAdapter.Item.section("热门歌手", ""));
                if (!artistTiles.isEmpty()) {
                    items.add(HomeFeedAdapter.Item.grid(artistTiles));
                }
                ensureGenreTiles();
                items.add(HomeFeedAdapter.Item.section("歌曲风格 · 按曲风听歌", ""));
                if (!genreTiles.isEmpty()) {
                    items.add(HomeFeedAdapter.Item.grid(genreTiles));
                }
                return items;
            }
            case TAB_GENRES: {
                // 分类曲风: one tinted glyph tile per genre, tap searches that genre.
                items.add(HomeFeedAdapter.Item.section("按曲风听歌", ""));
                items.add(HomeFeedAdapter.Item.grid(genreTiles));
                return items;
            }
            case TAB_AI: {
                ensureAiPreview();
                ensureAiCompletion();
                return buildAiItems();
            }
            case TAB_RECOMMEND:
            default: {
                // 推荐: what the user was just listening to, then the daily mix. The AI entry card
                // is no longer duplicated here — the right-most 「AI 推荐」tab is the only entry.
                List<Song> recent = recentSongs();
                if (!recent.isEmpty()) {
                    items.add(HomeFeedAdapter.Item.section("最近播放", "全部"));
                    int shown = 0;
                    for (Song song : recent) {
                        items.add(HomeFeedAdapter.Item.song(song, ""));
                        if (++shown >= 12) break;
                    }
                }
                List<Song> daily = dailySongs();
                if (!daily.isEmpty()) {
                    banners.add(new HomeFeedAdapter.Banner("每日 30 首", daily.size() + " 首 · 按今天的热度",
                            daily.get(0).cover, daily, 0xFF23262C, "", "",
                            ArtworkPlaceholder.GLYPH_PLAY));
                    items.add(HomeFeedAdapter.Item.section("为你准备", ""));
                    items.add(HomeFeedAdapter.Item.banners(banners));
                }
                return items;
            }
        }
    }

    /**
     * A chart card. The chart's own headline photograph is preferred over the first track's album
     * art: a chart is a curated list, and three boards borrowing one random album cover was what
     * made the row look unfinished. Falls back to the album art only when no photo is available.
     */
    private HomeFeedAdapter.Banner chartBanner(String title, String subtitle, List<Song> songs,
                                               int glyph, String seed) {
        int res = chartPhotoRes(seed);
        if (res != 0) {
            // A bundled photo is instant and offline-safe; the banner carries its resource id.
            return new HomeFeedAdapter.Banner(title, subtitle, "", res, songs,
                    ArtworkPlaceholder.colorFromText(seed), "", "", glyph);
        }
        String photo = chartPhoto(seed);
        if (!photo.isEmpty()) {
            // The banner's own cover slot carries the photo, so no drawn fallback is needed.
            return new HomeFeedAdapter.Banner(title, subtitle, photo, songs,
                    ArtworkPlaceholder.colorFromText(seed), "", "", glyph);
        }
        String cover = "";
        for (Song song : songs) {
            if (!song.cover.isEmpty()) {
                cover = song.cover;
                break;
            }
        }
        return new HomeFeedAdapter.Banner(title, subtitle, cover, songs,
                ArtworkPlaceholder.colorFromText(seed), "", "", glyph);
    }

    /** Bundled headline photograph for a chart board. */
    private static int chartPhotoRes(String seed) {
        if (seed == null) return 0;
        switch (seed) {
            case "热歌榜":
                return Photos.fixedRes("chart_hot");
            case "新歌榜":
                return Photos.fixedRes("chart_new");
            case "飙升榜":
                return Photos.fixedRes("chart_rise");
            default:
                return 0;
        }
    }

    /** Headline photograph for a chart board, keyed by the board's name. */
    private static String chartPhoto(String seed) {
        if (seed == null) return "";
        switch (seed) {
            case "热歌榜":
                return Photos.CHART_HOT;
            case "新歌榜":
                return Photos.CHART_NEW;
            case "飙升榜":
                return Photos.CHART_RISE;
            default:
                return "";
        }
    }

    /** The 40 newest chart entries, reversed so the freshest sits first. */
    private List<Song> newSongs() {
        List<Song> out = new ArrayList<>(chartSongs);
        java.util.Collections.reverse(out);
        return out;
    }

    /** A stable shuffle of the chart: "飙升" needs a different order every launch. */
    private List<Song> surgingSongs() {
        List<Song> out = new ArrayList<>(chartSongs);
        java.util.Collections.shuffle(out, new java.util.Random(System.currentTimeMillis() / 86400000L));
        return out;
    }

    /** Recently played, newest first, from local storage only. */
    private List<Song> recentSongs() {
        List<Song> out = new ArrayList<>();
        for (RecentStore.Entry entry : RecentStore.list(this)) {
            out.add(entry.asSong());
            if (out.size() >= 40) break;
        }
        return out;
    }

    private HomeFeedAdapter.AiCard aiCard() {
        // The card is honest about the two states that matter: a list exists, or it does not.
        boolean loggedIn = DoubaoBackground.get().hasSession();
        AiRecommender.Result cached = AiRecommender.cached(this);
        String subtitle;
        String meta;
        if (cached != null && !cached.songs.isEmpty()) {
            subtitle = "已生成 " + cached.songs.size() + " 首 · "
                    + cached.songs.get(0).title + " 等";
            meta = "AI 助手";
        } else if (!loggedIn) {
            subtitle = "先在设置里登录一次 AI 助手，之后一键出歌";
            meta = "未登录";
        } else {
            subtitle = "点一下，AI 助手按你的口味挑 20 首";
            meta = "已登录";
        }
        return new HomeFeedAdapter.AiCard("AI 专属推荐", subtitle, meta, loggedIn);
    }

    /** The AI tab: the same entry card followed by the current recommendation list. */
    private List<HomeFeedAdapter.Item> buildAiItems() {
        List<HomeFeedAdapter.Item> items = new ArrayList<>();
        items.add(HomeFeedAdapter.Item.aiCard(aiCard()));
        AiRecommender.Result cached = AiRecommender.cached(this);
        if (cached != null && !cached.songs.isEmpty()) {
            int index = 1;
            for (Song song : cached.songs) {
                items.add(HomeFeedAdapter.Item.song(song, "AI " + index++));
            }
        }
        return items;
    }

    /**
     * Once per process, fills the AI tab with a list so it is never an empty card: a cached list
     * is used as-is, otherwise the recommender runs (it falls back to the classic list without a
     * key, so this never leaves the tab blank).
     */
    private void ensureAiPreview() {
        if (aiCardWarm) return;
        aiCardWarm = true;
        if (AiRecommender.cached(this) != null && !AiRecommender.isStale(this)) return;
        ioExecutor.execute(() -> {
            final AiRecommender.Result result = AiRecommender.recommend(this);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (selectedTab == TAB_AI || selectedTab == TAB_RECOMMEND) buildFeed();
            });
        });
    }

    /**
     * 首页「AI 推荐」标签页：只要缓存里有缺 mid 的歌，就在后台自动搜索曲库补全（歌名→歌曲身份/封面/时长），
     * 补完写回 {@link AiLibraryStore} 并广播刷新列表。之前只有进 AI 页面才会补全，首页看到的永远是一堆
     * 没封面的纯文字歌名，点击时也容易对不上曲库。
     */
    private void ensureAiCompletion() {
        if (aiCompleting) return;
        AiLibraryStore.Snapshot snap = AiLibraryStore.load(this);
        if (snap == null || snap.songs.isEmpty() || snap.pending() == 0) return;
        aiCompleting = true;
        SongResolver.attach(this);
        final int expected = snap.songs.size();
        final String source = snap.source;
        final String message = snap.message;
        ResolvingPlayback.completeInBackground(new ArrayList<>(snap.songs),
                new ResolvingPlayback.Progress() {
                    @Override
                    public void onProgress(int done, int total) {
                    }

                    @Override
                    public void onDone(List<Song> resolved) {
                        aiCompleting = false;
                        if (resolved == null || resolved.size() != expected) return;
                        AiLibraryStore.save(MainActivity.this, resolved, source, message);
                        sendBroadcast(new Intent(ACTION_AI_RECOMMENDATION_READY)
                                .setPackage(getPackageName()));
                    }
                });
    }

    /** First 30 songs of the chart, the "每日 30 首" queue. */
    private List<Song> dailySongs() {
        List<Song> out = new ArrayList<>();
        for (Song song : chartSongs) {
            out.add(song);
            if (out.size() >= 30) break;
        }
        return out;
    }

    private void wireActions() {
        View newYearBtn = findViewById(R.id.newYearButton);
        newYearBtn.setVisibility(NewYearEgg.inWindow() ? View.VISIBLE : View.GONE);
        newYearBtn.setOnClickListener(v ->
                startActivity(new Intent(this, NewYearActivity.class)));
        findViewById(R.id.searchEntry).setOnClickListener(v ->
                startActivity(new Intent(this, SearchActivity.class)));
        View recBtn = findViewById(R.id.recognizeButton);
        if (recBtn != null) recBtn.setOnClickListener(v ->
                startActivity(new Intent(this, RecognizeActivity.class)));
        ScreenSize.adaptMainActivity(this);

        findViewById(R.id.miniPlayer).setOnClickListener(v -> {
            if (hasSong) PlaybackLauncher.openPlayer(this);
            else startActivity(new Intent(this, SearchActivity.class));
        });
        miniPlay.setOnClickListener(v -> {
            if (!hasSong || !prepared) {
                startActivity(new Intent(this, SearchActivity.class));
                return;
            }
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_TOGGLE);
        });
        // The transport key dips under the finger and springs back; the listener returns false so
        // the click above still fires normally.
        miniPlay.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90L)
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(200L)
                        .setInterpolator(new OvershootInterpolator(1.8f)).start();
            }
            return false;
        });
        miniFavorite.setOnClickListener(v -> {
            if (currentSong == null) {
                toast("当前没有歌曲");
                return;
            }
            favorited = Favorites.toggle(this, currentSong);
            renderMiniFavorite();
            buildFeed();
        });
        miniQueue.setOnClickListener(v -> {
            if (hasSong) PlaybackLauncher.openPlayer(this);
            else toast("当前没有播放列表");
        });
        if (createPlaylistButton != null) {
            createPlaylistButton.setOnClickListener(v -> showCreatePlaylistDialog());
        }
        setupMiniPlayerGestures(findViewById(R.id.miniPlayer));
    }

    /**
     * Swipe the mini player: left for the next song, right for the previous one, with a spring
     * back when the throw was not decisive. The card is the drag surface, so the buttons inside it
     * keep their own taps; a press that never moved is replayed as a click.
     */
    private void setupMiniPlayerGestures(final View card) {
        if (card == null) return;
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        card.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean dragging;
            private long downAt;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        dragging = false;
                        downAt = SystemClock.uptimeMillis();
                        v.animate().cancel();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                            dragging = true;
                            if (v.getParent() != null) {
                                v.getParent().requestDisallowInterceptTouchEvent(true);
                            }
                        }
                        if (dragging) {
                            v.setTranslationX(dx * 0.55f);
                            float width = Math.max(1f, v.getWidth());
                            v.setAlpha(1f - Math.min(0.45f, Math.abs(dx) / width));
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        float dx = event.getRawX() - downX;
                        float width = Math.max(1f, v.getWidth());
                        boolean thrown = dragging && Math.abs(dx) > width * 0.24f;
                        if (thrown) {
                            final boolean next = dx < 0;
                            v.animate().translationX(next ? -width * 0.9f : width * 0.9f)
                                    .alpha(0f).setDuration(130L)
                                    .withEndAction(() -> {
                                        PlaybackLauncher.sendAction(MainActivity.this,
                                                next ? PlaybackService.ACTION_NEXT
                                                        : PlaybackService.ACTION_PREV);
                                        // The replacement card slides in from the side the throw
                                        // came from, so the list feels continuous.
                                        v.setTranslationX(next ? width * 0.4f : -width * 0.4f);
                                        v.animate().translationX(0f).alpha(1f)
                                                .setDuration(240L)
                                                .setInterpolator(new DecelerateInterpolator())
                                                .start();
                                    }).start();
                        } else if (dragging) {
                            v.animate().translationX(0f).alpha(1f).setDuration(220L)
                                    .setInterpolator(new OvershootInterpolator(1.2f)).start();
                        } else if (SystemClock.uptimeMillis() - downAt < 600L) {
                            v.performClick();
                        }
                        dragging = false;
                        return true;
                    }
                    default:
                        return true;
                }
            }
        });
    }

    private void wireBottomNav() {
        navHome.setOnClickListener(v -> {
            selectTab(TAB_RECOMMEND);
            homeFeed.smoothScrollToPosition(0);
        });
        navDiscover.setOnClickListener(v -> TabNav.switchTab(this, TabNav.HOME, TabNav.LOCAL));
        // 四个底部页签是平级关系：横向滑动切换并结束当前页，不做成子页面压栈。
        navRecent.setOnClickListener(v -> TabNav.switchTab(this, TabNav.HOME, TabNav.RECENT));
        navMine.setOnClickListener(v -> TabNav.switchTab(this, TabNav.HOME, TabNav.MINE));
        renderBottomNav(0);
    }

    private void renderBottomNav(int active) {
        TabNav.render(this, active);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        TabNav.render(this, TabNav.HOME);
    }

    private final class FeedListener implements HomeFeedAdapter.Listener {
        @Override
        public void onBannerClick(HomeFeedAdapter.Banner banner) {
            // A saved playlist always opens its own page: the user wants to see the track list
            // and pick a song, not have playback start for them from card #1.
            if (banner.opensPlaylist()) {
                openPlaylist(banner.playlistId);
                return;
            }
            if (banner.songs.isEmpty()) {
                // A card with no tracks has nothing to start: open the matching search instead
                // of silently doing nothing.
                Intent intent = new Intent(MainActivity.this, SearchActivity.class);
                intent.putExtra(SearchActivity.EXTRA_QUERY, banner.title);
                startActivity(intent);
                return;
            }
            play(banner.songs, 0);
            toast("正在匹配 " + banner.songs.get(0).title + "…");
        }

        @Override
        public void onSectionAction(String title) {
            if ("全部".equals(title)) {
                startActivity(new Intent(MainActivity.this, RecentActivity.class));
            }
        }

        @Override
        public void onAiCardClick() {
            // The card is always reachable: with a key it generates, without one the AI page
            // explains where to put it and still hands out a playable list.
            startActivity(new Intent(MainActivity.this, AiActivity.class));
        }

        @Override
        public void onSongClick(HomeFeedAdapter.Item item) {
            if (item.song == null) return;
            List<Song> queue = queueFor(item.song);
            int index = indexOfSong(queue, item.song);
            if (index < 0) index = 0;
            play(queue, index);
            if (!item.song.hasMid()) {
                toast("正在匹配 " + item.song.title + "…");
            }
        }

        @Override
        public void onSongFavorite(HomeFeedAdapter.Item item, ImageButton button) {
            if (item.song == null) return;
            boolean now = Favorites.toggle(MainActivity.this, item.song);
            button.setImageResource(now ? R.drawable.ic_heart_fill : R.drawable.ic_heart_outline);
            button.setColorFilter(now ? ThemeColors.accent(MainActivity.this) : getColor(R.color.text_muted));
            if (currentSong != null && item.song.mid.equals(currentSong.mid)) {
                favorited = now;
                renderMiniFavorite();
            }
            // The 我的歌单 grid shows the heart count and the newest heart's artwork.
            if (selectedTab == TAB_SCENES) buildFeed();
        }

        @Override
        public void onTileClick(HomeFeedAdapter.Tile tile) {
            if (HomeFeedAdapter.Tile.KIND_SCENE.equals(tile.kind)) {
                // A curated scene carries its songs directly: playing one starts the whole scene.
                try {
                    int index = Integer.parseInt(tile.key);
                    List<Curated.Scene> scenes = Curated.scenes();
                    if (index >= 0 && index < scenes.size()) {
                        Curated.Scene scene = scenes.get(index);
                        if (!scene.songs.isEmpty()) {
                            // Resolve each curated song to a catalogue entry before playing.
                            resolveAndPlay(scene.songs);
                            return;
                        }
                    }
                } catch (Exception ignored) {
                }
                toast("这个歌单暂时不可用");
            } else if (HomeFeedAdapter.Tile.KIND_RECENT.equals(tile.kind)) {
                startActivity(new Intent(MainActivity.this, RecentActivity.class));
            } else if (HomeFeedAdapter.Tile.KIND_PLAYLIST.equals(tile.kind)) {
                // 我喜欢的音乐 and every local playlist open the same local detail page, which
                // renders the tracks itself (empty playlists included).
                openPlaylist(tile.key);
            } else if (HomeFeedAdapter.Tile.KIND_ARTIST.equals(tile.kind)) {
                // Known artists open the QQ-style artist page (portrait + hot songs); other
                // names fall back to a normal 全网搜索.
                ArtistPages.open(MainActivity.this, tile.key);
            } else if (HomeFeedAdapter.Tile.KIND_GENRE.equals(tile.kind)) {
                Intent intent = new Intent(MainActivity.this, SearchActivity.class);
                intent.putExtra(SearchActivity.EXTRA_QUERY, tile.key);
                startActivity(intent);
            }
        }
    }

    /**
     * Curated songs already carry a catalogue {@code mid}, so they can be queued directly; only
     * entries without one need a name lookup.
     */
    private void resolveAndPlay(List<Song> songs) {
        if (songs.isEmpty()) {
            toast("这些歌曲暂时无法播放");
            return;
        }
        // Songs without a mid are no longer discarded: ResolvingPlayback looks them up in the
        // QQ catalogue first, which is exactly what a curated list needs.
        play(new ArrayList<>(songs), 0);
        toast("正在匹配 " + songs.get(0).title + "…");
    }

    /**
     * Opens the local playlist page for either the fixed 我喜欢的音乐 entry or a stored playlist.
     *
     * <p>The fixed entry always exists; a stored id is verified first so a stale grid tile left
     * over from a deletion shows a message instead of an empty page.</p>
     */
    private void openPlaylist(String playlistId) {
        if (playlistId == null || playlistId.isEmpty()) {
            toast("歌单不存在");
            return;
        }
        if (!isLikedPlaylist(playlistId) && playlistStore.find(playlistId) == null) {
            toast("歌单已被删除");
            buildFeed();
            return;
        }
        Intent intent = new Intent(this, PlaylistDetailActivity.class);
        intent.putExtra(PlaylistDetailActivity.EXTRA_PLAYLIST_ID, playlistId);
        startActivity(intent);
    }

    /** "新建歌单" dialog: a single name field, stored locally through {@link PlaylistStore}. */
    /** 导入好友发来的 VKS1 口令：GZIP 内嵌完整 Song JSON，按原顺序保存为本地歌单。 */
    private void promptVkeysTokenImport() {
        AppDialog.prompt(this, "粘贴好友分享口令",
                "支持直接粘贴带换行的口令（VKS1: 开头），自动按原歌单顺序还原曲名、封面和播放信息。",
                "把好友发来的 VKS1: 口令粘贴到这里", "导入歌单", 200000, input -> {
                    try {
                        PlaylistTools.ShareData sd = PlaylistTools.decodeToken(input);
                        Playlist created = playlistStore.create(sd.name);
                        if (created == null) { toast("歌单名称无效"); return; }
                        String cover = "";
                        for (Song s : sd.songs) {
                            if (s.cover != null && !s.cover.isEmpty()) { cover = s.cover; break; }
                        }
                        Playlist full = new Playlist(created.id, created.name, cover,
                                System.currentTimeMillis(), sd.songs);
                        playlistStore.save(full);
                        selectTab(TAB_SCENES);
                        buildFeed();
                        if (homeFeed != null) homeFeed.smoothScrollToPosition(0);
                        toast("已导入口令歌单「" + full.name + "」" + full.songs.size() + " 首");
                    } catch (Exception e) {
                        toast("口令导入失败：" + (e.getMessage() == null ? "格式不正确" : e.getMessage()));
                    }
                });
    }

    private void showCreatePlaylistDialog() {
        // 统一走 AppDialog 的卡片弹窗（bg_dialog + 主题色主按钮），不再用系统 AlertDialog。
        AppDialog.prompt(this, "新建歌单",
                "歌单只保存在本机，不联网。创建后可以往里添加歌曲。",
                "歌单名称，例如「通勤路上」", "创建", 40,
                new String[]{"从 QQ 音乐导入歌单 ›", "从哔哩哔哩导入收藏夹 ›", "从网易云歌单链接导入 ›", "粘贴好友分享口令 ›"},
                new Runnable[]{this::showQqPlaylists, this::showBiliPlaylists, this::promptNeteaseLinkImport, this::promptVkeysTokenImport},
                name -> {
                    Playlist created = playlistStore.create(name);
                    if (created == null) {
                        toast("歌单名称无效");
                        return;
                    }
                    selectTab(TAB_SCENES);
                    if (homeFeed != null) homeFeed.smoothScrollToPosition(0);
                    toast("已创建「" + created.name + "」");
                });
    }

    /** Queue a tapped row belongs to: the chart when present, otherwise the row alone. */
    /**
     * Queue a tapped feed row should play in. On the 「AI 推荐」tab the whole current AI list is the
     * queue (previously it fell through to a single-song queue, so playback stopped after one track);
     * chart rows keep using the full chart, everything else stays single.
     */
    private List<Song> queueFor(Song song) {
        if (selectedTab == TAB_AI) {
            AiLibraryStore.Snapshot snap = AiLibraryStore.load(this);
            if (snap != null && !snap.songs.isEmpty() && indexOfSong(snap.songs, song) >= 0) {
                return new ArrayList<>(snap.songs);
            }
        }
        // 首页「推荐」里的「最近播放」区块：点其中一首时，队列同步为整份最近播放列表。
        if (selectedTab == TAB_RECOMMEND) {
            List<Song> recent = recentSongs();
            if (indexOfSong(recent, song) >= 0) return recent;
        }
        return sourceFor(song);
    }

    /** Finds a song by mid first, then by normalized title + artist (AI rows may lack a mid). */
    private static int indexOfSong(List<Song> queue, Song target) {
        if (queue == null || target == null) return -1;
        String mid = target.mid == null ? "" : target.mid.trim();
        if (!mid.isEmpty()) {
            for (int i = 0; i < queue.size(); i++) {
                Song s = queue.get(i);
                if (s != null && mid.equals(s.mid)) return i;
            }
        }
        String key = SongMatch.norm(target.title) + "|" + SongMatch.norm(target.artist);
        for (int i = 0; i < queue.size(); i++) {
            Song s = queue.get(i);
            if (s == null) continue;
            if (key.equals(SongMatch.norm(s.title) + "|" + SongMatch.norm(s.artist))) return i;
        }
        return -1;
    }

    private List<Song> sourceFor(Song song) {
        for (Song candidate : chartSongs) {
            if (candidate.mid.equals(song.mid)) return chartSongs;
        }
        List<Song> single = new ArrayList<>();
        single.add(song);
        return single;
    }

    // ---------------------------------------------------------------------------------
    // Data loading
    // ---------------------------------------------------------------------------------

    private void loadChart() {
        ioExecutor.execute(() -> {
            final List<Song> songs = ChartService.hotSongs();
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                chartSongs = songs;
                buildFeed();
            });
        });
    }

    /** 拉取已登录哔哩哔哩账号的收藏夹（自建 + 收藏），列出来供一键导入。 */
    /** 网易云歌单链接导入：粘贴分享链接 -> 后台拉取曲目 -> 保存为 ne_<id> 歌单。 */
    private void promptNeteaseLinkImport() {
        AppDialog.prompt(this, "从网易云歌单导入",
                "打开网易云 App 歌单 → 分享 → 复制链接，粘贴到下面。登录网易云账号后导入成功率更高（授权页可登录）。",
                "粘贴网易云歌单链接（含 id=...）", "导入", 300,
                new String[0], new Runnable[0],
                link -> {
                    if (link == null || link.trim().isEmpty()) {
                        toast("请先粘贴链接");
                        return;
                    }
                    toast("正在拉取网易云歌单…");
                    ioExecutor.execute(() -> {
                        NeteasePlaylistImport.Imported imp = null;
                        String err = null;
                        try {
                            imp = NeteasePlaylistImport.fetch(this, link.trim());
                        } catch (Exception e) {
                            err = e.getMessage();
                        }
                        final NeteasePlaylistImport.Imported result = imp;
                        final String failure = err;
                        mainHandler.post(() -> {
                            if (result != null) {
                                String cover = !result.cover.isEmpty() ? result.cover
                                        : (result.songs.isEmpty() ? "" : result.songs.get(0).cover);
                                Playlist pl = new Playlist(
                                        PlaylistStore.NETEASE_ID_PREFIX + result.id,
                                        result.title, cover, System.currentTimeMillis(), result.songs);
                                playlistStore.save(pl);
                                selectTab(TAB_SCENES);
                                buildFeed();
                                toast("已导入「" + result.title + "」" + result.songs.size() + " 首");
                            } else {
                                AppDialog.info(this, "网易云歌单导入失败",
                                        failure == null ? "未知网络错误" : failure, null);
                            }
                        });
                    });
                });
    }

    private void showBiliPlaylists() {
        if (CookieStore.cookie(this, CookieStore.BILIBILI).isEmpty()
                && BiliCookieStore.sessData(this).isEmpty()) {
            AppDialog.confirm(this, "还没有登录哔哩哔哩",
                    "需要先在「平台账号授权」里登录哔哩哔哩，才能拉取你的收藏夹。现在去授权？",
                    "去授权", () -> startActivity(new Intent(this, AuthActivity.class)));
            return;
        }
        toast("正在拉取哔哩哔哩收藏夹…");
        ioExecutor.execute(() -> {
            List<BiliPlaylistApi.Entry> entries;
            String failure = null;
            try {
                entries = BiliPlaylistApi.listFolders(this);
            } catch (Exception e) {
                entries = new ArrayList<>();
                failure = e.getMessage();
            }
            final List<BiliPlaylistApi.Entry> result = entries;
            final String error = failure;
            mainHandler.post(() -> showBiliPlaylistDialog(result, error));
        });
    }

    private void showBiliPlaylistDialog(List<BiliPlaylistApi.Entry> entries, String error) {
        if (isFinishing() || isDestroyed()) return;
        if (entries.isEmpty()) {
            String message = error == null || error.isEmpty()
                    ? "这个账号下没有可导入的收藏夹。" : error;
            AppDialog.info(this, "哔哩哔哩收藏夹", message, null);
            return;
        }
        final AppDialog.Sheet picker = AppDialog.sheet(this, "哔哩哔哩收藏夹",
                "点一个收藏夹即可导入到本机");
        if (picker == null) return;
        LinearLayout list = picker.rows;
        for (BiliPlaylistApi.Entry entry : entries) {
            View row = getLayoutInflater().inflate(R.layout.item_qq_playlist, list, false);
            ((TextView) row.findViewById(R.id.qqPlName)).setText(entry.name);
            int local = playlistStore.find(PlaylistStore.BILI_ID_PREFIX + entry.mediaId) == null
                    ? 0 : 1;
            String meta = entry.count + " 个视频"
                    + (entry.creator.isEmpty() ? "" : " · " + entry.creator)
                    + (entry.collected ? " · 收藏" : "")
                    + (local == 1 ? " · 已导入" : "");
            ((TextView) row.findViewById(R.id.qqPlMeta)).setText(meta);
            TextView action = row.findViewById(R.id.qqPlAction);
            action.setText(local == 1 ? "重新导入" : "导入");
            CoverImageView cover = row.findViewById(R.id.qqPlCover);
            cover.setCornerRadiusDp(8);
            if (!entry.cover.isEmpty()) ImageLoader.load(entry.cover, cover);
            else cover.setPlaceholder(entry.name, ArtworkPlaceholder.GLYPH_NOTE);
            row.setOnClickListener(v -> {
                picker.dismiss();
                importBiliPlaylist(entry);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            list.addView(row, lp);
        }
    }

    private void importBiliPlaylist(BiliPlaylistApi.Entry entry) {
        toast("正在导入「" + entry.name + "」…");
        ioExecutor.execute(() -> {
            Playlist imported = null;
            String failure = null;
            try {
                List<Song> songs = BiliPlaylistApi.listSongs(this, entry.mediaId, 300);
                if (songs.isEmpty()) {
                    failure = "这个收藏夹里没有可播放的视频";
                } else {
                    String cover = entry.cover.isEmpty() ? songs.get(0).cover : entry.cover;
                    imported = new Playlist(PlaylistStore.BILI_ID_PREFIX + entry.mediaId,
                            entry.name, cover, System.currentTimeMillis(), songs);
                }
            } catch (Exception e) {
                failure = e.getMessage();
            }
            final Playlist playlist = imported;
            final String error = failure;
            mainHandler.post(() -> {
                if (playlist != null) {
                    playlistStore.save(playlist);
                    selectTab(TAB_SCENES);
                    buildFeed();
                    if (homeFeed != null) homeFeed.smoothScrollToPosition(0);
                    toast("已导入「" + playlist.name + "」" + playlist.songs.size() + " 首");
                } else {
                    toast("导入失败：" + (error == null ? "未知错误" : error));
                }
            });
        });
    }

    private void showQqPlaylists() {
        String uin = QqPlaylistApi.resolveUin(this);
        if (uin.isEmpty()) {
            AppDialog.confirm(this, "还没有登录 QQ 音乐",
                    "需要先扫码登录 QQ 音乐才能拉取你的歌单。现在去授权？",
                    "去授权", () -> startActivity(new Intent(this, AuthActivity.class)));
            return;
        }
        toast("正在拉取 QQ " + uin + " 的歌单…");
        ioExecutor.execute(() -> {
            List<QqPlaylistApi.Entry> entries;
            String failure = null;
            try {
                entries = QqPlaylistApi.list(this, uin);
            } catch (Exception e) {
                entries = new ArrayList<>();
                failure = e.getMessage();
            }
            final List<QqPlaylistApi.Entry> result = entries;
            final String error = failure;
            mainHandler.post(() -> showQqPlaylistDialog(uin, result, error));
        });
    }

    private void showQqPlaylistDialog(String uin, List<QqPlaylistApi.Entry> entries,
                                      String error) {
        if (isFinishing() || isDestroyed()) return;
        if (entries.isEmpty()) {
            String message = error == null || error.isEmpty()
                    ? "这个账号下没有可导入的歌单（「我喜欢」除外）。"
                    : error;
            AppDialog.info(this, "QQ " + uin, message, null);
            return;
        }
        final AppDialog.Sheet picker = AppDialog.sheet(this, "QQ " + uin + " 的歌单",
                "点一张歌单即可导入到本机");
        if (picker == null) return;
        LinearLayout list = picker.rows;
        for (QqPlaylistApi.Entry entry : entries) {
            View row = getLayoutInflater().inflate(R.layout.item_qq_playlist, list, false);
            ((TextView) row.findViewById(R.id.qqPlName)).setText(entry.name);
            int local = playlistStore.find(entry.dissId) == null ? 0 : 1;
            ((TextView) row.findViewById(R.id.qqPlMeta)).setText(entry.songCount + " 首"
                    + (local == 1 ? " · 已导入" : ""));
            TextView action = row.findViewById(R.id.qqPlAction);
            action.setText(local == 1 ? "重新导入" : "导入");
            CoverImageView cover = row.findViewById(R.id.qqPlCover);
            cover.setCornerRadiusDp(8);
            ImageLoader.load(entry.cover, cover);
            // Dismiss first: importing is asynchronous and lands the user on the playlist tab,
            // so leaving this picker up made the app look frozen on the old screen.
            row.setOnClickListener(v -> {
                picker.dismiss();
                importQqPlaylist(entry);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            list.addView(row, lp);
        }
    }

    private void importQqPlaylist(QqPlaylistApi.Entry entry) {
        toast("正在导入「" + entry.name + "」…");
        final String cookie = CookieStore.cookie(this, CookieStore.TENCENT);
        ioExecutor.execute(() -> {
            Playlist imported = null;
            String failure = null;
            try {
                ApiClient.Playlist fetched = ApiClient.importQqPlaylist(entry.dissId, cookie);
                imported = new Playlist("qq_" + fetched.sourceId, fetched.name, fetched.cover,
                        System.currentTimeMillis(), fetched.songs);
            } catch (Exception e) {
                failure = e.getMessage();
            }
            final Playlist playlist = imported;
            final String error = failure;
            mainHandler.post(() -> {
                if (playlist != null) {
                    playlistStore.save(playlist);
                    // Land the user on the tab that now contains the new playlist: importing into
                    // a list they cannot see is indistinguishable from the import failing.
                    selectTab(TAB_SCENES);
                    buildFeed();
                    if (homeFeed != null) homeFeed.smoothScrollToPosition(0);
                    toast("已导入「" + playlist.name + "」" + playlist.songs.size() + " 首");
                } else {
                    toast("导入失败：" + (error == null ? "未知错误" : error));
                }
            });
        });
    }

    private void showImportDialog() {
        int pad = dp(20);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, dp(4), pad, 0);

        TextView explanation = new TextView(this);
        explanation.setText("公开歌单填写链接或 ID 即可。私有歌单可在浏览器登录 y.qq.com 后粘贴 Cookie，仅在本机使用。");
        explanation.setTextColor(getColor(R.color.text_secondary));
        explanation.setTextSize(12);
        explanation.setLineSpacing(dp(2), 1f);
        box.addView(explanation);

        EditText playlistInput = new EditText(this);
        playlistInput.setHint("歌单链接或 ID，例如 9484003106");
        playlistInput.setSingleLine(true);
        playlistInput.setTextColor(getColor(R.color.text_primary));
        playlistInput.setHintTextColor(getColor(R.color.text_muted));
        playlistInput.setBackgroundResource(R.drawable.bg_edittext);
        playlistInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        playlistInput.setTextSize(13);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = dp(14);
        box.addView(playlistInput, inputLp);

        EditText cookieInput = new EditText(this);
        cookieInput.setHint("可选：QQ 音乐 Cookie（私有歌单）");
        cookieInput.setTextColor(getColor(R.color.text_primary));
        cookieInput.setHintTextColor(getColor(R.color.text_muted));
        cookieInput.setBackgroundResource(R.drawable.bg_edittext);
        cookieInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        cookieInput.setTextSize(12);
        cookieInput.setGravity(Gravity.TOP | Gravity.START);
        cookieInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        cookieInput.setMaxLines(3);
        cookieInput.setHorizontallyScrolling(false);
        LinearLayout.LayoutParams cookieLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cookieLp.topMargin = dp(10);
        box.addView(cookieInput, cookieLp);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("导入 QQ 音乐歌单")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("导入", null)
                .create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    .setTextColor(getColor(R.color.text_primary));
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                    .setTextColor(getColor(R.color.text_secondary));
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String raw = playlistInput.getText().toString().trim();
                String playlistId = extractPlaylistId(raw);
                if (playlistId == null) {
                    playlistInput.setError("请填写歌单链接或纯数字 ID");
                    return;
                }
                String cookie = cookieInput.getText().toString().trim();
                dialog.dismiss();
                importPlaylist(playlistId, cookie);
            });
        });
        dialog.show();
    }

    private void importPlaylist(String playlistId, String cookie) {
        toast("正在导入歌单…");
        ioExecutor.execute(() -> {
            try {
                ApiClient.Playlist imported = ApiClient.importQqPlaylist(playlistId, cookie);
                Playlist playlist = new Playlist("qq_" + imported.sourceId, imported.name,
                        imported.cover, System.currentTimeMillis(), imported.songs);
                mainHandler.post(() -> {
                    playlistStore.save(playlist);
                    buildFeed();
                    toast("已导入 " + playlist.songs.size() + " 首");
                });
            } catch (Exception e) {
                mainHandler.post(() -> toast(e.getMessage() == null ? "导入失败"
                        : "导入失败：" + e.getMessage()));
            }
        });
    }

    /** Accepts a bare numeric id, a full playlist URL, or a URL with an id= parameter. */
    private String extractPlaylistId(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.isEmpty()) return null;
        if (value.matches("\\d{5,}")) return value;
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("(?:id|disstid)=(\\d{5,})").matcher(value);
        if (m.find()) return m.group(1);
        m = java.util.regex.Pattern.compile("(/taoge/|playlist/)(\\d{5,})").matcher(value);
        if (m.find()) return m.group(2);
        return null;
    }

    // ---------------------------------------------------------------------------------
    // Playback state mirror
    // ---------------------------------------------------------------------------------

    /** 每日自动 AI 推荐完成后发出，首页据此刷新 AI 卡片。 */
    static final String ACTION_AI_RECOMMENDATION_READY =
            "com.vkeys.music.action.AI_RECOMMENDATION_READY";

    private void registerStateReceiver() {
        IntentFilter filter = new IntentFilter(PlaybackService.BROADCAST_STATE);
        filter.addAction(ACTION_AI_RECOMMENDATION_READY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stateReceiver, filter);
        }
        receiverRegistered = true;
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_NOTIFICATION);
        }
    }

    private void updatePlaybackUi(Intent state) {
        // A resumed session reports its offset exactly once; confirm it to the user then.
        int resumedFrom = state.getIntExtra(PlaybackService.EXTRA_RESUMED_FROM_MS, 0);
        if (resumedFrom > 0) {
            android.widget.Toast.makeText(this, "已为您续播上次内容（"
                            + formatClock(resumedFrom) + "）",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
        String title = state.getStringExtra(PlaybackService.EXTRA_TITLE);
        if (title != null && !title.trim().isEmpty()) {
            hasSong = true;
            miniTitle.setText(title);
            String artist = value(state.getStringExtra(PlaybackService.EXTRA_ARTIST));
            boolean preview = state.getBooleanExtra(PlaybackService.EXTRA_PREVIEW, false);
            miniArtist.setText(artist + (preview ? " · 试听" : ""));
            String cover = value(state.getStringExtra(PlaybackService.EXTRA_COVER));
            if (!cover.equals(lastCover)) {
                lastCover = cover;
                ImageLoader.load(cover, miniCover);
            }
            Song song = songFromState(state);
            if (song != null && (currentSong == null
                    || !song.mid.equals(currentSong.mid))) {
                currentSong = song;
                favorited = Favorites.isFavorite(this, song);
                renderMiniFavorite();
            }
        }
        playing = state.getBooleanExtra(PlaybackService.EXTRA_PLAYING, false);
        prepared = state.getBooleanExtra(PlaybackService.EXTRA_PREPARED, false);
        loading = state.getBooleanExtra(PlaybackService.EXTRA_LOADING, false);
        hasNext = state.getBooleanExtra(PlaybackService.EXTRA_HAS_NEXT, false);

        miniPlay.setImageResource(playing ? R.drawable.ic_pause_white : R.drawable.ic_play_white);
        miniPlay.setAlpha(prepared || loading ? 1f : 0.45f);
        miniPlayingDot.setVisibility(playing ? View.VISIBLE : View.GONE);

        String error = value(state.getStringExtra(PlaybackService.EXTRA_ERROR));
        if (!error.isEmpty() && !error.equals(lastError)) {
            // Same recovery contract as the player page: one Toast, one automatic re-resolve,
            // then the error is surfaced without retrying again.
            PlaybackLauncher.onPlaybackFailed(this, lastQueue, lastQueueIndex, error);
        } else if (error.isEmpty() && (prepared || playing) && currentSong != null) {
            PlaybackLauncher.onPlaybackStarted(currentSong);
        }
        lastError = error;
    }

    private void renderMiniFavorite() {
        miniFavorite.setImageResource(
                favorited ? R.drawable.ic_heart_fill : R.drawable.ic_heart_outline);
        miniFavorite.setColorFilter((favorited ? ThemeColors.accent(this) : getColor(R.color.text_secondary)));
    }

    private Song songFromState(Intent state) {
        String mid = value(state.getStringExtra(PlaybackService.EXTRA_MID));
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

    @Override
    protected void onResume() {
        super.onResume();
        if (PlaybackService.serviceRunning) {
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_SYNC);
        }
        // Favourites can be changed from the player screen while this activity is paused, and a
        // playlist can be created or deleted in its detail page, so the feed is re-read here.
        if (homeFeed != null) buildFeed();
        Updater.resumePendingInstall(this);
        View newYearBtn = findViewById(R.id.newYearButton);
        if (newYearBtn != null) {
            newYearBtn.setVisibility(NewYearEgg.inWindow() ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    protected void onDestroy() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(stateReceiver);
            } catch (Exception ignored) {
            }
        }
        if (ioExecutor != null) ioExecutor.shutdownNow();
        super.onDestroy();
    }

    private String value(String text) {
        return text == null ? "" : text.trim();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
