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
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * "Mine" page: account entry, playback settings (lyric font switch, sources) and About.
 *
 * <p>The font row is a real, working switch: the choice is persisted by {@link FontManager} and
 * takes effect on the lyric views the next time they are opened.</p>
 */
public class MineActivity extends Activity {
    private TextView fontValue;
    private TextView aiValue;
    private TextView aiHint;
    private TextView cacheValue;
    private TextView audioFxValue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mine);

        findViewById(R.id.backButton).setOnClickListener(v -> finish());

        fontValue = findViewById(R.id.mineFontValue);
        aiValue = findViewById(R.id.mineAiValue);
        aiHint = findViewById(R.id.mineAiHint);
        cacheValue = findViewById(R.id.mineCacheValue);
        audioFxValue = findViewById(R.id.mineAudioFxValue);
        TextView version = findViewById(R.id.mineVersion);
        if (version != null) version.setText(BuildConfig.VERSION_NAME);
        renderFontValue();
        renderAi();
        renderCache();
        renderAudioFx();

        findViewById(R.id.mineFont).setOnClickListener(v -> chooseFont());
        findViewById(R.id.mineCache).setOnClickListener(v -> showCacheDialog());
        findViewById(R.id.mineAudioFx).setOnClickListener(v -> showAudioFxDialog());
        View groupRow = findViewById(R.id.mineGroup);
        if (groupRow != null) {
            groupRow.setOnClickListener(v -> showOfficialGroup());
            groupRow.setOnLongClickListener(v -> {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(
                            "VKeys 官方群号", OFFICIAL_GROUP_NUMBER));
                    Toast.makeText(this, "已复制群号 " + OFFICIAL_GROUP_NUMBER,
                            Toast.LENGTH_SHORT).show();
                }
                return true;
            });
        }
        findViewById(R.id.mineAbout).setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));
        findViewById(R.id.mineSupport).setOnClickListener(v ->
                startActivity(new Intent(this, AboutSupportActivity.class)));
        findViewById(R.id.mineSources).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.mineAccount).setOnClickListener(v ->
                startActivity(new Intent(this, AuthActivity.class)));
        findViewById(R.id.mineAi).setOnClickListener(v ->
                startActivity(new Intent(this, AiActivity.class)));
    }

    /** 官方群号与入群直链（QQ 群官方分享链接）。 */
    static final String OFFICIAL_GROUP_NUMBER = "1141702161";
    static final String OFFICIAL_GROUP_URL =
            "https://qun.qq.com/universal-share/share?ac=1"
                    + "&authKey=tMTEX8wFl8iubWTQAOvVBSQDUIcuLKM1mXOqsNNHbG5HDW8ped%2BewejoHAwb%2F6p%2F"
                    + "&busi_data=eyJncm91cENvZGUiOiIxMTQxNzAyMTYxIiwidG9rZW4iOiJ1cjNwSW96cyt1L3c4S1VBenR5SmZyOXRYM0JOTTBmYjUyMnZpZlFwS0NraTBwTHI3VjF1SkdsWWJFTzB6OVBPIiwidWluIjoiODExNDQ4MzIzIn0%3D"
                    + "&data=UPLjfvBjQafWfZdPEufMe8hrIWo9W-6XXdDEHYDT2CgxuD-SSVBdU0P6iHS48xfJJoqPz2IOThSe1qrr372vEg"
                    + "&svctype=4&tempid=h5_group_info";

    /** 官方群公告 + 一键入群。 */
    private void showOfficialGroup() {
        if (isFinishing()) return;
        String notice = "官方群号：" + OFFICIAL_GROUP_NUMBER + "\n\n"
                + "【群公告】\n"
                + "欢迎加入 VKeys 音乐官方群！\n"
                + "· 使用中遇到 BUG、播放失败或界面问题，欢迎直接进群反馈，我们会尽快处理；\n"
                + "· 新版本发布、功能预告和更新公告会在群里第一时间通知；\n"
                + "· 也欢迎来群里点歌、聊音乐、提功能建议。\n"
                + "如果觉得 VKeys 音乐好用，希望你能把它推荐给身边的朋友，让更多人听到喜欢的歌。\n"
                + "感谢每一份支持与传播！";
        AppDialog.confirm(this, "VKeys 音乐官方群", notice, "加入群聊", this::openOfficialGroup);
    }

    /** 用系统浏览器 / QQ 打开入群直链；打不开就复制链接并提示。 */
    private void openOfficialGroup() {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(OFFICIAL_GROUP_URL));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        "VKeys 官方群链接", OFFICIAL_GROUP_URL));
            }
            Toast.makeText(this, "没有可打开链接的应用，已复制入群链接和群号 "
                    + OFFICIAL_GROUP_NUMBER, Toast.LENGTH_LONG).show();
        }
    }

    /** Shows whether the 豆包 session behind the background flow is ready. */
    private void renderAi() {
        if (aiValue == null) return;
        boolean loggedIn = DoubaoBackground.get().hasSession();
        aiValue.setText(loggedIn ? "AI 助手 · 已登录" : "未登录");
        aiValue.setTextColor((loggedIn ? ThemeColors.accent(this) : getColor(R.color.text_muted)));
        if (aiHint != null) {
            aiHint.setText(loggedIn
                    ? "一键让 AI 助手按你的口味挑 20 首"
                    : "先去设置里登录一次 AI 助手");
        }
    }

    private void renderFontValue() {
        if (fontValue == null) return;
        fontValue.setText(FontManager.label(this));
        // Apply the chosen face to the value itself, so the row previews the selection.
        android.graphics.Typeface face = FontManager.lyricTypeface(this);
        if (face != null) fontValue.setTypeface(face);
    }

    /** Same picker as the lyrics page, so the two entry points cannot drift apart. */
    private void chooseFont() {
        LyricFontPicker.show(this, this::renderFontValue);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The font can also be changed from elsewhere; keep the row truthful.
        renderFontValue();
        // Same for the AI provider: it may have just been configured in settings.
        renderAi();
        renderCache();
        renderAudioFx();
    }

    /** 音频增强行的当前摘要：交叉淡化时长 + 响度开关。 */
    private void renderAudioFx() {
        if (audioFxValue == null) return;
        int ms = PlaybackService.readCrossfadeMs(this);
        String fade = ms <= 0 ? "淡化关" : (ms / 1000) + "s 淡化";
        String loud = PlaybackService.readLoudnessEnabled(this) ? "响度开" : "响度关";
        String eqName;
        if (AudioEffects.isAuto(this)) {
            eqName = "音效自动";
        } else {
            int eq = AudioEffects.loadPreset(this);
            eqName = eq >= 0 && eq < AudioEffects.PRESET_NAMES.length
                    ? AudioEffects.PRESET_NAMES[eq] : "关闭";
        }
        audioFxValue.setText(fade + " · " + loud + " · " + eqName);
    }

    /** Updates the 缓存管理 row with the current audio-cache usage. */
    private void renderCache() {
        if (cacheValue == null) return;
        int count = AudioCache.count(this);
        long bytes = AudioCache.totalBytes(this);
        cacheValue.setText(count == 0 ? "无缓存"
                : count + " 首 · " + LocalLibrary.sizeLabel(bytes));
    }

    /** 缓存管理：应用内统一风格卡片（与字体选择弹窗一致），替代系统 AlertDialog。 */
    private void showCacheDialog() {
        if (isFinishing()) return;
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_cache);

        final TextView audioValue = dialog.findViewById(R.id.cacheAudioValue);
        final TextView coverValue = dialog.findViewById(R.id.cacheCoverValue);
        refreshCacheDialog(audioValue, coverValue);

        dialog.findViewById(R.id.cacheClearAudio).setOnClickListener(v -> {
            AudioCache.clear(this);
            renderCache();
            refreshCacheDialog(audioValue, coverValue);
            Toast.makeText(this, "已清空音频缓存", Toast.LENGTH_SHORT).show();
        });
        dialog.findViewById(R.id.cacheClearCover).setOnClickListener(v -> {
            ImageLoader.clearDisk(this);
            renderCache();
            refreshCacheDialog(audioValue, coverValue);
            Toast.makeText(this, "已清除封面缓存", Toast.LENGTH_SHORT).show();
        });
        dialog.findViewById(R.id.cacheDialogClose).setOnClickListener(v -> dialog.dismiss());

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

    /** Refreshes the two usage figures inside the open cache dialog. */
    private void refreshCacheDialog(TextView audioValue, TextView coverValue) {
        if (audioValue != null) {
            int count = AudioCache.count(this);
            long audioBytes = AudioCache.totalBytes(this);
            audioValue.setText(count == 0
                    ? "无缓存"
                    : count + " 首 · " + LocalLibrary.sizeLabel(audioBytes));
        }
        if (coverValue != null) {
            long covers = ImageLoader.diskBytes(this);
            coverValue.setText(covers <= 0 ? "无" : LocalLibrary.sizeLabel(covers));
        }
    }

    /** 音频增强：交叉淡化时长 + 响度归一化开关，统一卡片风格。 */
    private void showAudioFxDialog() {
        if (isFinishing()) return;
        final Dialog dialog = new Dialog(this);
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
            final int current = PlaybackService.readCrossfadeMs(this);
            for (int i = 0; i < choices.length; i++) {
                final int ms = choices[i];
                TextView chip = new TextView(this);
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
                    PlaybackService.writeCrossfadeMs(this, ms);
                    renderAudioFx();
                    redraw[0].run();
                });
                options.addView(chip);
            }
        };
        redraw[0].run();

        // 均衡器：第一个胶囊是"自动"（按每首歌的声学画像差异化处理），后面是 8 个手动预设。
        final LinearLayout eqRow1 = dialog.findViewById(R.id.fxEqRow1);
        final LinearLayout eqRow2 = dialog.findViewById(R.id.fxEqRow2);
        final Runnable[] redrawEq = new Runnable[1];
        redrawEq[0] = () -> {
            eqRow1.removeAllViews();
            eqRow2.removeAllViews();
            final boolean auto = AudioEffects.isAuto(this);
            final int current = AudioEffects.loadPreset(this);
            final String[] chips = new String[AudioEffects.PRESET_NAMES.length + 1];
            chips[0] = "自动";
            System.arraycopy(AudioEffects.PRESET_NAMES, 0, chips, 1,
                    AudioEffects.PRESET_NAMES.length);
            for (int i = 0; i < chips.length; i++) {
                final int slot = i;
                TextView chip = new TextView(this);
                chip.setText(chips[i]);
                chip.setGravity(android.view.Gravity.CENTER);
                chip.setTextSize(11);
                chip.setPadding(2, 12, 2, 12);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i % 5 > 0) lp.leftMargin = 5;
                chip.setLayoutParams(lp);
                boolean selected = slot == 0 ? auto : (!auto && current == slot - 1);
                chip.setBackgroundResource(selected
                        ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
                chip.setTextColor(getResources().getColor(selected
                        ? android.R.color.white : R.color.text_secondary));
                chip.setOnClickListener(v -> {
                    Intent eq = new Intent(this, PlaybackService.class);
                    if (slot == 0) {
                        eq.setAction(PlaybackService.ACTION_SET_EQ_AUTO);
                        eq.putExtra(PlaybackService.EXTRA_EQ_AUTO, true);
                    } else {
                        eq.setAction(PlaybackService.ACTION_SET_EQ);
                        eq.putExtra(PlaybackService.EXTRA_EQ_PRESET, slot - 1);
                        // 选手动预设即关闭自动模式（广播里带上，一次性关掉）。
                        eq.putExtra(PlaybackService.EXTRA_EQ_AUTO, false);
                    }
                    startService(eq);
                    renderAudioFx();
                    redrawEq[0].run();
                });
                (i < 5 ? eqRow1 : eqRow2).addView(chip);
            }
        };
        redrawEq[0].run();

        final Runnable refreshLoud = () -> {
            boolean on = PlaybackService.readLoudnessEnabled(this);
            loudToggle.setText(on ? "响度归一化：开" : "响度归一化：关");
            loudToggle.setTextColor(on ? ThemeColors.accent(this)
                    : getResources().getColor(R.color.text_secondary));
        };
        refreshLoud.run();
        loudToggle.setOnClickListener(v -> {
            boolean next = !PlaybackService.readLoudnessEnabled(this);
            PlaybackService.writeLoudnessEnabled(this, next);
            refreshLoud.run();
            renderAudioFx();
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
}
