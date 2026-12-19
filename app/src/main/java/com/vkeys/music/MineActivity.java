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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mine);

        findViewById(R.id.backButton).setOnClickListener(v -> finish());

        fontValue = findViewById(R.id.mineFontValue);
        aiValue = findViewById(R.id.mineAiValue);
        aiHint = findViewById(R.id.mineAiHint);
        cacheValue = findViewById(R.id.mineCacheValue);
        TextView version = findViewById(R.id.mineVersion);
        if (version != null) version.setText(BuildConfig.VERSION_NAME);
        renderFontValue();
        renderAi();
        renderCache();

        findViewById(R.id.mineFont).setOnClickListener(v -> chooseFont());
        findViewById(R.id.mineCache).setOnClickListener(v -> showCacheDialog());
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

    /** Shows whether the 豆包 session behind the background flow is ready. */
    private void renderAi() {
        if (aiValue == null) return;
        boolean loggedIn = DoubaoBackground.get().hasSession();
        aiValue.setText(loggedIn ? "AI 助手 · 已登录" : "未登录");
        aiValue.setTextColor(getColor(loggedIn ? R.color.accent : R.color.text_muted));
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
}
