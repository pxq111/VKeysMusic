package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Discover page: a grid of public playlists.
 *
 * <p>Data comes from {@link DiscoverApi}. Every failure mode ends in a visible, retryable state
 * ("歌单加载失败" + a retry button) instead of an empty grid, and a partial result still renders:
 * one dead playlist id must not hide the rest.</p>
 */
public class DiscoverActivity extends Activity {
    /** Hard stop for the spinner, slightly above {@code DiscoverApi}'s own batch deadline. */
    private static final long WATCHDOG_MS = 12000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;

    private RecyclerView grid;
    private ProgressBar progress;
    private View emptyState;
    private TextView emptyHint;
    private GridAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_discover);
        executor = Executors.newSingleThreadExecutor();
        findViews();
        grid.setLayoutManager(new GridLayoutManager(this, 2));
        adapter = new GridAdapter();
        grid.setAdapter(adapter);
        grid.setItemAnimator(null);
        findViewById(R.id.discoverRetry).setOnClickListener(v -> load());
        load();
    }

    private void findViews() {
        View back = findViewById(R.id.discoverBack);
        if (back != null) back.setOnClickListener(v -> finish());
        grid = findViewById(R.id.discoverGrid);
        progress = findViewById(R.id.discoverProgress);
        emptyState = findViewById(R.id.discoverEmpty);
        emptyHint = findViewById(R.id.discoverEmptyHint);
    }

    private void load() {
        progress.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        grid.setVisibility(View.INVISIBLE);
        // Watchdog: even if a socket hangs beneath every timeout, the spinner is dismissed and
        // the retry button appears. A UI that never leaves Loading is worse than a failed load.
        mainHandler.postDelayed(watchdog, WATCHDOG_MS);
        executor.execute(() -> {
            List<DiscoverApi.Playlist> playlists = new ArrayList<>();
            String failure = null;
            try {
                playlists = DiscoverApi.load();
            } catch (Exception e) {
                failure = e.getMessage();
            }
            final List<DiscoverApi.Playlist> result = playlists;
            final String error = failure;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                mainHandler.removeCallbacks(watchdog);
                applyResult(result, error);
            });
        });
    }

    /** Guarantees the Loading state always terminates, whatever the network does. */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (progress.getVisibility() != View.VISIBLE) return;
            if (adapter != null && adapter.getItemCount() > 0) {
                progress.setVisibility(View.GONE);
                grid.setVisibility(View.VISIBLE);
                return;
            }
            progress.setVisibility(View.GONE);
            emptyState.setVisibility(View.VISIBLE);
            grid.setVisibility(View.GONE);
            emptyHint.setText("网络响应超时，请重试");
        }
    };

    /** Single place that renders the outcome, so every path clears the spinner. */
    private void applyResult(List<DiscoverApi.Playlist> result, String error) {
        progress.setVisibility(View.GONE);
        if (result.isEmpty()) {
            emptyState.setVisibility(View.VISIBLE);
            grid.setVisibility(View.GONE);
            emptyHint.setText(error == null || error.isEmpty()
                    ? "加载失败，请重试" : error);
            return;
        }
        grid.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        adapter.submit(result);
    }

    /**
     * Opens the playlist contents page.
     *
     * <p>The track list is loaded by {@link PlaylistTracksActivity} itself, so the tap lands on a
     * real screen immediately instead of waiting for network work first (which is what made the
     * card look unresponsive).</p>
     */
    private void openPlaylist(DiscoverApi.Playlist playlist) {
        Intent intent = new Intent(this, PlaylistTracksActivity.class);
        intent.putExtra(PlaylistTracksActivity.EXTRA_ID, playlist.id);
        intent.putExtra(PlaylistTracksActivity.EXTRA_NAME, playlist.name);
        intent.putExtra(PlaylistTracksActivity.EXTRA_COVER, playlist.cover);
        startActivity(intent);
    }

    @Override
    protected void onDestroy() {
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }

    private final class GridAdapter extends RecyclerView.Adapter<GridAdapter.Holder> {
        private final List<DiscoverApi.Playlist> items = new ArrayList<>();

        void submit(List<DiscoverApi.Playlist> next) {
            items.clear();
            if (next != null) items.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_discover_playlist, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            DiscoverApi.Playlist playlist = items.get(position);
            // Floating cards need a gap for their shadow to read on the grey canvas.
            ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) holder.itemView.getLayoutParams();
            int gap = Math.round(5 * holder.itemView.getResources()
                    .getDisplayMetrics().density);
            if (lp.leftMargin != gap || lp.rightMargin != gap
                    || lp.topMargin != gap || lp.bottomMargin != gap) {
                lp.leftMargin = gap;
                lp.rightMargin = gap;
                lp.topMargin = gap;
                lp.bottomMargin = gap;
                holder.itemView.setLayoutParams(lp);
            }
            holder.name.setText(playlist.name);
            StringBuilder meta = new StringBuilder();
            if (playlist.trackCount > 0) meta.append(playlist.trackCount).append(" 首");
            if (!playlist.creator.isEmpty()) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(playlist.creator);
            }
            holder.meta.setText(meta.toString());
            ImageLoader.load(playlist.cover, holder.cover);
            holder.itemView.setOnClickListener(v -> openPlaylist(playlist));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final CoverImageView cover;
            final TextView name;
            final TextView meta;

            Holder(View itemView) {
                super(itemView);
                cover = itemView.findViewById(R.id.plCover);
                name = itemView.findViewById(R.id.plName);
                meta = itemView.findViewById(R.id.plMeta);
            }
        }
    }
}
