package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地音乐: everything downloaded into {@code Download/VKeys/}, playable without any network.
 *
 * <p>This replaces the old "发现" page. That page showed a grid of public playlists, which
 * overlapped the chart tab closely enough that the two looked like two copies of one feature. The
 * bottom bar slot is now spent on something the app could not otherwise offer: the songs the user
 * saved, playable offline.</p>
 *
 * <p>Playback never touches the resolver. A local file has a real path (or a content URI), and
 * {@link Song#isLocalFile()} marks it, so the queue goes straight to the player and the source pool
 * is skipped entirely.</p>
 */
public class DiscoverActivity extends Activity {
    /** Scanning is fast, but never run it on the main thread: metadata reads touch the disk. */
    private static final long SCAN_TIMEOUT_MS = 6000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;

    private RecyclerView list;
    private ProgressBar progress;
    private View emptyState;
    private TextView emptyHint;
    private LocalAdapter adapter;
    /** 管理模式下点击歌曲行是删除而不是播放。 */
    private boolean managing;
    private TextView manageButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_discover);
        ScreenSize.adaptBottomDock(this);
        // The loader needs a context to open content:// artwork for downloaded songs.
        ImageLoader.attachContext(this);
        executor = Executors.newSingleThreadExecutor();
        findViews();
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new LocalAdapter();
        list.setAdapter(adapter);
        list.setItemAnimator(null);
        findViewById(R.id.discoverRetry).setOnClickListener(v -> load());
        TabNav.hideBack(this, R.id.discoverBack);
        TabNav.bind(this, TabNav.LOCAL);
        load();
    }

    private void findViews() {
        View back = findViewById(R.id.discoverBack);
        if (back != null) back.setOnClickListener(v -> finish());
        list = findViewById(R.id.discoverGrid);
        progress = findViewById(R.id.discoverProgress);
        emptyState = findViewById(R.id.discoverEmpty);
        emptyHint = findViewById(R.id.discoverEmptyHint);
        manageButton = findViewById(R.id.discoverManage);
        if (manageButton != null) manageButton.setOnClickListener(v -> toggleManage());
    }

    /** 「管理」/「完成」：切换删除模式，管理模式下点歌行是删除。 */
    private void toggleManage() {
        managing = !managing;
        if (manageButton != null) manageButton.setText(managing ? "完成" : "管理");
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void confirmDelete(final LocalLibrary.Entry entry) {
        AppDialog.danger(this, "删除本地歌曲", "确定删除「" + entry.song.title + "」？\n文件会从本机移除，不可撤销。",
                "删除", () -> {
                    boolean ok = LocalLibrary.delete(this, entry);
                    Toast.makeText(this, ok ? "已删除" : "删除失败（文件不存在或系统拒绝）",
                            Toast.LENGTH_SHORT).show();
                    load();
                });
    }

    /** Re-scans the folder. Cheap enough to run on every resume, which keeps the list truthful. */
    private void load() {
        if (isFinishing() || isDestroyed()) return;
        progress.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        list.setVisibility(View.INVISIBLE);
        mainHandler.postDelayed(watchdog, SCAN_TIMEOUT_MS);
        executor.execute(() -> {
            List<LocalLibrary.Entry> found;
            try {
                found = LocalLibrary.scan(this);
            } catch (Exception e) {
                android.util.Log.w("VKeysLocal", "scan failed", e);
                found = new ArrayList<>();
            }
            final List<LocalLibrary.Entry> result = found;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                mainHandler.removeCallbacks(watchdog);
                applyResult(result);
            });
        });
    }

    /** Guarantees the spinner always terminates, whatever the storage layer does. */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (progress.getVisibility() != View.VISIBLE) return;
            progress.setVisibility(View.GONE);
            if (adapter.getItemCount() > 0) {
                list.setVisibility(View.VISIBLE);
                return;
            }
            showEmpty();
        }
    };

    private void applyResult(List<LocalLibrary.Entry> result) {
        progress.setVisibility(View.GONE);
        if (result.isEmpty()) {
            showEmpty();
            return;
        }
        list.setVisibility(View.VISIBLE);
        emptyState.setVisibility(View.GONE);
        adapter.submit(result);
    }

    private void showEmpty() {
        emptyState.setVisibility(View.VISIBLE);
        list.setVisibility(View.GONE);
        emptyHint.setText("在播放页点下载按钮，\n歌曲就会出现在这里");
    }

    /** Plays the tapped file, with the rest of the folder as the queue. */
    private void play(int position) {
        List<LocalLibrary.Entry> entries = adapter.items;
        if (entries.isEmpty()) return;
        if (position < 0 || position >= entries.size()) return;
        List<Song> queue = new ArrayList<>();
        for (LocalLibrary.Entry entry : entries) queue.add(entry.song);
        PlaybackLauncher.play(this, queue, position);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // A download finished while the user was in the player must appear on return.
        if (adapter != null) load();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(watchdog);
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }

    private final class LocalAdapter extends RecyclerView.Adapter<LocalAdapter.Holder> {
        private final List<LocalLibrary.Entry> items = new ArrayList<>();

        void submit(List<LocalLibrary.Entry> next) {
            items.clear();
            if (next != null) items.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            // item_home_song, not item_song: only this row carries a cover, and the holder below
            // looks up its ids. Inflating the other layout resolved every findViewById to null
            // and the first bind threw on the main thread, which is what made the page crash.
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_home_song, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            LocalLibrary.Entry entry = items.get(position);
            Song song = entry.song;
            holder.title.setText(song.title);
            holder.artist.setText(song.artist);
            holder.tag.setVisibility(View.VISIBLE);
            if (managing) {
                holder.tag.setText("删除");
                holder.tag.setTextColor(ThemeColors.accent(DiscoverActivity.this));
                holder.itemView.setOnClickListener(v -> confirmDelete(entry));
            } else {
                holder.tag.setText(LocalLibrary.sizeLabel(entry.sizeBytes));
                holder.tag.setTextColor(getColor(R.color.text_muted));
                holder.itemView.setOnClickListener(v -> play(holder.getBindingAdapterPosition()));
            }
            // The sidecar JPEG saved next to the audio is the song's real cover; only a file with
            // no cover falls back to the generated photo.
            holder.cover.setPlaceholderPhoto(Photos.bySeed(song.title, Photos.PLACEHOLDERS));
            holder.cover.setPlaceholder(song.title);
            ImageLoader.load(song.cover, holder.cover);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final CoverImageView cover;
            final TextView title;
            final TextView artist;
            final TextView tag;

            Holder(View itemView) {
                super(itemView);
                // These ids belong to item_home_song.xml; the two must be kept in sync.
                cover = itemView.findViewById(R.id.rowCover);
                title = itemView.findViewById(R.id.rowTitle);
                artist = itemView.findViewById(R.id.rowArtist);
                tag = itemView.findViewById(R.id.rowTag);
                // No favourite affordance for a bare file: it has no catalogue identity to store,
                // and a heart that cannot persist would be a lie.
                View favorite = itemView.findViewById(R.id.rowFavorite);
                if (favorite != null) favorite.setVisibility(View.GONE);
            }
        }
    }
}
