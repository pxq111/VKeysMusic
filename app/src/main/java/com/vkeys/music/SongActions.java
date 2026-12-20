package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 长按歌曲的统一操作菜单（应用内卡片风格，不用系统 AlertDialog）。
 *
 * <p>四个动作：加入歌单 / 下一首播放 / 查看歌手主页 / 分享。调用方只传 Activity 和 Song，
 * 歌单详情里已有的"从歌单删除"属于该页面特有逻辑，不放进这里。</p>
 */
final class SongActions {
    private SongActions() {
    }

    static void show(final Activity activity, final Song song) {
        if (activity == null || song == null || activity.isFinishing()) return;
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog);
        box.setPadding(dp(activity, 18), dp(activity, 18), dp(activity, 18), dp(activity, 8));

        TextView title = new TextView(activity);
        title.setText(song.title);
        title.setTextSize(17);
        title.setTextColor(activity.getColor(R.color.text_primary));
        title.setPadding(0, 0, 0, dp(activity, 4));
        box.addView(title);
        TextView sub = new TextView(activity);
        sub.setText(song.artist == null || song.artist.isEmpty() ? "未知歌手" : song.artist);
        sub.setTextSize(12);
        sub.setTextColor(activity.getColor(R.color.text_muted));
        sub.setPadding(0, 0, 0, dp(activity, 12));
        box.addView(sub);

        addRow(activity, box, "加入歌单", R.drawable.ic_playlist, v -> {
            dialog.dismiss();
            PlaylistPicker.show(activity, song);
        });
        addRow(activity, box, "下一首播放", R.drawable.ic_next, v -> {
            dialog.dismiss();
            String json = Song.encodeList(java.util.Collections.singletonList(song));
            Intent intent = new Intent(activity, PlaybackService.class)
                    .setAction(PlaybackService.ACTION_PLAY_NEXT)
                    .putExtra(PlaybackService.EXTRA_QUEUE_JSON, json);
            try {
                activity.startService(intent);
                Toast.makeText(activity, "已插到下一首", Toast.LENGTH_SHORT).show();
            } catch (Exception ignored) {
            }
        });
        addRow(activity, box, "查看歌手主页", R.drawable.ic_music_note, v -> {
            dialog.dismiss();
            ArtistPages.open(activity, song.artist);
        });
        addRow(activity, box, "分享歌曲", R.drawable.ic_search, v -> {
            dialog.dismiss();
            String text = song.title + " - " + song.artist;
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, text);
            try {
                activity.startActivity(Intent.createChooser(share, "分享歌曲"));
            } catch (Exception ignored) {
            }
        });

        TextView cancel = new TextView(activity);
        cancel.setText("取消");
        cancel.setTextSize(14);
        cancel.setTextColor(activity.getColor(R.color.text_secondary));
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(activity, 10), 0, dp(activity, 10));
        cancel.setOnClickListener(v -> dialog.dismiss());
        box.addView(cancel);

        dialog.setContentView(box);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0.62f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.86f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            window.setAttributes(params);
        }
    }

    private static void addRow(Activity activity, LinearLayout box, String label, int icon,
                               View.OnClickListener click) {
        TextView row = new TextView(activity);
        row.setText(label);
        row.setTextSize(14);
        row.setTextColor(activity.getColor(R.color.text_primary));
        row.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
        row.setCompoundDrawablePadding(dp(activity, 12));
        row.setPadding(dp(activity, 12), dp(activity, 13), dp(activity, 12), dp(activity, 13));
        row.setBackgroundResource(R.drawable.bg_font_row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(activity, 6);
        row.setLayoutParams(lp);
        row.setOnClickListener(click);
        box.addView(row);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
