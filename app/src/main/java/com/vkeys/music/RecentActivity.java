package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Recently played page: the listening history, newest first.
 *
 * <p>Entries are recorded by {@link PlaybackService} when a song actually begins playing, so the
 * list reflects real playback rather than taps. Clearing is destructive and therefore confirmed
 * once.</p>
 */
public class RecentActivity extends Activity {
    private ListView list;
    private TextView count;
    private TextView empty;
    private SongAdapter adapter;
    private final List<Song> songs = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_recent);

        findViewById(R.id.backButton).setOnClickListener(v -> finish());

        list = findViewById(R.id.recentList);
        count = findViewById(R.id.recentCount);
        empty = findViewById(R.id.recentEmpty);

        adapter = new SongAdapter(this, songs);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= songs.size()) return;
            ResolvingPlayback.playResilient(this, new ArrayList<>(songs), position);
        });

        findViewById(R.id.recentClear).setOnClickListener(v -> confirmClear());
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // A track may have started while this page was in the background.
        render();
    }

    private void render() {
        songs.clear();
        for (RecentStore.Entry entry : RecentStore.list(this)) songs.add(entry.asSong());
        adapter.notifyDataSetChanged();
        boolean hasItems = !songs.isEmpty();
        count.setText(hasItems ? songs.size() + " 首 · 按播放时间倒序" : "");
        list.setVisibility(hasItems ? View.VISIBLE : View.GONE);
        empty.setVisibility(hasItems ? View.GONE : View.VISIBLE);
        findViewById(R.id.recentClear).setEnabled(hasItems);
        findViewById(R.id.recentClear).setAlpha(hasItems ? 1f : 0.4f);
    }

    private void confirmClear() {
        if (songs.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("清空播放记录")
                .setMessage("确定清空最近播放记录？该操作不可撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    RecentStore.clear(this);
                    render();
                })
                .show();
    }
}
