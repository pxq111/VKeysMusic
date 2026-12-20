package com.vkeys.music;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 歌手主页（仿 QQ 音乐）：可左右滑动的写真集背景 + 独立圆形头像 + 热门歌曲列表。
 *
 * <p>头像与背景彻底分离：头像走 {@link ImageLoader#load} 的 512px 圆图缓存；背景写真走
 * {@link ImageLoader#loadLarge} 的 1280px 高清路径，绝不再把头像降像素当背景。写真由
 * {@link ArtistArtwork} 在 0.5 秒窗口内并发抓取，任意歌手都能进入。</p>
 */
public class ArtistActivity extends Activity {
    public static final String EXTRA_ARTIST = "artist";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;
    private ExecutorService artPool;
    private final List<Song> songs = new ArrayList<>();
    private SongAdapter adapter;
    private String artistName = "";
    private TextView status;
    private ProgressBar progress;
    private CoverImageView avatar;
    private ViewPager2 gallery;
    private LinearLayout dots;
    private final List<String> photos = new ArrayList<>();
    private PhotoAdapter photoAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_artist);
        executor = Executors.newSingleThreadExecutor();
        artPool = Executors.newFixedThreadPool(2);

        String requested = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_ARTIST);
        artistName = ArtistPages.cleanName(requested);
        if (artistName.isEmpty()) {
            finish();
            return;
        }

        findViewById(R.id.artistBack).setOnClickListener(v -> finish());
        avatar = findViewById(R.id.artistAvatar);
        avatar.setCornerRadiusDp(43f);
        avatar.setPlaceholder(artistName);
        avatar.setCircularPlaceholder(true);
        TextView name = findViewById(R.id.artistName);
        TextView meta = findViewById(R.id.artistMeta);
        status = findViewById(R.id.artistStatus);
        progress = findViewById(R.id.artistProgress);
        ListView list = findViewById(R.id.artistList);
        gallery = findViewById(R.id.artistGallery);
        dots = findViewById(R.id.artistDots);

        name.setText(artistName);
        meta.setText("歌手 · 热门歌曲");

        photoAdapter = new PhotoAdapter();
        gallery.setAdapter(photoAdapter);
        gallery.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateDots(position);
            }
        });

        loadArtwork();

        adapter = new SongAdapter(this, songs);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < songs.size()) {
                ResolvingPlayback.playResilient(this, songs, position);
            }
        });

        loadSongs();
    }

    /** Loads the avatar (small, circular) and the photo gallery (large, swipeable) separately. */
    private void loadArtwork() {
        final String query = artistName;
        artPool.execute(() -> {
            final ArtistArtwork.Bundle bundle = ArtistArtwork.fetch(query, artPool);
            if (bundle == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;

                // Avatar: a different image from the backdrop, always the small cached path.
                if (bundle.avatarRes != 0) {
                    avatar.setImageResource(bundle.avatarRes);
                } else if (!bundle.avatarUrl.isEmpty()) {
                    ImageLoader.load(bundle.avatarUrl, avatar);
                }

                // Backdrop gallery: full-size photos, swipeable. Keep the avatar out of the
                // gallery when possible so the two never look like the same downscaled picture.
                photos.clear();
                for (String url : bundle.backdrops) {
                    if (photos.size() >= 8) break;
                    if (url.equals(bundle.avatarUrl)) continue;
                    photos.add(url);
                }
                if (photos.isEmpty() && !bundle.avatarUrl.isEmpty()) {
                    photos.add(bundle.avatarUrl);
                }
                photoAdapter.notifyDataSetChanged();
                buildDots(photos.size());
                updateDots(0);
            });
        });
    }

    private void buildDots(int count) {
        dots.removeAllViews();
        for (int i = 0; i < count; i++) {
            View dot = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(6), dp(6));
            if (i > 0) lp.leftMargin = dp(6);
            dot.setLayoutParams(lp);
            dot.setBackgroundResource(R.drawable.bg_pager_dot);
            dots.addView(dot);
        }
        dots.setVisibility(count > 1 ? View.VISIBLE : View.GONE);
    }

    private void updateDots(int active) {
        for (int i = 0; i < dots.getChildCount(); i++) {
            dots.getChildAt(i).setBackgroundResource(
                    i == active ? R.drawable.bg_pager_dot_active : R.drawable.bg_pager_dot);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** ViewPager2 adapter: one full-size photo per page. */
    private final class PhotoAdapter extends RecyclerView.Adapter<PhotoAdapter.Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_artist_photo, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            ImageLoader.loadLarge(photos.get(position), holder.photo);
        }

        @Override
        public int getItemCount() {
            return photos.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView photo;

            Holder(View itemView) {
                super(itemView);
                photo = itemView.findViewById(R.id.artistPhoto);
            }
        }
    }

    private void loadSongs() {
        status.setVisibility(View.VISIBLE);
        status.setText("正在加载 " + artistName + " 的热门歌曲…");
        progress.setVisibility(View.VISIBLE);
        final String query = artistName;
        executor.execute(() -> {
            final List<Song> fetched = new ArrayList<>();
            String failure = "";
            try {
                List<Song> raw = ApiClient.search(query);
                String norm = ArtistPages.normalize(query);
                List<Song> matched = new ArrayList<>();
                if (raw != null) {
                    for (Song song : raw) {
                        if (song == null) continue;
                        if (ArtistPages.normalize(song.artist).contains(norm)) matched.add(song);
                    }
                }
                if (matched.isEmpty() && raw != null) matched = raw;
                Set<String> seen = new HashSet<>();
                for (Song song : matched) {
                    if (!seen.add(song.title + "|" + song.artist)) continue;
                    fetched.add(song);
                    if (fetched.size() >= 50) break;
                }
            } catch (Exception e) {
                failure = e.getMessage() == null ? "加载失败" : e.getMessage();
            }
            final String error = failure;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                progress.setVisibility(View.GONE);
                songs.clear();
                songs.addAll(fetched);
                adapter.notifyDataSetChanged();
                if (songs.isEmpty()) {
                    status.setText(error.isEmpty()
                            ? "暂时没有找到这位歌手的歌曲" : "加载失败，请检查网络后重试");
                } else {
                    status.setText("共 " + songs.size() + " 首");
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        if (executor != null) executor.shutdownNow();
        if (artPool != null) artPool.shutdownNow();
        super.onDestroy();
    }
}
