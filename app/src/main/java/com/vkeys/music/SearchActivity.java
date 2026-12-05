package com.vkeys.music;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SearchActivity extends Activity {
    public static final String EXTRA_QUERY = "query";

    private EditText searchField;
    private ListView songList;
    private TextView status;
    private TextView emptyText;
    private ProgressBar progress;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;
    private final List<Song> results = new ArrayList<>();
    private SongAdapter adapter;
    private boolean searching = false;
    /** Increments per search so a stale response cannot overwrite a newer one. */
    private int searchToken = 0;
    private LinearLayout suggestionsPanel;
    private LinearLayout historyHeader;
    private LinearLayout historyContainer;
    private LinearLayout recommendContainer;

    // Mini player mirror of the service state.
    private TextView miniTitle;
    private TextView miniArtist;
    private CoverImageView miniCover;
    private android.widget.ImageButton miniPlay;
    private boolean hasSong = false;
    private boolean prepared = false;
    private boolean hasNext = false;
    private String miniLastCover = "";
    private android.widget.ImageButton miniFavorite;
    private android.widget.ImageButton miniQueue;
    private Song currentSong;
    private boolean favorited = false;
    private boolean miniReceiverRegistered = false;

    private final android.content.BroadcastReceiver miniReceiver =
            new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, Intent intent) {
                    if (intent != null) updateMiniPlayer(intent);
                }
            };

    /** Hard-coded hot keywords; no network, no algorithm, a handful of strings. */
    private static final String[] RECOMMENDED = {
            "周杰伦", "起风了", "晴天", "稻香", "夜曲", "邓紫棋", "陈奕迅", "林俊杰"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);
        executor = Executors.newSingleThreadExecutor();
        searchField = findViewById(R.id.searchField);
        songList = findViewById(R.id.songList);
        status = findViewById(R.id.searchStatus);
        emptyText = findViewById(R.id.emptyText);
        progress = findViewById(R.id.searchProgress);
        suggestionsPanel = findViewById(R.id.suggestPanel);

        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        historyHeader = findViewById(R.id.historyHeader);
        historyContainer = findViewById(R.id.historyContainer);
        recommendContainer = findViewById(R.id.recommendContainer);
        findViewById(R.id.historyClear).setOnClickListener(v -> {
            SearchHistory.clear(this);
            renderSuggestions();
            Toast.makeText(this, "已清空搜索历史", Toast.LENGTH_SHORT).show();
        });
        renderSuggestions();
        adapter = new SongAdapter(this, results);
        songList.setAdapter(adapter);
        songList.setOnItemClickListener((parent, view, position, id) -> {
            hideKeyboard();
            ResolvingPlayback.playResilient(this, results, position);
        });
        // Long-press a result to file it into a local playlist (including a new one).
        songList.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= results.size()) return false;
            PlaylistPicker.show(this, results.get(position));
            return true;
        });
        searchField.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch();
                return true;
            }
            return false;
        });

        String initial = getIntent().getStringExtra(EXTRA_QUERY);
        if (initial != null && !initial.trim().isEmpty()) {
            searchField.setText(initial);
            searchField.setSelection(searchField.length());
            performSearch();
        } else {
            searchField.requestFocus();
            searchField.postDelayed(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT);
            }, 220);
        }
        setupMiniPlayer();
    }

    // ---------------------------------------------------------------------------------
    // Floating mini player
    // ---------------------------------------------------------------------------------

    /**
     * The same capsule that floats on the home screen, so a result can be paused, skipped or
     * reopened to the full player without leaving the search results.
     */
    private void setupMiniPlayer() {
        miniTitle = findViewById(R.id.miniTitle);
        miniArtist = findViewById(R.id.miniArtist);
        miniCover = findViewById(R.id.miniCover);
        miniPlay = findViewById(R.id.miniPlay);
        miniFavorite = findViewById(R.id.miniFavorite);
        miniQueue = findViewById(R.id.miniQueue);

        findViewById(R.id.miniPlayer).setOnClickListener(v -> {
            if (hasSong) PlaybackLauncher.openPlayer(this);
            else startActivity(new Intent(this, SearchActivity.class));
        });
        miniFavorite.setOnClickListener(v -> {
            if (currentSong == null) {
                Toast.makeText(this, "当前没有歌曲", Toast.LENGTH_SHORT).show();
                return;
            }
            favorited = Favorites.toggle(this, currentSong);
            renderMiniFavorite();
        });
        miniQueue.setOnClickListener(v -> {
            if (hasSong) PlaybackLauncher.openPlayer(this);
            else Toast.makeText(this, "当前没有播放列表", Toast.LENGTH_SHORT).show();
        });
        miniPlay.setOnClickListener(v -> {
            if (!hasSong || !prepared) {
                Toast.makeText(this, "当前没有正在播放的歌曲", Toast.LENGTH_SHORT).show();
                return;
            }
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_TOGGLE);
        });

    }

    private void registerMiniReceiver() {
        if (miniReceiverRegistered) return;
        android.content.IntentFilter filter =
                new android.content.IntentFilter(PlaybackService.BROADCAST_STATE);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(miniReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(miniReceiver, filter);
        }
        miniReceiverRegistered = true;
    }

    private void unregisterMiniReceiver() {
        if (!miniReceiverRegistered) return;
        try {
            unregisterReceiver(miniReceiver);
        } catch (Exception ignored) {
        }
        miniReceiverRegistered = false;
    }

    private void updateMiniPlayer(Intent state) {
        if (miniTitle == null) return;
        String title = state.getStringExtra(PlaybackService.EXTRA_TITLE);
        if (title != null && !title.trim().isEmpty()) {
            hasSong = true;
            miniTitle.setText(title);
            String artist = value(state.getStringExtra(PlaybackService.EXTRA_ARTIST));
            boolean preview = state.getBooleanExtra(PlaybackService.EXTRA_PREVIEW, false);
            miniArtist.setText(artist + (preview ? " · 试听" : ""));
            String cover = value(state.getStringExtra(PlaybackService.EXTRA_COVER));
            if (!cover.equals(miniLastCover)) {
                miniLastCover = cover;
                ImageLoader.load(cover, miniCover);
            }
            Song song = songFromState(state);
            if (song != null && (currentSong == null || !song.mid.equals(currentSong.mid))) {
                currentSong = song;
                favorited = Favorites.isFavorite(this, song);
                renderMiniFavorite();
            }
        }
        boolean playing = state.getBooleanExtra(PlaybackService.EXTRA_PLAYING, false);
        prepared = state.getBooleanExtra(PlaybackService.EXTRA_PREPARED, false);
        boolean loading = state.getBooleanExtra(PlaybackService.EXTRA_LOADING, false);
        hasNext = state.getBooleanExtra(PlaybackService.EXTRA_HAS_NEXT, false);
        miniPlay.setImageResource(playing ? R.drawable.ic_pause_white : R.drawable.ic_play_white);
        miniPlay.setAlpha(prepared || loading ? 1f : 0.45f);
    }

    /** Heart state on the mini player, kept in sync with the persistent favourite list. */
    private void renderMiniFavorite() {
        if (miniFavorite == null) return;
        miniFavorite.setImageResource(
                favorited ? R.drawable.ic_heart_fill : R.drawable.ic_heart_outline);
        miniFavorite.setColorFilter(getColor(
                favorited ? R.color.accent : R.color.text_secondary));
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

    private String value(String text) {
        return text == null ? "" : text.trim();
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerMiniReceiver();
        if (PlaybackService.serviceRunning) {
            PlaybackLauncher.sendAction(this, PlaybackService.ACTION_SYNC);
        }
    }

    @Override
    protected void onPause() {
        unregisterMiniReceiver();
        super.onPause();
    }

    private void performSearch() {
        // A brand-new query always wins over an in-flight one. The old guard (`if (searching)
        // return;`) silently swallowed every tap after any request that ended without clearing
        // the flag, which is exactly the "chips do nothing" symptom.
        final String query = searchField.getText().toString().trim();
        if (query.isEmpty()) {
            Toast.makeText(this, "请输入歌名或歌手", Toast.LENGTH_SHORT).show();
            return;
        }
        hideKeyboard();
        searching = true;
        // Bump the token so a late response from the previous query cannot overwrite this one.
        final int token = ++searchToken;
        SearchHistory.add(this, query);
        // Collapse the whole suggestion block: it is a tall wrap_content panel, and leaving it
        // laid out above the results squeezed the list against the bottom edge.
        suggestionsPanel.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);
        emptyText.setVisibility(View.GONE);
        status.setText("正在搜索「" + query + "」…");
        songList.setVisibility(View.GONE);

        executor.execute(() -> {
            // Bilibili rows lead: everything found there is playable in-app, and each row already
            // carries its own cover and duration. The catalogue is merged behind them, and either
            // side failing only removes its own section instead of blanking the page.
            List<Song> bili = new ArrayList<>();
            try {
                bili = BilibiliHeatSearch.searchSongs(this, query);
            } catch (Exception e) {
                android.util.Log.w("VKeysSearch", "bili search failed: " + e.getMessage());
            }
            // Sleep/ASMR vocabulary does not exist in the catalogue: asking it only wastes a
            // request and, worse, returns unrelated pop songs whose names happen to share a word.
            final boolean audioOnly = BilibiliHeatSearch.isAudioIntent(query);
            List<Song> catalogue = new ArrayList<>();
            String error = "";
            if (!audioOnly) {
                try {
                    catalogue = ApiClient.search(query);
                } catch (Exception e) {
                    error = e.getMessage() == null ? "搜索失败" : e.getMessage();
                }
            }
            final List<Song> songs = new ArrayList<>();
            // Catalogue first: the studio version is the better listen. Bilibili rows follow,
            // still ordered by their own heat, as the "the catalogue does not have this" section.
            songs.addAll(catalogue);
            songs.addAll(bili);
            final int biliCount = bili.size();
            final String failure = error;
            mainHandler.post(() -> {
                // A newer search superseded this one: drop the stale result entirely.
                if (isFinishing() || isDestroyed() || token != searchToken) return;
                searching = false;
                progress.setVisibility(View.GONE);
                results.clear();
                results.addAll(songs);
                // The adapter shares this exact list, so filling it in place plus a direct
                // refresh is what makes the rows appear.
                adapter.notifyDataSetChanged();
                if (songs.isEmpty()) {
                    status.setText(failure.isEmpty() ? "没有找到相关歌曲" : failure);
                    emptyText.setText(failure.isEmpty()
                            ? "没有找到相关歌曲" : "搜索失败，请检查网络后重试");
                    emptyText.setVisibility(View.VISIBLE);
                    songList.setVisibility(View.GONE);
                } else {
                    if (audioOnly) {
                        status.setText("B站 " + biliCount + " 首 · 这类内容只在 B 站搜");
                    } else {
                        status.setText(biliCount > 0
                                ? "曲库 " + (songs.size() - biliCount) + " 首 · B站 "
                                + biliCount + " 首 · 点击卡片播放"
                                : "找到 " + songs.size() + " 首 · 点击卡片播放");
                    }
                    songList.setVisibility(View.VISIBLE);
                    emptyText.setVisibility(View.GONE);
                }
            });
        });
    }

    /**
     * Draws the history chips and the recommended keywords. Rows of three chips are wrapped
     * manually so no extra layout library is needed.
     */
    private void renderSuggestions() {
        if (historyHeader == null) return;
        List<String> history = SearchHistory.all(this);
        boolean hasHistory = !history.isEmpty();
        historyHeader.setVisibility(hasHistory ? View.VISIBLE : View.GONE);
        historyContainer.setVisibility(hasHistory ? View.VISIBLE : View.GONE);
        historyContainer.removeAllViews();
        if (hasHistory) fillChips(historyContainer, history, false);

        recommendContainer.removeAllViews();
        List<String> recommended = new ArrayList<>();
        for (String word : RECOMMENDED) recommended.add(word);
        // Lead with whatever the user searched most recently so the panel feels alive.
        if (!history.isEmpty() && !recommended.contains(history.get(0))) {
            recommended.remove(recommended.size() - 1);
            recommended.add(0, history.get(0));
        }
        fillChips(recommendContainer, recommended, true);
    }

    private void fillChips(LinearLayout container, List<String> words, boolean accent) {
        LinearLayout row = null;
        for (int i = 0; i < words.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowParams.topMargin = dp(8);
                container.addView(row, rowParams);
            }
            TextView chip = new TextView(this);
            chip.setText(words.get(i));
            chip.setTextSize(12);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setGravity(Gravity.CENTER);
            chip.setBackgroundResource(R.drawable.bg_chip);
            chip.setTextColor(getColor(accent ? R.color.accent : R.color.text_primary));
            chip.setPadding(dp(12), dp(8), dp(12), dp(8));
            int pad = dp(4);
            chip.setCompoundDrawablePadding(pad);
            final String word = words.get(i);
            chip.setOnClickListener(v -> runSuggestedSearch(word));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 3 != 0) lp.leftMargin = dp(8);
            row.addView(chip, lp);
        }
    }

    private void runSuggestedSearch(String word) {
        searchField.setText(word);
        searchField.setSelection(searchField.length());
        performSearch();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void hideKeyboard() {        View focus = getCurrentFocus();
        if (focus == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        focus.clearFocus();
    }

    @Override
    protected void onDestroy() {
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }
}
