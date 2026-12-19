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
 * <p>只对内置了真实写真/头像的知名歌手开放（由 {@link ArtistPages#open} 判断），
 * 其他歌手仍然回落到全网搜索。歌曲通过曲库搜索该歌手名后按歌手名过滤得到。</p>
 */
public class ArtistActivity extends Activity {
    public static final String EXTRA_ARTIST = "artist";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;
    private final List<Song> songs = new ArrayList<>();
    private SongAdapter adapter;
    private String artistName = "";
    private TextView status;
    private ProgressBar progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_artist);
        executor = Executors.newSingleThreadExecutor();

        String requested = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_ARTIST);
        final Curated.Artist artist = ArtistPages.findArtist(requested);
        if (artist == null) {
            finish();
            return;
        }
        artistName = artist.name;

        findViewById(R.id.artistBack).setOnClickListener(v -> finish());
        CoverImageView backdrop = findViewById(R.id.artistBg);
        backdrop.setCornerRadiusDp(0f);
        CoverImageView avatar = findViewById(R.id.artistAvatar);
        TextView name = findViewById(R.id.artistName);
        TextView meta = findViewById(R.id.artistMeta);
        status = findViewById(R.id.artistStatus);
        progress = findViewById(R.id.artistProgress);
        ListView list = findViewById(R.id.artistList);

        name.setText(artist.name);
        meta.setText("歌手 · 热门歌曲");
        avatar.setCornerRadiusDp(43f);
        if (artist.portraitRes != 0) {
            applyBlurredBackdrop(backdrop, artist.portraitRes);
            avatar.setImageResource(artist.portraitRes);
        } else if (artist.cover != null && !artist.cover.isEmpty()) {
            ImageLoader.load(artist.cover, backdrop);
            ImageLoader.load(artist.cover, avatar);
        }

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
     * Upscales a tiny copy of the portrait into a smooth blurred backdrop: the packaged photos
     * are ~300px, so stretching the original would look pixelated, while a 12px -> 300px
     * bilinear upscale reads as a deliberate soft blur behind the header.
     */
    private void applyBlurredBackdrop(CoverImageView view, int resId) {
        try {
            Bitmap src = BitmapFactory.decodeResource(getResources(), resId);
            if (src == null) return;
            Bitmap tiny = Bitmap.createScaledBitmap(src, 12, 12, true);
            Bitmap blurred = Bitmap.createScaledBitmap(tiny, 300, 300, true);
            view.setImageBitmap(blurred);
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
        super.onDestroy();
    }
}
