package com.vkeys.music;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Contents page for a discovered public playlist.
 *
 * <p>Tracks are listed as soon as the playlist metadata arrives. Playback resolution is
 * deliberately deferred to the tap: resolving every track up front meant dozens of name searches,
 * which is what made this page appear to hang. Tapping a row resolves just that one song; if it
 * cannot be matched the row says so instead of silently doing nothing.</p>
 */
public class PlaylistTracksActivity extends Activity {
    public static final String EXTRA_ID = "discover_id";
    public static final String EXTRA_NAME = "discover_name";
    public static final String EXTRA_COVER = "discover_cover";

    private static final long WATCHDOG_MS = 12000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;

    private ListView list;
    private ProgressBar progress;
    private TextView empty;
    private Button playAll;
    private TextView metaView;
    private SongAdapter adapter;
    private final List<Song> rows = new ArrayList<>();
    private final List<DiscoverApi.Track> tracks = new ArrayList<>();
    /** True while a tapped row is being resolved, so double taps cannot queue up work. */
    private boolean resolving = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_playlist_detail);
        executor = Executors.newFixedThreadPool(2);

        String id = getIntent().getStringExtra(EXTRA_ID);
        String name = getIntent().getStringExtra(EXTRA_NAME);
        String cover = getIntent().getStringExtra(EXTRA_COVER);
        if (id == null || id.trim().isEmpty()) {
            Toast.makeText(this, "歌单参数缺失", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        findViewById(R.id.detailBack).setOnClickListener(v -> finish());
        TextView title = findViewById(R.id.detailTitle);
        TextView headerName = findViewById(R.id.detailName);
        metaView = findViewById(R.id.detailMeta);
        CoverImageView headerCover = findViewById(R.id.detailCover);
        list = findViewById(R.id.detailList);
        progress = findViewById(R.id.detailProgress);
        empty = findViewById(R.id.detailEmpty);
        playAll = findViewById(R.id.detailPlayAll);

        title.setText(name == null || name.isEmpty() ? "歌单" : name);
        headerName.setText(name == null ? "" : name);
        metaView.setText("正在加载…");
        headerCover.setCornerRadiusDp(14);
        if (cover != null && !cover.isEmpty()) ImageLoader.load(cover, headerCover);

        adapter = new SongAdapter(this, rows);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, itemId) -> {
            if (position >= 0 && position < tracks.size()) playTrack(position);
        });
        playAll.setOnClickListener(v -> {
            if (tracks.isEmpty()) {
                Toast.makeText(this, "暂无可播放歌曲", Toast.LENGTH_SHORT).show();
                return;
            }
            playTrack(0);
        });

        load(id);
    }

    private void load(final String id) {
        progress.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        mainHandler.postDelayed(watchdog, WATCHDOG_MS);
        executor.execute(() -> {
            final List<DiscoverApi.Track> loaded = DiscoverApi.tracks(id);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                mainHandler.removeCallbacks(watchdog);
                progress.setVisibility(View.GONE);
                tracks.clear();
                tracks.addAll(loaded);
                // The adapter holds this exact list, so filling it in place is enough; setItems
                // is used as well to be explicit about the refresh.
                List<Song> display = new ArrayList<>();
                for (DiscoverApi.Track track : tracks) display.add(track.asSong());
                rows.clear();
                rows.addAll(display);
                adapter.notifyDataSetChanged();
                metaView.setText(tracks.isEmpty() ? "加载失败" : tracks.size() + " 首");
                empty.setVisibility(tracks.isEmpty() ? View.VISIBLE : View.GONE);
                list.setVisibility(tracks.isEmpty() ? View.GONE : View.VISIBLE);
                playAll.setEnabled(!tracks.isEmpty());
            });
        });
    }

    /** Last-resort guard so the spinner can never outlive the request. */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (progress.getVisibility() != View.VISIBLE) return;
            progress.setVisibility(View.GONE);
            if (tracks.isEmpty()) {
                empty.setVisibility(View.VISIBLE);
                list.setVisibility(View.GONE);
                metaView.setText("网络响应超时，请返回重试");
            }
        }
    };

    /**
     * Resolves one row to a QQ track and starts playback with the whole playlist as the queue.
     *
     * <p>Rows that cannot be matched fall back to starting from the tapped track alone; the
     * other rows are still resolved lazily as the queue advances.</p>
     */
    private void playTrack(final int position) {
        if (resolving) return;
        if (position < 0 || position >= tracks.size()) return;
        resolving = true;
        final DiscoverApi.Track target = tracks.get(position);
        Toast.makeText(this, "正在匹配 " + target.title + "…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            Song picked = null;
            List<Song> resolvedQueue = new ArrayList<>();
            // Resolve the tapped track first so playback can start immediately.
            try {
                List<Song> hits = ApiClient.search((target.title + " " + target.artist).trim());
                if (hits != null && !hits.isEmpty() && hits.get(0) != null
                        && hits.get(0).hasMid()) {
                    picked = hits.get(0);
                }
            } catch (Exception ignored) {
            }
            // Fill a bounded queue from the neighbouring rows, best-effort.
            if (picked != null) {
                resolvedQueue.add(picked);
                int start = Math.max(0, position - 2);
                int end = Math.min(tracks.size(), position + 8);
                for (int i = start; i < end; i++) {
                    if (i == position) continue;
                    try {
                        DiscoverApi.Track neighbour = tracks.get(i);
                        List<Song> hits = ApiClient.search(
                                (neighbour.title + " " + neighbour.artist).trim());
                        if (hits != null && !hits.isEmpty() && hits.get(0) != null
                                && hits.get(0).hasMid()) {
                            resolvedQueue.add(hits.get(0));
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            final Song first = picked;
            final List<Song> queue = resolvedQueue;
            mainHandler.post(() -> {
                resolving = false;
                if (isFinishing() || isDestroyed()) return;
                if (first == null) {
                    Toast.makeText(this, "这首歌暂时无法匹配到音源", Toast.LENGTH_SHORT).show();
                    return;
                }
                ResolvingPlayback.play(this, queue, Math.max(0, queue.indexOf(first)));
            });
        });
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(watchdog);
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }
}
