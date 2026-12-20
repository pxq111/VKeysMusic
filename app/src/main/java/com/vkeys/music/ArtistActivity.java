package com.vkeys.music;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 歌手主页（仿 QQ 音乐）：模糊写真背景 + 圆形头像 + 歌手名 + 热门歌曲列表。
 *
 * <p>任意歌手都可进入。背景/头像由 {@link ArtistArtwork} 并发从网易云/QQ 音乐抓取，
 * 内置写真只是零延迟的优先路径。歌曲通过曲库搜索该歌手名后按歌手名过滤得到。</p>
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
    private CoverImageView backdrop;
    private CoverImageView avatar;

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
        backdrop = findViewById(R.id.artistBg);
        backdrop.setCornerRadiusDp(0f);
        avatar = findViewById(R.id.artistAvatar);
        TextView name = findViewById(R.id.artistName);
        TextView meta = findViewById(R.id.artistMeta);
        status = findViewById(R.id.artistStatus);
        progress = findViewById(R.id.artistProgress);
        ListView list = findViewById(R.id.artistList);

        name.setText(artistName);
        meta.setText("歌手 · 热门歌曲");
        avatar.setCornerRadiusDp(43f);
        avatar.setPlaceholder(artistName);
        avatar.setCircularPlaceholder(true);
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

    /**
     * Loads the artist artwork: a packaged portrait for the famous few (instant), otherwise
     * {@link ArtistArtwork} races Netease/QQ image sources in the background and the first
     * valid image is applied to both the blurred backdrop and the circular avatar.
     */
    private void loadArtwork() {
        final String query = artistName;
        artPool.execute(() -> {
            final ArtistArtwork.Art art = ArtistArtwork.fetch(query, artPool);
            if (art == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (art.resId != 0) {
                    avatar.setImageResource(art.resId);
                    applyBlurredBackdrop(art.resId);
                } else if (!art.url.isEmpty()) {
                    ImageLoader.load(art.url, avatar);
                    applyBlurredBackdrop(art.url);
                }
            });
        });
    }

    /** Blurs an image into the header backdrop via a tiny downscale/upscale (no RenderScript). */
    private void applyBlurredBackdrop(int resId) {
        try {
            Bitmap src = BitmapFactory.decodeResource(getResources(), resId);
            if (src != null) setBlurred(src);
        } catch (Exception ignored) {
        }
    }

    private void applyBlurredBackdrop(String url) {
        ImageLoader.loadInto(url, null, new ImageLoader.Callback() {
            @Override
            public void onBitmap(Bitmap bitmap) {
                if (bitmap == null || isFinishing() || isDestroyed()) return;
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed()) setBlurred(bitmap);
                });
            }
        });
    }

    private void setBlurred(Bitmap src) {
        try {
            Bitmap tiny = Bitmap.createScaledBitmap(src, 12, 12, true);
            Bitmap blurred = Bitmap.createScaledBitmap(tiny, 300, 300, true);
            backdrop.setImageBitmap(blurred);
        } catch (Exception ignored) {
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
                // If the catalogue returned nothing tagged with this name, keep the raw search
                // instead of showing an empty page.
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
