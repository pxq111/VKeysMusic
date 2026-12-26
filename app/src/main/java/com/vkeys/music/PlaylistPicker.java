package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * "Add to playlist" sheet shared by every screen that lists songs.
 *
 * <p>It offers the device's own playlists (newest first) plus a "新建歌单并添加" row, so a song
 * can always be filed without leaving the list. Everything is local: {@link PlaylistStore} for
 * the playlists, no network at all.</p>
 */
final class PlaylistPicker {
    private PlaylistPicker() {
    }

    static void show(final Activity activity, final Song song) {
        if (activity == null || song == null) return;
        final PlaylistStore store = new PlaylistStore(activity);
        final AppDialog.Sheet sheet = AppDialog.sheet(activity, "加入歌单",
                "把「" + song.title + "」加入：");
        if (sheet == null) return;

        TextView create = AppDialog.sheetRow(activity, "新建歌单并添加", true);
        create.setOnClickListener(v -> {
            sheet.dismiss();
            promptNewName(activity, store, song);
        });
        sheet.rows.addView(create);

        for (final Playlist playlist : store.getAll()) {
            String label = playlist.name
                    + (playlist.songs.isEmpty() ? "  ·  空" : "  ·  " + playlist.songs.size() + " 首");
            TextView view = AppDialog.sheetRow(activity, label, false);
            view.setOnClickListener(v -> {
                boolean added = store.addSong(playlist.id, song);
                Toast.makeText(activity, added ? "已加入「" + playlist.name + "」"
                        : "「" + playlist.name + "」里已经有这首歌了", Toast.LENGTH_SHORT).show();
                sheet.dismiss();
            });
            sheet.rows.addView(view);
        }
    }

    /** Name prompt for the "新建歌单并添加" row. */
    private static void promptNewName(final Activity activity, final PlaylistStore store,
                                      final Song song) {
        AppDialog.prompt(activity, "新建歌单", null, "歌单名称", "创建并添加", 40, name -> {
            Playlist created = store.create(name);
            if (created == null) return;
            store.addSong(created.id, song);
            Toast.makeText(activity, "已加入「" + created.name + "」",
                    Toast.LENGTH_SHORT).show();
        });
    }
}
