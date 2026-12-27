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
    private ImageView mineAvatar;
    private TextView mineAccountTitle;
    private TextView mineAccountHint;
    private TextView mineAccountBadge;
    private TextView minePrivacyValue;
    private TextView mineLyricTuneValue, mineSleepValue, mineDataSaverValue;
    private TextView mineOverlayValue, mineAppearanceValue, mineStatsValue;
    private String loadingAvatarUrl = "";
    private final Runnable accountProfileListener = new Runnable() {
        @Override public void run() {
            if (!isFinishing()) renderAccountProfile();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mine);
        ScreenSize.adaptBottomDock(this);

        TabNav.hideBack(this, R.id.backButton);
        TabNav.bind(this, TabNav.MINE);

        aiValue = findViewById(R.id.mineAiValue);
        cacheValue = findViewById(R.id.mineCacheValue);
        audioFxValue = findViewById(R.id.mineAudioFxValue);
        mineAvatar = findViewById(R.id.mineAvatar);
        if (mineAvatar != null) {
            mineAvatar.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(android.view.View view, android.graphics.Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            mineAvatar.setClipToOutline(true);
            mineAvatar.setImageTintList(null);
        }
        mineAccountTitle = findViewById(R.id.mineAccountTitle);
        mineAccountHint = findViewById(R.id.mineAccountHint);
        mineAccountBadge = findViewById(R.id.mineAccountBadge);

        renderAi();
        renderCache();
        renderAudioFx();

        View mineAccount = findViewById(R.id.mineAccount);
        if (mineAccount != null) mineAccount.setOnClickListener(v ->
                startActivity(new Intent(this, AuthActivity.class)));
        View appHub = findViewById(R.id.mineAppearanceHub);
        if (appHub != null) appHub.setOnClickListener(v ->
                HubActivity.open(this, HubActivity.MODE_APPEARANCE));
        View ds = findViewById(R.id.mineDataSaver);
        if (ds != null) ds.setOnClickListener(v -> showDataSaverPanel());
        View fx = findViewById(R.id.mineAudioFx);
        if (fx != null) fx.setOnClickListener(v -> showAudioFxDialog());
        View cache = findViewById(R.id.mineCache);
        if (cache != null) cache.setOnClickListener(v -> showCacheDialog());
        View backup = findViewById(R.id.mineBackup);
        if (backup != null) backup.setOnClickListener(v -> showBackupPanel());
        View stats = findViewById(R.id.mineListenStats);
        if (stats != null) stats.setOnClickListener(v ->
                startActivity(new Intent(this, ListenReportActivity.class)));
        View ai = findViewById(R.id.mineAi);
        if (ai != null) ai.setOnClickListener(v -> startActivity(new Intent(this, AiActivity.class)));
        View about = findViewById(R.id.mineAboutHub);
        if (about != null) about.setOnClickListener(v ->
                HubActivity.open(this, HubActivity.MODE_ABOUT));
        TextView checkVal = findViewById(R.id.mineCheckUpdateValue);
        if (checkVal != null) checkVal.setText(BuildConfig.VERSION_NAME);

        View groupRow = findViewById(R.id.mineGroup);
        if (groupRow != null) {
            groupRow.setOnClickListener(v -> OfficialGroup.showNotice(this));
            groupRow.setOnLongClickListener(v -> {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(
                            "VKeys 官方群号", OfficialGroup.NUMBER));
                    Toast.makeText(this, "已复制群号 " + OfficialGroup.NUMBER,
                            Toast.LENGTH_SHORT).show();
                }
                return true;
            });
        }
        View share = findViewById(R.id.mineShare);
        if (share != null) share.setOnClickListener(v -> OfficialGroup.showShare(this));
        View website = findViewById(R.id.mineWebsite);
        if (website != null) website.setOnClickListener(v -> WebsiteActivity.open(this));

        final long[] taps = new long[3];
        final int[] tapCount = {0};
        findViewById(R.id.mineBrand).setOnClickListener(v -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - taps[0] > 1200L) tapCount[0] = 0;
            taps[0] = taps[1]; taps[1] = taps[2]; taps[2] = now;
            if (++tapCount[0] >= 3) {
                tapCount[0] = 0;
                startActivity(new Intent(this, NewYearActivity.class));
            }
        });
        AccountProfile.addListener(accountProfileListener);
        renderAccountProfile();
        onSettingsChanged();
    }

    /** 官方群公告弹窗（与启动自动提示共用 OfficialGroup）。 */
    private void showOfficialGroup() {
        if (isFinishing()) return;
        OfficialGroup.show(this);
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
        renderAi();
        renderCache();
        renderAudioFx();
        renderAccountProfile();
        AccountProfile.refreshAsync(this, false);
        onSettingsChanged();
    }

    @Override
    protected void onDestroy() {
        AccountProfile.removeListener(accountProfileListener);
        super.onDestroy();
    }

    /** 平台账号卡片：≥1 个有效授权时展示最早授权账号头像与昵称；0 个授权保持默认未登录样式。 */
    private void renderAccountProfile() {
        if (mineAvatar == null) return;
        String platform = CookieStore.earliestLoggedInPlatform(this);
        if (platform == null) {
            loadingAvatarUrl = "";
            mineAvatar.setTag(null);
            int pad = Math.round(12 * getResources().getDisplayMetrics().density);
            mineAvatar.setPadding(pad, pad, pad, pad);
            mineAvatar.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            mineAvatar.clearColorFilter();
            mineAvatar.setImageTintList(null);
            mineAvatar.setImageTintMode(null);
            android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(getColor(R.color.text_primary));
            mineAvatar.setImageTintList(tint);
            mineAvatar.setImageResource(R.drawable.ic_nav_person);
            mineAccountTitle.setText("平台账号授权");
            mineAccountHint.setText("登录后可拉取云端歌单");
            if (mineAccountBadge != null) mineAccountBadge.setText("");
            return;
        }

        AccountProfile.Profile mainProf = AccountProfile.getCached(this, platform);
        String nick = (mainProf != null && !mainProf.nickname.isEmpty())
                ? mainProf.nickname : AccountProfile.platformLabel(platform) + " 已授权";
        mineAccountTitle.setText(nick);

        StringBuilder sub = new StringBuilder();
        for (String p : new String[]{CookieStore.BILIBILI, CookieStore.NETEASE, CookieStore.TENCENT}) {
            if (!CookieStore.isLoggedIn(this, p)) continue;
            if (sub.length() > 0) sub.append(" · ");
            AccountProfile.Profile cp = AccountProfile.getCached(this, p);
            sub.append(AccountProfile.platformLabel(p));
            if (cp != null && !cp.nickname.isEmpty()) sub.append("·").append(cp.nickname);
        }
        mineAccountHint.setText(sub.toString());
        if (mineAccountBadge != null) mineAccountBadge.setText("已连接");

        String avatarUrl = mainProf != null ? mainProf.avatarUrl : "";
        if (!avatarUrl.isEmpty()) {
            if (avatarUrl.equals(mineAvatar.getTag())) return; // 已是这张图
            loadingAvatarUrl = avatarUrl;
            mineAvatar.setTag(avatarUrl);
            new Thread(() -> {
                android.graphics.Bitmap bmp = ImageLoader.bitmapSync(avatarUrl);
                runOnUiThread(() -> {
                    if (isFinishing() || !avatarUrl.equals(loadingAvatarUrl)) return;
                    if (bmp != null) {
                        mineAvatar.setImageTintList(null);
                        mineAvatar.setImageTintMode(null);
                        mineAvatar.clearColorFilter();
                        mineAvatar.setPadding(0, 0, 0, 0);
                        mineAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        mineAvatar.setImageBitmap(bmp);
                    }
                });
            }, "mine-avatar-load").start();
        } else {
            // 有昵称暂未取得头像 URL 时，图标保持默认可读
            mineAvatar.setImageTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.text_primary)));
        }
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
            eqName = eq == AudioEffects.PRESET_CUSTOM ? "自定义EQ"
                    : (eq >= 0 && eq < AudioEffects.PRESET_NAMES.length
                    ? AudioEffects.PRESET_NAMES[eq] : "关闭");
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

    /** 缓存管理：容量上限可调、清理、已缓存列表单曲删除、红心优先保留提示。 */








    /** 音频增强：交叉淡化时长 + 响度归一化开关，统一卡片风格。 */

    // ---------------- 新增面板：偏移/字号、睡眠、省流、悬浮歌词美化、外观、听歌报告、备份 ----------------

    private void renderExtraSummaries() {
        TextView dsVal = findViewById(R.id.mineDataSaverValue);
        if (dsVal != null) {
            int qm = UserPrefs.cacheQualityMode(this);
            String[] qn = {"省流96k", "标准128k", "高品192k"};
            dsVal.setText(qn[qm < 0 || qm > 2 ? 1 : qm]);
        }
        TextView appVal = findViewById(R.id.mineAppearanceValue);
        if (appVal != null) {
            int idx = ThemeColors.selectedIndex(this);
            appVal.setText(idx >= 0 && idx < ThemeColors.NAMES.length ? ThemeColors.NAMES[idx] : "主题与歌词");
        }
        TextView stVal = findViewById(R.id.mineStatsValue);
        if (stVal != null) stVal.setText("查看报告");
        renderAudioFx();
    }





















    // ---- 2. 歌词偏移与字号 ----


    // ---- 4. 睡眠定时 ----


    // ---- 1. 流量与省流 ----


    // ---- 5. 桌面歌词开关与美化 ----


    // ---- 6. 外观快捷 ----


    // ---- 7. 听歌统计与小结卡片 ----


    // ---- 9. 数据备份与恢复（SAF 文件选择） ----



    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        if (requestCode == SettingsPanels.REQ_BACKUP_CREATE) {
            new Thread(() -> {
                try {
                    BackupRestore.writeToUri(this, uri);
                    runOnUiThread(() -> {
                        if (!isFinishing()) AppDialog.info(this, "备份成功",
                                "备份文件已保存到你选择的位置。换机时把该文件传过去即可恢复。", null);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (!isFinishing()) AppDialog.info(this, "备份失败", e.getMessage(), null);
                    });
                }
            }, "backup-write").start();
        } else if (requestCode == SettingsPanels.REQ_BACKUP_OPEN) {
            Toast.makeText(this, "正在读取备份并合并数据…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try {
                    final BackupRestore.ResultSummary sum = BackupRestore.restoreFromUri(this, uri);
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        AccentSkin.apply(this);
                        renderFontValue();
                        renderAudioFx();
                        renderAccountProfile();
                        renderExtraSummaries();
                        AppDialog.info(this, "恢复完成（已合并）",
                                "歌单已合并 " + sum.playlistsMerged + " 个，新增曲目 " + sum.songsMerged
                                        + " 首；新增红心 " + sum.favsAdded + " 首"
                                        + (sum.settingsApplied ? "；主题/字体/音效/歌词偏好已还原" : "") + "。",
                                null);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (!isFinishing()) AppDialog.info(this, "恢复失败",
                                "无法解析备份：" + e.getMessage(), null);
                    });
                }
            }, "backup-restore").start();
        }
    }


    private void showCacheDialog() { new SettingsPanels(this, this::onSettingsChanged).showCacheDialog(); }
    private void showAudioFxDialog() { new SettingsPanels(this, this::onSettingsChanged).showAudioFxDialog(); }
    private void showDataSaverPanel() { new SettingsPanels(this, this::onSettingsChanged).uShowDataSaverDialog(); }
    private void showBackupPanel() { new SettingsPanels(this, this::onSettingsChanged).uShowBackupDialog(); }
    private void onSettingsChanged() {
        renderAudioFx();
        renderExtraSummaries();
        renderFontValue();
    }

}
