package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Detail page for the local playlists of the 我的歌单 tab.
 *
 * <p>Two sources share this screen:</p>
 * <ul>
 *   <li>{@link #EXTRA_PLAYLIST_ID} = {@code liked} - the fixed "我喜欢的音乐" entry. Its tracks
 *       are read live from {@link Favorites}, so un-hearting a song in the player is reflected
 *       as soon as the page resumes. This entry cannot be deleted.</li>
 *   <li>any other id - a playlist created on this device and stored in {@link PlaylistStore};
 *       it can be renamed (implicitly, by creating a new one) or deleted here.</li>
 * </ul>
 *
 * <p>All reads happen on the UI thread on purpose: the store is a small JSON blob in
 * SharedPreferences and every call is a single committed read, which is far cheaper than the
 * thread hop and the lifecycle races an async load would introduce.</p>
 */
public class PlaylistDetailActivity extends Activity {
    public static final String EXTRA_PLAYLIST_ID = "playlist_id";
    /** The fixed favourites entry; it is not stored in {@link PlaylistStore}. */
    public static final String LIKED_ID = "liked";

    private PlaylistStore store;
    private String playlistId;
    private String playlistName = "";
    private boolean liked;

    private TextView name;
    private TextView meta;
    private TextView emptyHint;
    private CoverImageView cover;
    private ListView list;
    private Button playAll;
    private SongAdapter adapter;
    private final List<Song> songs = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_playlist);
        store = new PlaylistStore(this);
        playlistId = getIntent().getStringExtra(EXTRA_PLAYLIST_ID);
        liked = LIKED_ID.equals(playlistId);

        ImageButton back = findViewById(R.id.backButton);
        ImageButton delete = findViewById(R.id.deleteButton);
        name = findViewById(R.id.playlistName);
        meta = findViewById(R.id.playlistMeta);
        cover = findViewById(R.id.playlistCover);
        list = findViewById(R.id.songList);
        playAll = findViewById(R.id.playAllButton);
        emptyHint = findViewById(R.id.playlistEmpty);

        back.setOnClickListener(v -> finish());
        delete.setOnClickListener(v -> confirmDelete());
        cover.setCornerRadiusDp(12);

        adapter = new SongAdapter(this, songs);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id1) -> {
            if (position < 0 || position >= songs.size()) return;
            ResolvingPlayback.playResilient(this, new ArrayList<>(songs), position);
        });
        list.setOnItemLongClickListener((parent, view, position, id1) -> {
            // Long-press to un-heart (favourites) or to remove one track (local playlists).
            if (position < 0 || position >= songs.size()) return false;
            if (liked) confirmUnfavorite(songs.get(position));
            else confirmRemoveSong(songs.get(position));
            return true;
        });
        playAll.setOnClickListener(v -> {
            if (!songs.isEmpty()) ResolvingPlayback.play(this, new ArrayList<>(songs), 0);
        });

        // The favourites entry is a live view of the hearts; it is never stored, never deleted.
        delete.setVisibility(liked ? View.GONE : View.VISIBLE);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Hearts can be toggled in the player while this page is paused.
        render();
    }

    /** Loads the current tracks for this page and refreshes every visible element. */
    private void render() {
        songs.clear();
        if (liked) {
            playlistName = "我喜欢的音乐";
            for (Favorites.Entry entry : Favorites.list(this)) {
                songs.add(new Song("", entry.mid, entry.title, entry.artist, "", entry.cover, "",
                        entry.durationSec));
            }
        } else {
            Playlist playlist = store.find(playlistId);
            if (playlist == null) {
                Toast.makeText(this, "歌单不存在或已删除", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            playlistName = playlist.name;
            songs.addAll(playlist.songs);
        }
        adapter.notifyDataSetChanged();

        name.setText(playlistName);
        String count = songs.isEmpty() ? "空歌单" : songs.size() + " 首";
        meta.setText(count + (liked ? " · 红心收藏" : " · 本地歌单"));

        String artwork = "";
        for (Song song : songs) {
            if (!song.cover.isEmpty()) {
                artwork = song.cover;
                break;
            }
        }
        ImageLoader.load(artwork, cover);

        boolean hasItems = !songs.isEmpty();
        list.setVisibility(hasItems ? View.VISIBLE : View.GONE);
        emptyHint.setVisibility(hasItems ? View.GONE : View.VISIBLE);
        if (!hasItems) {
            emptyHint.setText(liked
                    ? "还没有红心收藏\n在播放页点右上角的心形即可收藏"
                    : "这个歌单还没有歌曲\n在播放页点更多 → 加入歌单，或在搜索页长按歌曲");
        }
        playAll.setEnabled(hasItems);
        playAll.setAlpha(hasItems ? 1f : 0.45f);
    }

    /** Long-press on a favourite: un-heart it, which removes it from 我喜欢的音乐. */
    private void confirmUnfavorite(final Song song) {
        new AlertDialog.Builder(this)
                .setTitle("取消收藏")
                .setMessage("将「" + song.title + "」移出我喜欢的音乐？")
                .setNegativeButton("取消", null)
                .setPositiveButton("取消收藏", (dialog, which) -> {
                    if (Favorites.isFavorite(this, song)) Favorites.toggle(this, song);
                    render();
                })
                .show();
    }

    /** Long-press on a track: remove it from this local playlist. */
    private void confirmRemoveSong(final Song song) {
        new AlertDialog.Builder(this)
                .setTitle("移出歌单")
                .setMessage("从「" + playlistName + "」中移除「" + song.title + "」？")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除", (dialog, which) -> {
                    store.removeSong(playlistId, song);
                    render();
                })
                .show();
    }

    private void confirmDelete() {
        if (liked) return;
        new AlertDialog.Builder(this)
                .setTitle("删除歌单")
                .setMessage("确定删除本地歌单「" + playlistName + "」？该操作不可撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    store.delete(playlistId);
                    Toast.makeText(this, "已删除歌单", Toast.LENGTH_SHORT).show();
                    finish();
                })
                .show();
    }
}
