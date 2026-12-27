package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** 播放页「更多」里的高潮铃声工坊：副歌/高潮快捷选段 + 微调起点与 15/30 秒时长 + 生成 M4A + 一键设为铃声。 */
final class RingtoneDialog {
    private RingtoneDialog() { }

    static void show(final Activity act, final Song song) {
        if (act == null || song == null) {
            if (act != null) Toast.makeText(act, "先播放一首歌再制作铃声", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(act, 20);
        root.setPadding(pad, dp(act, 18), pad, dp(act, 14));

        TextView title = text(act, "高潮铃声工坊", 17, R.color.text_primary, true);
        root.addView(title);
        TextView sub = text(act, song.title + " · " + song.artist, 12, R.color.text_muted, false);
        sub.setPadding(0, dp(act, 4), 0, dp(act, 10));
        root.addView(sub);

        final int durSec = song.durationSec > 0 ? song.durationSec : 210;
        final float[] startSec = {Math.min(60f, durSec * 0.33f)};
        final int[] lenSec = {30};
        final Uri[] madeUri = {null};

        final LinearLayout segRow = row(act);
        root.addView(segRow, matchLp());
        final TextView chipSegChorus = chip(act, "副歌片段");
        final TextView chipSegClimax = chip(act, "高潮片段");
        segRow.addView(chipSegChorus, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); r2.leftMargin = dp(act, 8); segRow.addView(chipSegClimax, r2);

        final TextView startLabel = text(act, "", 12.5f, R.color.text_secondary, false);
        startLabel.setPadding(0, dp(act, 12), 0, dp(act, 2));
        root.addView(startLabel);
        final SeekBar startBar = new SeekBar(act);
        startBar.setMax(Math.max(1, durSec - 15));
        root.addView(startBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView durLabel = text(act, "片段长度", 12.5f, R.color.text_secondary, false);
        durLabel.setPadding(0, dp(act, 8), 0, dp(act, 6));
        root.addView(durLabel);
        final LinearLayout durRow = row(act);
        root.addView(durRow, matchLp());
        final TextView chip15 = chip(act, "15 秒");
        final TextView chip30 = chip(act, "30 秒");
        durRow.addView(chip15, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams d2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); d2.leftMargin = dp(act, 8); durRow.addView(chip30, d2);

        final TextView status = text(act, "正在估算副歌与高潮位置…", 11.5f, R.color.text_muted, false);
        status.setPadding(0, dp(act, 10), 0, dp(act, 4));
        status.setLineSpacing(dp(act, 2), 1f);
        root.addView(status);

        final TextView previewBtn = fullButton(act, "跳到片段起点试听");
        final TextView makeBtn = fullButton(act, "生成铃声文件（M4A）");
        final TextView setBtn = fullButton(act, "设为手机铃声（生成后可点）");
        final TextView shareBtn = fullButton(act, "分享铃声文件");
        shareBtn.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 44));
        bl.topMargin = dp(act, 8);
        previewBtn.setLayoutParams(bl);
        makeBtn.setLayoutParams(bl);
        setBtn.setLayoutParams(bl);
        shareBtn.setLayoutParams(bl);
        root.addView(previewBtn);
        root.addView(makeBtn);
        root.addView(setBtn);
        root.addView(shareBtn);

        final TextView closeBtn = text(act, "关闭", 13.5f, R.color.text_secondary, false);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setPadding(0, dp(act, 14), 0, dp(act, 4));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        root.addView(closeBtn);

        final int[] activeSeg = {1}; // 0=副歌 1=高潮
        final SectionMarks[] marksRef = {null};
        final Runnable[] refreshUi = new Runnable[1];
        refreshUi[0] = () -> {
            styleChip(chipSegChorus, activeSeg[0] == 0, act);
            styleChip(chipSegClimax, activeSeg[0] == 1, act);
            startBar.setProgress(Math.round(startSec[0]));
            startLabel.setText(String.format(Locale.US, "开始时间 %s · 总长约 %s（拖动可微调）",
                    fmt((int) startSec[0]), fmt(durSec)));
            styleChip(chip15, lenSec[0] == 15, act);
            styleChip(chip30, lenSec[0] == 30, act);
            setBtn.setTextColor(madeUri[0] != null ? act.getColor(R.color.white) : act.getColor(R.color.text_muted));
        };
        refreshUi[0].run();

        startBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) { startSec[0] = progress; refreshUi[0].run(); }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        chip15.setOnClickListener(v -> { lenSec[0] = 15; startBar.setMax(Math.max(1, durSec - 15)); refreshUi[0].run(); });
        chip30.setOnClickListener(v -> { lenSec[0] = 30; startBar.setMax(Math.max(1, durSec - 30)); refreshUi[0].run(); });

        chipSegChorus.setOnClickListener(v -> {
            activeSeg[0] = 0;
            int c = marksRef[0] != null ? marksRef[0].chorusSec : (int) (durSec * 0.28f);
            startSec[0] = Math.min(c, durSec - lenSec[0] - 2);
            refreshUi[0].run();
        });
        chipSegClimax.setOnClickListener(v -> {
            activeSeg[0] = 1;
            int c = marksRef[0] != null ? marksRef[0].climaxSec : (int) (durSec * 0.65f);
            startSec[0] = Math.min(c, durSec - lenSec[0] - 2);
            refreshUi[0].run();
        });

        SectionMarks.analyzeAsync(act, song, marks -> {
            marksRef[0] = marks;
            int initSec = activeSeg[0] == 0 ? marks.chorusSec : marks.climaxSec;
            startSec[0] = Math.min(initSec, durSec - lenSec[0] - 2);
            refreshUi[0].run();
            status.setText(String.format(Locale.US, "本地能量分析推荐：副歌约 %s 开始 · 高潮约 %s 开始，已默认选好高潮段",
                    fmt(marks.chorusSec), fmt(marks.climaxSec)));
        });

        previewBtn.setOnClickListener(v -> {
            PlaybackLauncher.sendIntAction(act, PlaybackService.ACTION_SEEK,
                    PlaybackService.EXTRA_SEEK_MS, Math.round(startSec[0] * 1000f));
            Toast.makeText(act, "已从 " + fmt(Math.round(startSec[0])) + " 开始播放，边听边调", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });

        makeBtn.setOnClickListener(v -> {
            if (makeBtn.isEnabled() == false) return;
            makeBtn.setEnabled(false);
            makeBtn.setText("正在解码裁剪与编码…");
            status.setText("正在本地生成带淡入淡出的铃声文件，约需 5–15 秒，请稍候…");
            final float s = startSec[0], l = lenSec[0];
            new Thread(() -> {
                RingtoneMaker.Result res = null;
                String err = null;
                try { res = RingtoneMaker.make(act, song, s, l); }
                catch (Exception e) { err = e.getMessage(); }
                final RingtoneMaker.Result fr = res;
                final String fe = err;
                act.runOnUiThread(() -> {
                    makeBtn.setEnabled(true);
                    makeBtn.setText("重新生成铃声文件（M4A）");
                    if (fr != null) {
                        madeUri[0] = fr.ringtoneUri;
                        status.setText("已生成并放入系统 RingTones 铃声目录！现在可点「设为手机铃声」或分享文件。");
                        shareBtn.setVisibility(android.view.View.VISIBLE);
                    } else {
                        status.setText("生成失败：" + (fe == null ? "未知原因" : fe));
                    }
                    refreshUi[0].run();
                });
            }, "ringtone-make").start();
        });

        setBtn.setOnClickListener(v -> {
            if (madeUri[0] == null) {
                Toast.makeText(act, "请先点上面的「生成铃声文件」", Toast.LENGTH_SHORT).show();
                return;
            }
            if (Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(act)) {
                Toast.makeText(act, "请开启「允许修改系统设置」，然后回来再点一次设为铃声", Toast.LENGTH_LONG).show();
                try {
                    act.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.parse("package:" + act.getPackageName())));
                } catch (Exception e) {
                    try { act.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)); } catch (Exception ignored) { }
                }
                return;
            }
            try {
                RingtoneManager.setActualDefaultRingtoneUri(act, RingtoneManager.TYPE_RINGTONE, madeUri[0]);
                Toast.makeText(act, "已设为当前默认手机铃声", Toast.LENGTH_LONG).show();
                dialog.dismiss();
            } catch (Exception e) {
                try {
                    Intent pick = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
                    pick.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE);
                    pick.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择刚生成的铃声（RingTones 目录）");
                    act.startActivity(pick);
                } catch (Exception ex) {
                    Toast.makeText(act, "无法直接写入，请在系统声音设置里选 RingTones 文件夹中的铃声", Toast.LENGTH_LONG).show();
                }
            }
        });

        shareBtn.setOnClickListener(v -> {
            if (madeUri[0] == null) return;
            try {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("audio/mp4");
                send.putExtra(Intent.EXTRA_STREAM, madeUri[0]);
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                act.startActivity(Intent.createChooser(send, "分享铃声文件"));
            } catch (Exception e) {
                Toast.makeText(act, "分享失败，可直接在文件管理器 RingTones 文件夹中找到", Toast.LENGTH_SHORT).show();
            }
        });

        dialog.setContentView(root);
        dialog.show();
    }

    private static LinearLayout row(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }
    private static LinearLayout.LayoutParams matchLp() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    private static LinearLayout.LayoutParams weightLp(int unusedLeftPx) { return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); }

    private static TextView text(Activity a, String t, float sp, int colorRes, boolean bold) {
        TextView tv = new TextView(a);
        tv.setText(t);
        tv.setTextSize(sp);
        tv.setTextColor(a.getColor(colorRes));
        if (bold) tv.setTypeface(null, android.graphics.Typeface.BOLD);
        return tv;
    }

    private static TextView chip(Activity a, String label) {
        TextView tv = text(a, label, 12.5f, R.color.text_primary, false);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(a, 8), dp(a, 10), dp(a, 8), dp(a, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (label.contains("片段") && label.startsWith("高潮")) lp.leftMargin = dp(a, 8);
        if (label.startsWith("30")) lp.leftMargin = dp(a, 8);
        tv.setLayoutParams(lp);
        styleChip(tv, false, a);
        return tv;
    }

    private static void styleChip(TextView tv, boolean on, Activity a) {
        tv.setBackgroundResource(on ? R.drawable.bg_button_primary : R.drawable.bg_font_row);
        tv.setTextColor(on ? a.getColor(R.color.white) : a.getColor(R.color.text_primary));
    }

    private static TextView fullButton(Activity a, String label) {
        TextView tv = text(a, label, 14f, R.color.text_primary, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackgroundResource(R.drawable.bg_font_row);
        return tv;
    }

    private static String fmt(int sec) {
        sec = Math.max(0, sec);
        return (sec / 60) + ":" + String.format(Locale.US, "%02d", sec % 60);
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }
}
