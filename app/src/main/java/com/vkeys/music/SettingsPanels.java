package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.app.Activity;

/** Shared settings panels (cache, audio fx, lyric tune, data saver, sleep, overlay, appearance, stats, backup).
 *  Used by MineActivity, HubActivity and PlayerActivity so every entry shares one implementation. */
final class SettingsPanels {
    private final Activity act;
    private final Runnable onChanged;

    SettingsPanels(Activity act, Runnable onChanged) {
        this.act = act;
        this.onChanged = onChanged == null ? new Runnable() { @Override public void run() {} } : onChanged;
    }

    private int getColor(int id) { return act.getColor(id); }
    private android.content.res.Resources getResources() { return act.getResources(); }
    private android.content.SharedPreferences getSharedPreferences(String n, int m) { return act.getSharedPreferences(n, m); }
    private void startService(android.content.Intent i) { act.startService(i); }
    private void startActivity(android.content.Intent i) { act.startActivity(i); }
    private void runOnUiThread(Runnable r) { act.runOnUiThread(r); }
    private boolean isFinishing() { return act.isFinishing(); }
    private void renderExtraSummaries() { onChanged.run(); }
    private void renderAudioFx() { onChanged.run(); }
    private void renderCache() { onChanged.run(); }
    private static final int MODE_PRIVATE = android.content.Context.MODE_PRIVATE;
    private boolean isDestroyed() { return act.isDestroyed(); }
    private void startActivityForResult(android.content.Intent i, int req) { act.startActivityForResult(i, req); }
    private java.io.File getExternalFilesDir(String t) { return act.getExternalFilesDir(t); }
    private java.io.File getFilesDir() { return act.getFilesDir(); }
    private String getPackageName() { return act.getPackageName(); }

