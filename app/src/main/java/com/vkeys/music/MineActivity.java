package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mine);

        fontValue = findViewById(R.id.mineFontValue);
        aiValue = findViewById(R.id.mineAiValue);
        aiHint = findViewById(R.id.mineAiHint);
        TextView version = findViewById(R.id.mineVersion);
        if (version != null) version.setText(BuildConfig.VERSION_NAME);
        renderFontValue();
        renderAi();

        findViewById(R.id.mineFont).setOnClickListener(v -> chooseFont());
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

    /** Two-option chooser; each option is previewed in its own typeface. */
    private void chooseFont() {
        if (!FontManager.assetAvailable(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("字体不可用")
                    .setMessage("字体文件缺失，已回退到系统字体。")
                    .setPositiveButton("好", null)
                    .show();
            return;
        }
        String[] options = new String[]{"系统字体", "霞鹜文楷（歌词）"};
        int checked = FontManager.ID_WENKAI.equals(FontManager.selectedId(this)) ? 1 : 0;
        new AlertDialog.Builder(this)
                .setTitle("歌词字体")
                .setSingleChoiceItems(options, checked, (dialog, which) -> {
                    FontManager.select(this, which == 1 ? FontManager.ID_WENKAI
                            : FontManager.ID_SYSTEM);
                    renderFontValue();
                    dialog.dismiss();
                    android.widget.Toast.makeText(this, "已切换为 " + options[which],
                            android.widget.Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The font can also be changed from elsewhere; keep the row truthful.
        renderFontValue();
        // Same for the AI provider: it may have just been configured in settings.
        renderAi();
    }
}
