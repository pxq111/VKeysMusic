package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "AI 专属推荐" - now powered by 豆包 only.
 *
 * <p>The page is a one-button front end: pressing「让 AI 助手推荐我喜欢的歌」hands the local taste
 * snapshot to {@link DoubaoBackground}, shows a "AI 正在思考中…" overlay while the hidden
 * WebView drives the real 豆包 conversation, and renders the parsed list when it comes back.</p>
 *
 * <p>Lifecycle rules (these are what produced the old second-visit crash):</p>
 * <ul>
 *   <li>every background callback re-checks {@link #alive()} on the main thread;</li>
 *   <li>the local executor is per-instance and shut down in {@link #onDestroy()};</li>
 *   <li>the list itself is persisted by {@link AiLibraryStore}, so reopening never re-asks;</li>
 *   <li>an in-flight 豆包 run is cancelled in {@link #onDestroy()}, so a closed page cannot be
 *       updated later.</li>
 * </ul>
 */
public class AiActivity extends Activity {
    private static final String TAG = "VKeysAi";

    /** Optional preset id kept for older callers; no longer selects a provider. */
    public static final String EXTRA_PRESET = "preset";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;

    private TextView providerLabel;
    private TextView tasteLine;
    private TextView statusLine;
    private TextView messageLine;
    private TextView promptLine;
    private ImageView aiCover;
    private ProgressBar progress;
    private Button generateButton;
    private LinearLayout chipRow;
    private ListView list;
    private SongAdapter adapter;
    private View thinkingOverlay;
    private TextView thinkingStage;

    private final List<Song> songs = new ArrayList<>();
    private boolean running = false;
    private boolean completing = false;
    /** 进入页面时列表为空则静默自动加载一次（失败不反复打扰）。 */
    private boolean autoLoadTried = false;
    private String currentSource = AiRecommender.SOURCE_AI;
    private String storedMessage = "";

    /** Quick preference chips; each one is appended to the question sent to 豆包. */
    private static final String[] CHIPS = {
            "随便听听", "更摇滚一点", "安静一点", "女声为主", "粤语老歌", "元气一点"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai);
        executor = Executors.newSingleThreadExecutor();
        try {
            bindViews();
            renderChips();
            renderHeader();
            renderStored();
            maybeAutoLoad();
        } catch (Exception e) {
            Log.e(TAG, "onCreate failed", e);
            toast("页面初始化出错了，请返回重进");
        }
    }

    private void bindViews() {
        ImageButton back = findViewById(R.id.aiBack);
        back.setOnClickListener(v -> finish());
        providerLabel = findViewById(R.id.aiProvider);
        tasteLine = findViewById(R.id.aiTaste);
        statusLine = findViewById(R.id.aiStatus);
        messageLine = findViewById(R.id.aiMessage);
        promptLine = findViewById(R.id.aiPrompt);
        aiCover = findViewById(R.id.aiCover);
        progress = findViewById(R.id.aiProgress);
        generateButton = findViewById(R.id.aiGenerate);
        chipRow = findViewById(R.id.aiChips);
        list = findViewById(R.id.aiList);
        thinkingOverlay = findViewById(R.id.aiThinking);
        thinkingStage = findViewById(R.id.aiThinkingStage);

        aiCover.setImageBitmap(ArtworkPlaceholder.aiCover(dp(96)));
        generateButton.setText("让 AI 助手推荐我喜欢的歌");
        generateButton.setOnClickListener(v -> askDoubao());

        adapter = new SongAdapter(this, songs);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= songs.size()) return;
            playFrom(position);
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= songs.size()) return false;
            SongActions.show(this, songs.get(position));
            return true;
        });
        View settings = findViewById(R.id.aiSettingsEntry);
        if (settings != null) {
            settings.setOnClickListener(v -> startActivity(
                    new android.content.Intent(this, SettingsActivity.class)));
        }
        View cancel = findViewById(R.id.aiThinkingCancel);
        if (cancel != null) cancel.setOnClickListener(v -> {
            DoubaoBackground.get().cancel();
            hideThinking();
            statusLine.setText("已取消，可以重新点一次");
        });
        View promptCard = findViewById(R.id.aiPromptCard);
        if (promptCard != null) {
            promptCard.setOnClickListener(v -> promptCard.setVisibility(View.GONE));
        }
    }

    // ---------------------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------------------

    private boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    private void renderHeader() {
        if (providerLabel == null || tasteLine == null) return;
        providerLabel.setText("AI 智能推荐");
        providerLabel.setTextColor(getColor(R.color.accent));
        AiRecommender.Taste taste = AiRecommender.taste(this);
        tasteLine.setText(taste.isEmpty()
                ? "多听几首歌，推荐会更准"
                : "依据你的收听： " + taste.summary());
    }

    private void renderChips() {
        if (chipRow == null) return;
        chipRow.removeAllViews();
        String active = AiTaste.chip(this);
        for (final String chip : CHIPS) {
            TextView view = new TextView(this);
            view.setText(chip);
            boolean on = chip.equals(active);
            view.setBackgroundResource(on ? R.drawable.bg_chip_active : R.drawable.bg_chip);
            view.setTextColor(getColor(on ? R.color.white : R.color.text_secondary));
            view.setTextSize(12);
            view.setSingleLine(true);
            view.setGravity(Gravity.CENTER);
            view.setPadding(dp(14), dp(8), dp(14), dp(8));
            view.setOnClickListener(v -> {
                String next = chip.equals(AiTaste.chip(this)) ? "" : chip;
                AiTaste.setChip(this, next);
                renderChips();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            chipRow.addView(view, lp);
        }
    }

    /** Shows the stored list first, then only re-asks when there is nothing to show. */
    private void renderStored() {
        AiLibraryStore.Snapshot stored = AiLibraryStore.load(this);
        if (stored == null) {
            statusLine.setText("点上面的按钮，让 AI 助手按你的口味挑 20 首");
            return;
        }
        songs.clear();
        songs.addAll(stored.songs);
        adapter.notifyDataSetChanged();
        currentSource = stored.source;
        storedMessage = stored.message;
        messageLine.setText(stored.message.isEmpty()
                ? "上次换来的歌单" : stored.message);
        int pending = stored.pending();
        statusLine.setText(pending == 0
                ? "全部已补全曲库信息 · 点击即可播放"
                : "有 " + pending + " 首尚未补全，点击会自动补全后播放");
        if (pending > 0) startCompletion(new ArrayList<>(songs));
    }

    // ---------------------------------------------------------------------------------
    // 豆包 in the background
    // ---------------------------------------------------------------------------------

    /**
     * 进入 AI 页面时，如果还没有任何推荐列表且已登录，就静默在后台自动加载一次，不再等用户点按钮。
     * 未登录或正在请求时不触发，避免抢跑/重复请求。
     */
    private void maybeAutoLoad() {
        if (autoLoadTried || running || completing) return;
        if (!songs.isEmpty()) return;
        if (!DoubaoBackground.get().hasSession()) return;
        if (DoubaoBackground.get().isBusy()) return;
        autoLoadTried = true;
        Log.i(TAG, "auto silent load AI recommendation on entry");
        askDoubao(true);
    }

    /** The single action of this page. */
    private void askDoubao() {
        askDoubao(false);
    }

    private void askDoubao(final boolean silent) {
        if (running) {
            if (!silent) toast("AI 正在思考中…");
            return;
        }
        if (!DoubaoBackground.get().hasSession()) {
            if (!silent) {
                AppDialog.confirm(this, "需要先登录 AI 助手",
                        "第一次使用要先在 App 里登录一次 AI 助手，之后就会一直记住。现在去登录？",
                        "去登录", () -> {
                            startActivity(new android.content.Intent(this, DoubaoWebActivity.class));
                            toast("登录后回到这里，再点一次");
                        });
            }
            return;
        }
        running = true;
        if (!silent) showThinking("正在唤醒 AI 助手…");
        statusLine.setText(silent ? "正在后台静默加载 AI 推荐…" : "AI 助手正在后台思考，页面上不会打开新窗口");
        String prompt = buildQuestion();
        if (!silent) {
            promptLine.setText("发给 AI 助手的问题\n" + prompt);
            findViewById(R.id.aiPromptCard).setVisibility(View.VISIBLE);
        }

        DoubaoBackground.get().ask(this, prompt, new DoubaoBackground.Callback() {
            @Override
            public void onStage(String stage) {
                if (alive()) {
                    if (!silent && thinkingStage != null) thinkingStage.setText(stage);
                    statusLine.setText(stage);
                }
            }

            @Override
            public void onResult(DoubaoBackground.Outcome outcome) {
                if (!alive()) return;
                running = false;
                hideThinking();
                if (outcome.ok) {
                    applyDoubaoList(outcome);
                } else {
                    statusLine.setText(outcome.message);
                    messageLine.setText(outcome.message);
                    if (!silent) {
                        Toast.makeText(AiActivity.this, outcome.message, Toast.LENGTH_LONG).show();
                    }
                    if (!outcome.raw.isEmpty()) {
                        Log.w(TAG, "doubao raw: " + outcome.raw);
                    }
                }
            }
        });
    }

    /** The question: taste snapshot + the JSON contract 豆包 has no system prompt for. */
    private String buildQuestion() {
        StringBuilder sb = new StringBuilder(
                AiRecommender.buildPrompt(AiRecommender.taste(this)));
        sb.append('\n').append(DoubaoPrompt.OUTPUT_CONTRACT);
        return sb.toString();
    }

    private void applyDoubaoList(DoubaoBackground.Outcome outcome) {
        Log.d("DoubaoParse", "渲染 " + outcome.songs.size() + " 首"
                + (outcome.songs.isEmpty() ? "" : "，首条：" + outcome.songs.get(0).title));
        // Guard against a wrong answer reaching the list: a song titled "歌名" is the schema
        // template, never a real recommendation.
        List<Song> filtered = new ArrayList<>();
        AiRecommender.Taste taste = AiRecommender.taste(this);
        for (Song song : outcome.songs) {
            if (isPlaceholder(song)) {
                Log.w("DoubaoParse", "丢弃模板占位条目: " + song.title + "/" + song.artist);
                continue;
            }
            if (AiRecommender.isKnown(taste, song)) {
                Log.d("DoubaoParse", "跳过已经听过的歌: " + song.title);
                continue;
            }
            filtered.add(song);
        }
        if (filtered.isEmpty()) {
            statusLine.setText("AI 的回答里没有真实歌名，请重试");
            messageLine.setText("解析结果只有模板占位（歌名/歌手），已丢弃");
            return;
        }
        songs.clear();
        songs.addAll(filtered);
        adapter.notifyDataSetChanged();
        currentSource = AiRecommender.SOURCE_AI;
        storedMessage = "AI 助手为你挑了 " + filtered.size() + " 首";
        messageLine.setText(storedMessage);
        messageLine.setTextColor(getColor(R.color.text_secondary));
        statusLine.setText("正在补全曲库信息…");
        AiLibraryStore.save(this, songs, currentSource, storedMessage);
        AiRecommender.markGenerated(this); // 手动成功也记当天，避免自动推送重复跑
        startCompletion(new ArrayList<>(songs));
    }

    /** True for the schema placeholder ("歌名"/"歌手") rather than a real track. */
    private static boolean isPlaceholder(Song song) {
        if (song == null) return true;
        String title = song.title == null ? "" : song.title.trim();
        String artist = song.artist == null ? "" : song.artist.trim();
        return "歌名".equals(title) || "歌曲".equals(title) || "歌手".equals(artist)
                || "title".equalsIgnoreCase(title) || "artist".equalsIgnoreCase(artist);
    }

    private void showThinking(String stage) {
        if (thinkingOverlay != null) thinkingOverlay.setVisibility(View.VISIBLE);
        if (thinkingStage != null) thinkingStage.setText(stage);
        if (progress != null) progress.setVisibility(View.VISIBLE);
    }

    private void hideThinking() {
        if (thinkingOverlay != null) thinkingOverlay.setVisibility(View.GONE);
        if (progress != null) progress.setVisibility(View.GONE);
    }

    // ---------------------------------------------------------------------------------
    // Completion + playback
    // ---------------------------------------------------------------------------------

    private void startCompletion(List<Song> queue) {
        if (completing || queue.isEmpty()) return;
        completing = true;
        // B 站兜底记得住 cookie 需要 context；首页和 AI 页共用同一套补全线程/缓存。
        SongResolver.attach(this);
        ResolvingPlayback.completeInBackground(new ArrayList<>(queue),
                new ResolvingPlayback.Progress() {
                    @Override
                    public void onProgress(int done, int total) {
                        if (!alive() || statusLine == null) return;
                        statusLine.setText("正在补全曲库信息 " + done + "/" + total + "…");
                    }

                    @Override
                    public void onDone(List<Song> resolved) {
                        if (!alive()) return;
                        completing = false;
                        applyResolved(resolved);
                    }
                });
    }

    private void applyResolved(List<Song> resolved) {
        if (resolved == null || resolved.isEmpty() || resolved.size() != songs.size()) {
            completing = false;
            updateCompletionStatus();
            return;
        }
        songs.clear();
        songs.addAll(resolved);
        adapter.notifyDataSetChanged();
        AiLibraryStore.save(this, songs, currentSource, storedMessage);
        // 通知首页刷新并同步补全结果：AI 页和首页看的是同一份 AiLibraryStore。
        try {
            sendBroadcast(new android.content.Intent(MainActivity.ACTION_AI_RECOMMENDATION_READY)
                    .setPackage(getPackageName()));
        } catch (Exception ignored) {
        }
        updateCompletionStatus();
    }

    private void updateCompletionStatus() {
        if (statusLine == null) return;
        int pending = 0;
        for (Song song : songs) {
            if (!song.hasMid()) pending++;
        }
        if (songs.isEmpty()) {
            statusLine.setText("点上面的按钮，让 AI 助手按你的口味挑 20 首");
        } else if (pending == 0) {
            statusLine.setText("全部 " + songs.size() + " 首已补全曲库信息 · 点击即可播放");
        } else {
            statusLine.setText("有 " + pending + " 首没找到曲库匹配，点击时用音源直接搜索");
        }
    }

    private void playFrom(int position) {
        if (songs.isEmpty() || position < 0 || position >= songs.size()) return;
        Song song = songs.get(position);
        List<Song> queue = new ArrayList<>(songs);
        if (song.hasMid()) {
            ResolvingPlayback.playResilient(this, queue, position);
            toast("正在匹配 " + song.title + "…");
            return;
        }
        toast("这首歌还在补全曲库信息，稍等…");
        statusLine.setText("正在补全曲库信息，稍后即可播放…");
        ResolvingPlayback.play(this, queue, position);
        ResolvingPlayback.resolveQueue(queue, this::applyResolved);
    }

    // ---------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();
        if (providerLabel == null) return;
        renderHeader();
        // Coming back from the login page / another screen: refresh the stored list, silently
        // auto-complete pending songs, and if there is no list at all try a silent load once.
        if (!running && !completing) {
            renderStored();
            maybeAutoLoad();
        }
    }

    @Override
    protected void onDestroy() {
        // A hidden 豆包 run must not deliver into a dead page, and the hidden WebView was built
        // with this Activity's context, so it is torn down together with the page.
        if (isFinishing()) {
            DoubaoBackground.get().cancel();
            DoubaoBackground.get().releaseHost(this);
        }
        ExecutorService pool = executor;
        executor = null;
        if (pool != null) pool.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String text) {
        if (!alive()) return;
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