    void showCacheDialog() {
        if (isFinishing()) return;
        final Dialog dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = uBox();
        root.addView(uTitle("缓存管理"));
        final TextView summary = uLabel("", 12);
        summary.setPadding(0, uDp(6), 0, uDp(10));
        root.addView(summary);

        LinearLayout topBtns = uRow();
        TextView clearAudio = uChip("清空音频缓存", false);
        LinearLayout.LayoutParams caLp = new LinearLayout.LayoutParams(0, uDp(40), 1f);
        caLp.rightMargin = uDp(8);
        clearAudio.setLayoutParams(caLp);
        clearAudio.setOnClickListener(v -> {
            AudioCache.clear(act);
            renderCache();
            uRefreshCacheSummary(summary);
        });
        topBtns.addView(clearAudio);
        TextView clearCover = uChip("清除封面缓存", false);
        clearCover.setLayoutParams(new LinearLayout.LayoutParams(0, uDp(40), 1f));
        clearCover.setOnClickListener(v -> {
            ImageLoader.clearDisk(act);
            Toast.makeText(act, "已清除封面缓存", Toast.LENGTH_SHORT).show();
        });
        topBtns.addView(clearCover);
        root.addView(topBtns);

        TextView capLabel = uLabel("缓存总容量上限（超出后优先淘汰非红心旧歌）", 12);
        capLabel.setPadding(0, uDp(14), 0, uDp(6));
        root.addView(capLabel);
        LinearLayout capRow = uRow();
        final int[] caps = {300, 1000, 3000};
        final String[] capLabels = {"300MB", "1GB", "3GB"};
        final TextView[] capChips = new TextView[3];
        final android.widget.LinearLayout listHolder = new android.widget.LinearLayout(act);
        final LinearLayout.LayoutParams[] holderRef = new LinearLayout.LayoutParams[1];

        Runnable redrawCaps = () -> {
            for (int i = 0; i < 3; i++) {
                boolean on = UserPrefs.cacheMaxMb(act) == caps[i];
                capChips[i].setBackgroundResource(on ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                capChips[i].setTextColor(on ? Color.WHITE : getColor(R.color.text_secondary));
            }
        };
        for (int i = 0; i < 3; i++) {
            final int mb = caps[i];
            capChips[i] = uChip(capLabels[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, uDp(36), 1f);
            lp.rightMargin = i < 2 ? uDp(8) : 0;
            capChips[i].setLayoutParams(lp);
            capChips[i].setOnClickListener(v -> {
                UserPrefs.setCacheMaxMb(act, mb);
                Toast.makeText(act, "正在按新上限整理缓存…", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    AudioCache.pruneNow(act);
                    runOnUiThread(() -> {
                        renderCache();
                        uRefreshCacheSummary(summary);
                        redrawCaps.run();
                    });
                }).start();
            });
            capRow.addView(capChips[i]);
        }
        root.addView(capRow);
        redrawCaps.run();

        TextView listLabel = uLabel("已缓存歌曲（点右侧按钮单曲删除）", 12);
        listLabel.setPadding(0, uDp(14), 0, uDp(6));
        root.addView(listLabel);
        android.widget.ScrollView scroll = new android.widget.ScrollView(act);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listHolder.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listHolder);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, uDp(210)));

        uRefreshCacheSummary(summary);
        uPopulateCachedList(listHolder, () -> {
            renderCache();
            uRefreshCacheSummary(summary);
        }, dialog);
        root.addView(uCloseBtn(dialog));
        uShowStyled(dialog, root, uDp(470));
    }

    void uRefreshCacheSummary(TextView summary) {
        if (summary != null) {
            int cnt = AudioCache.count(act);
            long bytes = AudioCache.totalBytes(act);
            summary.setText(cnt + " 首 · " + LocalLibrary.sizeLabel(bytes) + " / 上限 "
                    + UserPrefs.cacheMaxMb(act) + "MB · 红心歌曲优先保留");
        }
    }

    void uPopulateCachedList(final LinearLayout holder, final Runnable onChanged, final Dialog parentDlg) {
        holder.removeAllViews();
        java.util.List<AudioCache.CachedEntry> entries = AudioCache.listCached(act);
        if (entries.isEmpty()) {
            holder.addView(uLabel("暂无已缓存歌曲 · 播放过的歌会自动缓存到这里", 12));
            return;
        }
        for (final AudioCache.CachedEntry e : entries) {
            LinearLayout row = uRow();
            row.setPadding(0, uDp(6), 0, uDp(6));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = uDp(4);
            row.setLayoutParams(rlp);
            row.addView(new View(act)); // spacing filler replaced below
            row.removeViewAt(row.getChildCount() - 1);

            LinearLayout info = uBox();
            TextView t = uLabel(e.song.title, 13);
            t.setTextColor(getColor(R.color.text_primary));
            TextView sub = uLabel(e.song.artist + " · " + LocalLibrary.sizeLabel(e.bytes), 11);
            info.addView(t);
            info.addView(sub);
            row.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView del = uChip("删除", false);
            del.setTextSize(12);
            del.setOnClickListener(v -> {
                AudioCache.removeCached(act, e.base);
                renderCache();
                onChanged.run();
                uPopulateCachedList(holder, onChanged, parentDlg);
            });
            row.addView(del, new LinearLayout.LayoutParams(uDp(64), uDp(34)));
            holder.addView(row);
        }
    }

    static String dbLabel(int db) {
        return (db > 0 ? "+" + db : String.valueOf(db)) + "dB";
    }

    void showAudioFxDialog() {
        if (isFinishing()) return;
        final Dialog dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_audio_fx);

        final int[] choices = {0, 1000, 2000, 3000, 5000};
        final String[] labels = {"关闭", "1 秒", "2 秒", "3 秒", "5 秒"};
        final LinearLayout options = dialog.findViewById(R.id.fxCrossfadeOptions);
        final TextView loudToggle = dialog.findViewById(R.id.fxLoudnessToggle);

        // 重绘时长胶囊：选中的用主色按钮背景，其余用 ghost。
        final Runnable[] redraw = new Runnable[1];
        redraw[0] = () -> {
            options.removeAllViews();
            final int current = PlaybackService.readCrossfadeMs(act);
            for (int i = 0; i < choices.length; i++) {
                final int ms = choices[i];
                TextView chip = new TextView(act);
                chip.setText(labels[i]);
                chip.setGravity(android.view.Gravity.CENTER);
                chip.setTextSize(12);
                chip.setPadding(4, 14, 4, 14);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) lp.leftMargin = 6;
                chip.setLayoutParams(lp);
                boolean selected = current == ms;
                chip.setBackgroundResource(selected
                        ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                chip.setTextColor(getResources().getColor(selected
                        ? android.R.color.white : R.color.text_secondary));
                chip.setOnClickListener(v -> {
                    PlaybackService.writeCrossfadeMs(act, ms);
                    renderAudioFx();
                    redraw[0].run();
                });
                options.addView(chip);
            }
        };
        redraw[0].run();

        // 均衡器：自动 + 8 预设 + 自定义（共 10 个胶囊，每行 5 个）。
        final LinearLayout eqRow1 = dialog.findViewById(R.id.fxEqRow1);
        final LinearLayout eqRow2 = dialog.findViewById(R.id.fxEqRow2);
        final LinearLayout customBox = dialog.findViewById(R.id.fxCustomEqBox);
        final TextView btMemoryToggle = dialog.findViewById(R.id.fxBtMemoryToggle);
        final int[] customGains = AudioEffects.loadCustomGains(act);
        final android.widget.SeekBar[] bars = new android.widget.SeekBar[5];
        final TextView[] valLabels = new TextView[5];
        customBox.removeAllViews();

        final Runnable sendCustom = () -> {
            Intent eq = new Intent(act, PlaybackService.class);
            eq.setAction(PlaybackService.ACTION_SET_EQ_CUSTOM);
            eq.putExtra(PlaybackService.EXTRA_EQ_GAINS, customGains.clone());
            startService(eq);
            renderAudioFx();
        };

        for (int i = 0; i < 5; i++) {
            final int band = i;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            if (i > 0) {
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = 6;
                row.setLayoutParams(rlp);
            }
            TextView label = new TextView(act);
            label.setText(AudioEffects.CUSTOM_LABELS[i]);
            label.setTextSize(11);
            label.setTextColor(getResources().getColor(R.color.text_secondary));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(96, LinearLayout.LayoutParams.WRAP_CONTENT);
            label.setLayoutParams(llp);
            row.addView(label);

            android.widget.SeekBar bar = new android.widget.SeekBar(act);
            bar.setMax(24); // -12dB .. +12dB，步长 1dB
            bar.setProgress(Math.max(0, Math.min(24, customGains[i] + 12)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            bar.setLayoutParams(blp);
            row.addView(bar);

            TextView val = new TextView(act);
            val.setText(dbLabel(customGains[i]));
            val.setTextSize(11);
            val.setGravity(android.view.Gravity.END);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(78, LinearLayout.LayoutParams.WRAP_CONTENT);
            val.setLayoutParams(vlp);
            row.addView(val);
            bars[i] = bar;
            valLabels[i] = val;
            customBox.addView(row);

            bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    customGains[band] = progress - 12;
                    valLabels[band].setText(dbLabel(customGains[band]));
                    sendCustom.run();
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar seekBar) { }
                @Override public void onStopTrackingTouch(android.widget.SeekBar seekBar) { }
            });
        }

        final Runnable refreshBt = () -> {
            boolean on = AudioEffects.isDeviceMemoryEnabled(act);
            btMemoryToggle.setText("按耳机/蓝牙设备记忆音效：" + (on ? "开（当前：" + AudioEffects.currentOutputDeviceName(act) + "）" : "关"));
            btMemoryToggle.setTextColor(on ? ThemeColors.accent(act) : getResources().getColor(R.color.text_secondary));
        };
        refreshBt.run();
        btMemoryToggle.setOnClickListener(v -> {
            boolean next = !AudioEffects.isDeviceMemoryEnabled(act);
            AudioEffects.setDeviceMemoryEnabled(act, next);
            if (next) AudioEffects.saveDeviceProfile(act);
            refreshBt.run();
        });

        final Runnable[] redrawEq = new Runnable[1];
        redrawEq[0] = () -> {
            eqRow1.removeAllViews();
            eqRow2.removeAllViews();
            final boolean auto = AudioEffects.isAuto(act);
            final int current = AudioEffects.loadPreset(act);
            final int total = AudioEffects.PRESET_NAMES.length + 2; // 10
            for (int i = 0; i < total; i++) {
                final int slot = i;
                TextView chip = new TextView(act);
                String text;
                if (i == 0) text = "自动";
                else if (i <= AudioEffects.PRESET_NAMES.length) text = AudioEffects.PRESET_NAMES[i - 1];
                else text = "自定义";
                chip.setText(text);
                chip.setGravity(android.view.Gravity.CENTER);
                chip.setTextSize(11);
                chip.setPadding(1, 12, 1, 12);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i % 5 > 0) lp.leftMargin = 4;
                chip.setLayoutParams(lp);
                boolean isCustomSlot = slot == AudioEffects.PRESET_NAMES.length + 1;
                boolean selected = slot == 0 ? auto
                        : (isCustomSlot ? (!auto && current == AudioEffects.PRESET_CUSTOM)
                        : (!auto && current == slot - 1));
                chip.setBackgroundResource(selected
                        ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                chip.setTextColor(getResources().getColor(selected
                        ? android.R.color.white : R.color.text_secondary));
                chip.setOnClickListener(v -> {
                    if (slot == 0) {
                        Intent eq = new Intent(act, PlaybackService.class);
                        eq.setAction(PlaybackService.ACTION_SET_EQ_AUTO);
                        eq.putExtra(PlaybackService.EXTRA_EQ_AUTO, true);
                        startService(eq);
                    } else if (isCustomSlot) {
                        sendCustom.run();
                    } else {
                        Intent eq = new Intent(act, PlaybackService.class);
                        eq.setAction(PlaybackService.ACTION_SET_EQ);
                        eq.putExtra(PlaybackService.EXTRA_EQ_PRESET, slot - 1);
                        eq.putExtra(PlaybackService.EXTRA_EQ_AUTO, false);
                        startService(eq);
                    }
                    renderAudioFx();
                    redrawEq[0].run();
                });
                (i < 5 ? eqRow1 : eqRow2).addView(chip);
            }
            customBox.setVisibility((!auto && current == AudioEffects.PRESET_CUSTOM)
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        };
        redrawEq[0].run();

        final Runnable refreshLoud = () -> {
            boolean on = PlaybackService.readLoudnessEnabled(act);
            loudToggle.setText(on ? "响度归一化：开" : "响度归一化：关");
            loudToggle.setTextColor(on ? ThemeColors.accent(act)
                    : getResources().getColor(R.color.text_secondary));
        };
        refreshLoud.run();
        loudToggle.setOnClickListener(v -> {
            boolean next = !PlaybackService.readLoudnessEnabled(act);
            PlaybackService.writeLoudnessEnabled(act, next);
            refreshLoud.run();
            renderAudioFx();
        });

        // 功能5：拔耳机暂停开关 + 跨应用闪避模式 + 蓝牙接入自动续播
        final TextView noisyToggle = dialog.findViewById(R.id.fxNoisyToggle);
        final TextView btResumeToggle = dialog.findViewById(R.id.fxBtAutoResumeToggle);
        final TextView interruptToggle = dialog.findViewById(R.id.fxInterruptToggle);
        final LinearLayout crossAppRow = dialog.findViewById(R.id.fxCrossAppRow);
        final Runnable notifyGuard = () -> {
            Intent gi = new Intent(act, PlaybackService.class).setAction(PlaybackService.ACTION_APPLY_AUDIO_GUARD);
            try { act.startService(gi); } catch (Exception ignored) { }
        };
        final Runnable[] refreshGuard = new Runnable[1];
        refreshGuard[0] = () -> {
            boolean np = PlaybackService.readNoisyPauseEnabled(act);
            noisyToggle.setText("拔耳机/蓝牙断连自动暂停：" + (np ? "开" : "关"));
            noisyToggle.setTextColor(np ? ThemeColors.accent(act) : act.getColor(R.color.text_secondary));
            boolean btOn = PlaybackService.readBtAutoResume(act);
            btResumeToggle.setText("蓝牙音箱/车载连接时自动接着播：" + (btOn ? "开" : "关"));
            btResumeToggle.setTextColor(btOn ? ThemeColors.accent(act) : act.getColor(R.color.text_secondary));
            boolean irOn = PlaybackService.readResumeAfterInterrupt(act);
            interruptToggle.setText("来电 / 语音打断后续播原位：" + (irOn ? "开" : "关"));
            interruptToggle.setTextColor(irOn ? ThemeColors.accent(act) : act.getColor(R.color.text_secondary));
            crossAppRow.removeAllViews();
            final int m6 = Math.round(6 * act.getResources().getDisplayMetrics().density);
            final int p10 = Math.round(10 * act.getResources().getDisplayMetrics().density);
            String[] names = {"跟随系统", "只压低不暂停", "暂停后自动恢复"};
            int curMode = PlaybackService.readCrossAppMode(act);
            for (int i = 0; i < 3; i++) {
                final int m = i;
                TextView chip = new TextView(act);
                chip.setText(names[i]);
                chip.setGravity(android.view.Gravity.CENTER);
                chip.setTextSize(12);
                boolean sel = curMode == i;
                chip.setBackgroundResource(sel ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                chip.setTextColor(sel ? android.graphics.Color.WHITE : act.getColor(R.color.text_secondary));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                clp.leftMargin = i == 0 ? 0 : m6;
                chip.setLayoutParams(clp);
                chip.setPadding(0, p10, 0, p10);
                chip.setOnClickListener(v -> {
                    PlaybackService.writeCrossAppMode(act, m);
                    refreshGuard[0].run();
                    notifyGuard.run();
                });
                crossAppRow.addView(chip);
            }
        };
        refreshGuard[0].run();
        noisyToggle.setOnClickListener(v -> {
            PlaybackService.writeNoisyPauseEnabled(act, !PlaybackService.readNoisyPauseEnabled(act));
            refreshGuard[0].run();
            notifyGuard.run();
        });
        btResumeToggle.setOnClickListener(v -> {
            PlaybackService.writeBtAutoResume(act, !PlaybackService.readBtAutoResume(act));
            refreshGuard[0].run();
            notifyGuard.run();
        });
        interruptToggle.setOnClickListener(v -> {
            PlaybackService.writeResumeAfterInterrupt(act, !PlaybackService.readResumeAfterInterrupt(act));
            refreshGuard[0].run();
            notifyGuard.run();
        });

        dialog.findViewById(R.id.fxDialogClose).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.62f;
            window.setAttributes(params);
        }
    }

    private int uDp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout uBox() {
        LinearLayout b = new LinearLayout(act);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackgroundResource(R.drawable.bg_dialog);
        int p = uDp(18);
        b.setPadding(p, uDp(18), p, uDp(10));
        b.setClickable(true);
        return b;
    }

    private LinearLayout uRow() {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return r;
    }

    private TextView uTitle(String t) {
        TextView v = new TextView(act);
        v.setText(t);
        v.setTextSize(17);
        v.setTextColor(getColor(R.color.text_primary));
        v.setTypeface(null, android.graphics.Typeface.BOLD);
        return v;
    }

    private TextView uLabel(String t, float sp) {
        TextView v = new TextView(act);
        v.setText(t);
        v.setTextSize(sp);
        v.setLineSpacing(0f, 1.25f);
        v.setTextColor(getColor(R.color.text_secondary));
        return v;
    }

    private TextView uChip(String text, boolean primary) {
        TextView c = new TextView(act);
        c.setText(text);
        c.setTextSize(12);
        c.setGravity(android.view.Gravity.CENTER);
        c.setPadding(uDp(4), 0, uDp(4), 0);
        c.setBackgroundResource(primary ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
        c.setTextColor(primary ? Color.WHITE : getColor(R.color.text_secondary));
        c.setClickable(true);
        c.setFocusable(true);
        return c;
    }

    private TextView uToggleRow(String label, boolean on, View.OnClickListener l) {
        TextView t = new TextView(act);
        t.setText(label + (on ? "：开" : "：关"));
        t.setTextSize(13.5f);
        t.setGravity(android.view.Gravity.CENTER_VERTICAL);
        t.setPadding(uDp(14), uDp(12), uDp(14), uDp(12));
        t.setBackgroundResource(R.drawable.bg_font_row);
        t.setTextColor(on ? ThemeColors.accent(act) : getColor(R.color.text_secondary));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = uDp(8);
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        return t;
    }

    private TextView uCloseBtn(final Dialog d) {
        TextView b = new TextView(act);
        b.setText("关闭");
        b.setGravity(android.view.Gravity.CENTER);
        b.setTextSize(14);
        b.setTextColor(getColor(R.color.text_secondary));
        b.setPadding(0, uDp(12), 0, uDp(8));
        b.setOnClickListener(v -> d.dismiss());
        return b;
    }

    void uShowStyled(Dialog d, LinearLayout root, int scrollMaxDp) {
        d.setContentView(root);
        PrivacyPolicy.styleWindow(d, act);
    }

    void sendServiceCmd(String action) {
        try {
            startService(new Intent(act, PlaybackService.class).setAction(action));
        } catch (Exception ignored) {
        }
    }

    void uShowLyricTuneDialog() {
        final Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = uBox();
        root.addView(uTitle("歌词偏移与字号"));
        final TextView info = uLabel("", 13);
        info.setPadding(0, uDp(10), 0, uDp(4));
        root.addView(info);

        final android.widget.SeekBar bar = new android.widget.SeekBar(act);
        bar.setMax(60); // -3.0s .. +3.0s，步进 0.1s
        bar.setProgress(UserPrefs.lyricOffsetMs(act) / 100 + 30);
        root.addView(bar);

        final Runnable updateInfo = () -> info.setText(String.format(java.util.Locale.US,
                "当前偏移：%+.1f 秒（正数歌词提前，负数延后）",
                UserPrefs.lyricOffsetMs(act) / 1000f));
        updateInfo.run();

        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                UserPrefs.setLyricOffsetMs(act, (progress - 30) * 100);
                updateInfo.run();
                renderExtraSummaries();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) { }
        });

        LinearLayout stepRow = uRow();
        int[] deltas = {-100, -500, 0, 500, 100};
        String[] dLabels = {"-0.5s", "-0.1s", "归零", "+0.1s", "+0.5s"};
        for (int i = 0; i < 5; i++) {
            final int delta = deltas[i];
            TextView chip = uChip(dLabels[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, uDp(36), 1f);
            if (i > 0) lp.leftMargin = uDp(5);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                int next = delta == 0 ? 0 : UserPrefs.lyricOffsetMs(act) + delta;
                UserPrefs.setLyricOffsetMs(act, next);
                bar.setProgress(next / 100 + 30);
                updateInfo.run();
                renderExtraSummaries();
            });
            stepRow.addView(chip);
        }
        root.addView(stepRow);

        TextView fsLabel = uLabel("播放页歌词字号大小", 13);
        fsLabel.setPadding(0, uDp(16), 0, uDp(6));
        root.addView(fsLabel);
        LinearLayout fsRow = uRow();
        final int[] sizes = {85, 100, 115, 130};
        final TextView[] fChips = new TextView[4];
        Runnable redrawFs = () -> {
            for (int i = 0; i < 4; i++) {
                boolean on = UserPrefs.lyricFontPercent(act) == sizes[i];
                fChips[i].setBackgroundResource(on ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                fChips[i].setTextColor(on ? Color.WHITE : getColor(R.color.text_secondary));
            }
        };
        for (int i = 0; i < 4; i++) {
            final int pct = sizes[i];
            fChips[i] = uChip(pct + "%", false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, uDp(38), 1f);
            if (i > 0) lp.leftMargin = uDp(6);
            fChips[i].setLayoutParams(lp);
            fChips[i].setOnClickListener(v -> {
                UserPrefs.setLyricFontPercent(act, pct);
                redrawFs.run();
                renderExtraSummaries();
            });
            fsRow.addView(fChips[i]);
        }
        redrawFs.run();
        root.addView(fsRow);
        root.addView(uCloseBtn(d));
        uShowStyled(d, root, uDp(360));
    }

    void uShowSleepDialog() {
        final Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = uBox();
        root.addView(uTitle("睡眠定时"));
        TextView sub = uLabel("主入口：播放页「更多 → 睡眠定时」。到点会先渐弱再暂停，不会突然静音。", 12);
        sub.setPadding(0, uDp(4), 0, uDp(8));
        root.addView(sub);

        final int[] minutes = {0, -1, -2, 15, 30, 45, 60, 90};
        final String[] labels = {"关闭定时", "播完当前这首", "播完当前这批歌（到队列末尾）", "15 分钟", "30 分钟", "45 分钟", "60 分钟", "90 分钟"};
        final String[] saveLabels = {"未开启", "播完本首", "播完这批歌", "15 分钟", "30 分钟", "45 分钟", "60 分钟", "90 分钟"};
        for (int i = 0; i < minutes.length; i++) {
            final int m = minutes[i];
            final String sl = saveLabels[i];
            TextView row = uChip(labels[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, uDp(44));
            lp.topMargin = uDp(6);
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                try {
                    Intent it = new Intent(act, PlaybackService.class)
                            .setAction(PlaybackService.ACTION_SET_SLEEP)
                            .putExtra(PlaybackService.EXTRA_SLEEP_MINUTES, m);
                    startService(it);
                } catch (Exception ignored) {
                }
                UserPrefs.sp(act).edit().putString("sleep_label", sl).apply();
                renderExtraSummaries();
                Toast.makeText(act, "睡眠定时已设为：" + sl, Toast.LENGTH_SHORT).show();
                d.dismiss();
            });
            root.addView(row);
        }
        final boolean[] fadeOn = {UserPrefs.sp(act).getBoolean("sleep_fade_5m", true)};
        TextView fadeRow = uToggleRow("倒计时最后 5 分钟音量渐弱", fadeOn[0], v -> {
            fadeOn[0] = !fadeOn[0];
            UserPrefs.sp(act).edit().putBoolean("sleep_fade_5m", fadeOn[0]).apply();
            ((TextView) v).setText("倒计时最后 5 分钟音量渐弱" + (fadeOn[0] ? "：开" : "：关"));
            ((TextView) v).setTextColor(fadeOn[0] ? ThemeColors.accent(act) : getColor(R.color.text_secondary));
        });
        root.addView(fadeRow);
        root.addView(uCloseBtn(d));
        uShowStyled(d, root, uDp(480));
    }

    void uShowDataSaverDialog() {
        final Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = uBox();
        root.addView(uTitle("音质与省流"));
        TextView net = uLabel("当前网络：" + UserPrefs.networkLabel(act)
                + "\n开启省流后，仅在连接 Wi-Fi / 不限量网络时才自动执行对应后台下载。", 12);
        net.setPadding(0, uDp(8), 0, uDp(6));
        root.addView(net);

        final boolean[] states = {UserPrefs.wifiOnlyCache(act), UserPrefs.wifiOnlyPreload(act)};
        final TextView[] rows = new TextView[2];
        final String[] names = {"仅 Wi-Fi 下自动缓存歌曲", "仅 Wi-Fi 下预下载与预热下一首"};
        for (int i = 0; i < 2; i++) {
            final int idxRow = i;
            rows[i] = uToggleRow(names[i], states[i], v -> {
                states[idxRow] = !states[idxRow];
                if (idxRow == 0) UserPrefs.setWifiOnlyCache(act, states[idxRow]);
                else UserPrefs.setWifiOnlyPreload(act, states[idxRow]);
                rows[idxRow].setText(names[idxRow] + (states[idxRow] ? "：开" : "：关"));
                rows[idxRow].setTextColor(states[idxRow] ? ThemeColors.accent(act) : getColor(R.color.text_secondary));
            });
            root.addView(rows[i]);
        }
        TextView tip = uLabel("说明：开启后移动数据下照常在线播放，只是不再额外下载副本或提前缓存后续歌曲。", 11);
        tip.setPadding(0, uDp(12), 0, 0);
        root.addView(tip);
        TextView qLabel = uLabel("缓存压缩音质（转码码率与直存门槛真实生效，仅影响新缓存的歌曲）", 12);
        qLabel.setPadding(0, uDp(14), 0, uDp(6));
        root.addView(qLabel);
        LinearLayout qRow = uRow();
        final int[] qModes = {0, 1, 2};
        final String[] qNames = {"省流 96k", "标准 128k", "高品 192k"};
        final TextView[] qChips = new TextView[3];
        Runnable drawQ = () -> {
            for (int i = 0; i < 3; i++) {
                boolean on = UserPrefs.cacheQualityMode(act) == qModes[i];
                qChips[i].setBackgroundResource(on ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                qChips[i].setTextColor(on ? Color.WHITE : getColor(R.color.text_secondary));
            }
        };
        for (int i = 0; i < 3; i++) {
            final int qm = qModes[i];
            qChips[i] = uChip(qNames[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, uDp(36), 1f);
            if (i > 0) lp.leftMargin = uDp(6);
            qChips[i].setLayoutParams(lp);
            qChips[i].setOnClickListener(v -> { UserPrefs.setCacheQualityMode(act, qm); drawQ.run(); });
            qRow.addView(qChips[i]);
        }
        drawQ.run();
        root.addView(qRow);
        TextView qTip = uLabel("省流档：高于 160kbps 压至 96kbps，体积最小；标准档：高于 256kbps 压至 128kbps（默认）；高品档：高于 320kbps 才压至 192kbps，音质更好但多占约一半空间。", 11);
        qTip.setPadding(0, uDp(8), 0, 0);
        root.addView(qTip);
        root.addView(uCloseBtn(d));
        uShowStyled(d, root, uDp(460));
    }

    void uShowOverlayStyleDialog() {
        final Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = uBox();
        root.addView(uTitle("桌面歌词 · 开关与美化"));
        TextView rule = uLabel("显隐规则：只有歌曲正在播放、且你离开了本应用时才悬浮显示；暂停或回到 App 内会自动隐藏。", 12);
        rule.setPadding(0, uDp(6), 0, uDp(4));
        root.addView(rule);

        final boolean initialOn = getSharedPreferences("overlay", MODE_PRIVATE).getBoolean("enabled", false);
        final boolean[] onState = {initialOn};
        final TextView sw = uToggleRow("桌面歌词开关", initialOn, null);
        sw.setOnClickListener(v -> {
            onState[0] = !onState[0];
            getSharedPreferences("overlay", MODE_PRIVATE).edit().putBoolean("enabled", onState[0]).apply();
            sendServiceCmd(PlaybackService.ACTION_SYNC);
            if (onState[0]) sendServiceCmd(PlaybackService.ACTION_SHOW_OVERLAY);
            sw.setText("桌面歌词开关" + (onState[0] ? "：开" : "：关"));
            sw.setTextColor(onState[0] ? ThemeColors.accent(act) : getColor(R.color.text_secondary));
            renderExtraSummaries();
        });
        root.addView(sw);

        TextView fs = uLabel("主行歌词字号", 13);
        fs.setPadding(0, uDp(12), 0, uDp(6));
        root.addView(fs);
        LinearLayout fsRow = uRow();
        final float[] spVals = {16f, 19f, 22f, 26f};
        final String[] spNames = {"小", "标准", "大", "特大"};
        final TextView[] chips = new TextView[4];
        Runnable drawSp = () -> {
            for (int i = 0; i < 4; i++) {
                boolean on = Math.abs(Appearance.activeSp(act) - spVals[i]) < 1f;
                chips[i].setBackgroundResource(on ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                chips[i].setTextColor(on ? Color.WHITE : getColor(R.color.text_secondary));
            }
        };
        for (int i = 0; i < 4; i++) {
            final float val = spVals[i];
            chips[i] = uChip(spNames[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, uDp(36), 1f);
            if (i > 0) lp.leftMargin = uDp(6);
            chips[i].setLayoutParams(lp);
            chips[i].setOnClickListener(v -> {
                Appearance.setActiveSp(act, val);
                sendServiceCmd(PlaybackService.ACTION_REFRESH_OVERLAY_STYLE);
                drawSp.run();
            });
            fsRow.addView(chips[i]);
        }
        root.addView(fsRow);
        drawSp.run();

        root.addView(uToggleRow("显示下一行预览", Appearance.overlayNextLine(act), v -> {
            boolean next = !Appearance.overlayNextLine(act);
            Appearance.setOverlayNextLine(act, next);
            ((TextView) v).setText("显示下一行预览" + (next ? "：开" : "：关"));
            sendServiceCmd(PlaybackService.ACTION_REFRESH_OVERLAY_STYLE);
        }));

        TextView colLabel = uLabel("歌词颜色", 13);
        colLabel.setPadding(0, uDp(12), 0, uDp(6));
        root.addView(colLabel);
        LinearLayout colRow = uRow();
        final int[] cModes = {UserPrefs.COLOR_THEME, UserPrefs.COLOR_WHITE, UserPrefs.COLOR_GOLD};
        final String[] cNames = {"主题色", "纯白", "暖金"};
        final TextView[] cChips = new TextView[3];
        Runnable drawCol = () -> {
            for (int i = 0; i < 3; i++) {
                boolean on = UserPrefs.overlayColorMode(act) == cModes[i];
                cChips[i].setBackgroundResource(on ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                cChips[i].setTextColor(on ? Color.WHITE : getColor(R.color.text_secondary));
            }
        };
        for (int i = 0; i < 3; i++) {
            final int m = cModes[i];
            cChips[i] = uChip(cNames[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, uDp(36), 1f);
            if (i > 0) lp.leftMargin = uDp(6);
            cChips[i].setLayoutParams(lp);
            cChips[i].setOnClickListener(v -> {
                UserPrefs.setOverlayColorMode(act, m);
                sendServiceCmd(PlaybackService.ACTION_REFRESH_OVERLAY_STYLE);
                drawCol.run();
            });
            colRow.addView(cChips[i]);
        }
        root.addView(colRow);
        drawCol.run();
        root.addView(uCloseBtn(d));
        uShowStyled(d, root, uDp(400));
    }

    void uShowQuickAppearanceDialog() {
        final Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = uBox();
        root.addView(uTitle("外观快捷设置"));

        root.addView(uToggleRow("黑胶唱片旋转动画", Appearance.vinylSpin(act), v -> {
            boolean next = !Appearance.vinylSpin(act);
            Appearance.setVinylSpin(act, next);
            ((TextView) v).setText("黑胶唱片旋转动画" + (next ? "：开" : "：关"));
            renderExtraSummaries();
        }));

        TextView modeLabel = uLabel("深浅色模式", 13);
        modeLabel.setPadding(0, uDp(12), 0, uDp(6));
        root.addView(modeLabel);
        LinearLayout mRow = uRow();
        final int[] modes = {Appearance.MODE_DARK, Appearance.MODE_LIGHT, Appearance.MODE_SYSTEM};
        final String[] mNames = {"深色", "浅色", "跟随系统"};
        for (int i = 0; i < 3; i++) {
            final int m = modes[i];
            TextView c = uChip(mNames[i], Appearance.themeMode(act) == m);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, uDp(36), 1f);
            if (i > 0) lp.leftMargin = uDp(6);
            c.setLayoutParams(lp);
            c.setOnClickListener(v -> {
                Appearance.setThemeMode(act, m);
                Appearance.applyThemeMode(act);
                Toast.makeText(act, "已切换主题模式（切换页面后全面生效）", Toast.LENGTH_SHORT).show();
                d.dismiss();
            });
            mRow.addView(c);
        }
        root.addView(mRow);

        TextView colLabel = uLabel("主题强调色（点击立即生效）", 13);
        colLabel.setPadding(0, uDp(14), 0, uDp(8));
        root.addView(colLabel);
        android.widget.ScrollView scroll = new android.widget.ScrollView(act);
        LinearLayout grid = uBox();
        grid.setPadding(0, 0, 0, 0);
        grid.setBackgroundResource(0);
        for (int i = 0; i < ThemeColors.NAMES.length; i++) {
            final int idx = i;
            TextView chip = uChip("● " + ThemeColors.NAMES[i], ThemeColors.selectedIndex(act) == i);
            if (ThemeColors.selectedIndex(act) != i) {
                chip.setTextColor(ThemeColors.COLORS[i]);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, uDp(40));
            lp.topMargin = uDp(5);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                ThemeColors.select(act, idx);
                AccentSkin.apply(act);
                renderExtraSummaries();
                Toast.makeText(act, "主题色已切换为「" + ThemeColors.NAMES[idx] + "」", Toast.LENGTH_SHORT).show();
                d.dismiss();
            });
            grid.addView(chip);
        }
        scroll.addView(grid);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, uDp(180)));
        root.addView(uCloseBtn(d));
        uShowStyled(d, root, uDp(440));
    }

    void uShowListenStatsDialog() {
        final ListenStats.Summary s = ListenStats.compute(act);
        Toast.makeText(act, "正在生成你的听歌小结卡片…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final android.graphics.Bitmap bmp = ListenStats.renderCard(act, s);
            final java.io.File png;
            java.io.File tmp;
            try {
                tmp = LyricPoster.writeToSharedDir(act, bmp);
            } catch (Exception e) {
                tmp = null;
            }
            png = tmp;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                final Dialog dialog = new Dialog(act);
                dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout root = uBox();
                root.addView(uTitle("本周听歌小结 · " + s.weekPlays + " 次播放"));
                android.widget.ImageView iv = new android.widget.ImageView(act);
                iv.setImageBitmap(bmp);
                iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, (int) (getResources().getDisplayMetrics().heightPixels * 0.58f));
                ilp.topMargin = uDp(10);
                ilp.bottomMargin = uDp(10);
                root.addView(iv, ilp);

                LinearLayout btns = uRow();
                TextView save = uChip("保存到相册", false);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, uDp(44), 1f);
                slp.rightMargin = uDp(10);
                save.setLayoutParams(slp);
                save.setOnClickListener(v -> {
                    if (png != null) LyricPoster.saveToGallery(act, png);
                    else Toast.makeText(act, "图片生成失败", Toast.LENGTH_SHORT).show();
                });
                btns.addView(save);
                TextView share = uChip("分享小结图", true);
                share.setLayoutParams(new LinearLayout.LayoutParams(0, uDp(44), 1f));
                share.setOnClickListener(v -> {
                    if (png != null) LyricPoster.share(act, png);
                    else Toast.makeText(act, "图片生成失败", Toast.LENGTH_SHORT).show();
                });
                btns.addView(share);
                root.addView(btns);
                root.addView(uCloseBtn(dialog));
                uShowStyled(dialog, root, uDp(480));
            });
        }, "listen-stats-card").start();
    }

    void uShowBackupDialog() {
        final Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = uBox();
        root.addView(uTitle("备份与恢复数据"));
        TextView info = uLabel("备份内容：本地歌单（含导入歌单）、红心收藏、主题色/字体/EQ 音效/歌词偏移等偏好。\n\n"
                + "恢复采用「合并模式」：不会清空你现有的歌单和收藏，同名歌单自动合并去重，只补进缺少的曲目。", 12.5f);
        info.setPadding(0, uDp(8), 0, uDp(12));
        root.addView(info);

        TextView export = uChip("导出备份文件（保存到本地或网盘）", true);
        export.setTextSize(14);
        export.setBackgroundResource(R.drawable.bg_button_primary);
        export.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, uDp(46));
        elp.bottomMargin = uDp(10);
        export.setLayoutParams(elp);
        export.setOnClickListener(v -> {
            d.dismiss();
            try {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, BackupRestore.suggestedFileName());
                startActivityForResult(i, REQ_BACKUP_CREATE);
            } catch (Exception e) {
                uFallbackExportLocal();
            }
        });
        root.addView(export);

        TextView restore = uChip("从备份文件恢复（合并导入）", false);
        restore.setTextSize(14);
        restore.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, uDp(46)));
        restore.setOnClickListener(v -> {
            d.dismiss();
            try {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*");
                startActivityForResult(i, REQ_BACKUP_OPEN);
            } catch (Exception e) {
                Toast.makeText(act, "当前设备未提供系统文件选择器", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(restore);
        root.addView(uCloseBtn(d));
        uShowStyled(d, root, uDp(360));
    }

    void uFallbackExportLocal() {
        new Thread(() -> {
            try {
                java.io.File dir = getExternalFilesDir("shared");
                if (dir == null) dir = new java.io.File(getFilesDir(), "shared");
                if (!dir.exists()) dir.mkdirs();
                final java.io.File f = new java.io.File(dir, BackupRestore.suggestedFileName());
                byte[] bytes = BackupRestore.buildJson(act).toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                fos.write(bytes);
                fos.close();
                runOnUiThread(() -> {
                    try {
                        android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(act,
                                getPackageName() + ".fileprovider", f);
                        Intent send = new Intent(Intent.ACTION_SEND).setType("application/json")
                                .putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(send, "保存或分享备份文件"));
                    } catch (Exception e) {
                        AppDialog.info(act, "备份已生成", "保存位置：" + f.getAbsolutePath(), null);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(act, "备份失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "backup-fallback").start();
    }

static final int REQ_BACKUP_CREATE = 8101;

static final int REQ_BACKUP_OPEN = 8102;
}
