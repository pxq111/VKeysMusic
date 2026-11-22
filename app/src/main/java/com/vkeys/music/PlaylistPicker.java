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
        int pad = dp(activity, 16);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, dp(activity, 4), pad, dp(activity, 4));

        TextView caption = new TextView(activity);
        caption.setText("把「" + song.title + "」加入：");
        caption.setTextColor(activity.getColor(R.color.text_secondary));
        caption.setTextSize(12);
        caption.setPadding(0, 0, 0, dp(activity, 10));
        box.addView(caption);

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setNegativeButton("取消", null)
                .create();

        TextView create = row(activity, "新建歌单并添加", true);
        create.setOnClickListener(v -> {
            dialog.dismiss();
            promptNewName(activity, store, song);
        });
        box.addView(create, rowParams(activity));

        for (final Playlist playlist : store.getAll()) {
            String label = playlist.name
                    + (playlist.songs.isEmpty() ? "  ·  空" : "  ·  " + playlist.songs.size() + " 首");
            TextView view = row(activity, label, false);
            view.setOnClickListener(v -> {
                boolean added = store.addSong(playlist.id, song);
                Toast.makeText(activity, added ? "已加入「" + playlist.name + "」"
                        : "「" + playlist.name + "」里已经有这首歌了", Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            });
            box.addView(view, rowParams(activity));
        }

        dialog.setView(box);
        dialog.show();
    }

    /** Name prompt for the "新建歌单并添加" row. */
    private static void promptNewName(final Activity activity, final PlaylistStore store,
                                      final Song song) {
        int pad = dp(activity, 20);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, dp(activity, 4), pad, 0);

        final EditText input = new EditText(activity);
        input.setHint("歌单名称");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        input.setTextColor(activity.getColor(R.color.text_primary));
        input.setHintTextColor(activity.getColor(R.color.text_muted));
        input.setBackgroundResource(R.drawable.bg_edittext);
        input.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12),
                dp(activity, 10));
        input.setTextSize(13);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("新建歌单")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("创建并添加", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        input.setError("请输入歌单名称");
                        return;
                    }
                    Playlist created = store.create(name);
                    if (created == null) return;
                    store.addSong(created.id, song);
                    dialog.dismiss();
                    Toast.makeText(activity, "已加入「" + created.name + "」",
                            Toast.LENGTH_SHORT).show();
                }));
        dialog.show();
    }

    private static TextView row(Activity activity, String text, boolean accent) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(14);
        view.setPadding(dp(activity, 14), dp(activity, 13), dp(activity, 14),
                dp(activity, 13));
        view.setTextColor(activity.getColor(accent ? R.color.accent : R.color.text_primary));
        view.setBackgroundResource(R.drawable.bg_tile_ripple);
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private static LinearLayout.LayoutParams rowParams(Activity activity) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(activity, 6);
        return lp;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
