package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Aggregated second-level settings pages so MineActivity stays short and clean.
 *  mode "appearance": theme/lyric font/lyric offset/overlay in one card.
 *  mode "about": update check, diagnostics, privacy and release notes. */
public class HubActivity extends Activity {
    static final String MODE_APPEARANCE = "appearance";
    static final String MODE_ABOUT = "about";
    private static final String EXTRA_MODE = "hub_mode";

    private String mode = MODE_APPEARANCE;
    private LinearLayout content;
    private TextView checkUpdateVal;

    static void open(Activity from, String mode) {
        from.startActivity(new Intent(from, HubActivity.class).putExtra(EXTRA_MODE, mode));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String m = getIntent().getStringExtra(EXTRA_MODE);
        if (MODE_ABOUT.equals(m)) mode = MODE_ABOUT;
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (content != null) renderRows();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_screen);
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(10), dp(16), dp(6));
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_chevron_right);
        back.setRotation(180f);
        back.setColorFilter(getColor(R.color.text_secondary));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(24), dp(24)));

        TextView title = new TextView(this);
        title.setText(MODE_ABOUT.equals(mode) ? "关于与支持" : "外观与歌词");
        title.setTextSize(18f);
        title.setTextColor(getColor(R.color.text_primary));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(dp(12), 0, 0, 0);
        bar.addView(title);
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(10), dp(16), dp(28));
        sv.addView(content);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private void renderRows() {
        content.removeAllViews();
        TextView sub = new TextView(this);
        sub.setText(MODE_ABOUT.equals(mode)
                ? "版本更新、故障日志与隐私说明集中在这里。"
                : "主题外观、歌词字体字号、歌词偏移与桌面悬浮歌词，都收在这一页。");
        sub.setTextSize(12f);
        sub.setTextColor(getColor(R.color.text_secondary));
        sub.setLineSpacing(dp(4), 1f);
        content.addView(sub);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        card.setLayoutParams(lp);
        content.addView(card);

        SettingsPanels panels = new SettingsPanels(this, this::renderRows);
        if (MODE_APPEARANCE.equals(mode)) {
            int idx = ThemeColors.selectedIndex(this);
            String themeName = idx >= 0 && idx < ThemeColors.NAMES.length ? ThemeColors.NAMES[idx] : "默认";
            addRow(card, "主题色 · 深浅色 · 黑胶旋转", themeName, v -> panels.uShowQuickAppearanceDialog(), true);
            addRow(card, "歌词字体", FontManager.label(this), v ->
                    LyricFontPicker.show(this, this::renderRows), true);
            String tune = String.format(java.util.Locale.US, "%+.1fs", UserPrefs.lyricOffsetMs(this) / 1000f)
                    .replace("+0.0s", "0.0s") + " · " + UserPrefs.lyricFontPercent(this) + "%";
            addRow(card, "歌词字号与偏移", tune, v -> panels.uShowLyricTuneDialog(), true);
            boolean ovOn = getSharedPreferences("overlay", MODE_PRIVATE).getBoolean("enabled", false);
            addRow(card, "桌面歌词 · 开关与美化", ovOn ? "已开启" : "未开启",
                    v -> panels.uShowOverlayStyleDialog(), false);
        } else {
            addRow(card, "官方网站", "vkeys-music.pages.dev", v ->
                    WebsiteActivity.open(this), true);
            addRow(card, "检查更新", BuildConfig.VERSION_NAME, v -> {
                if (checkUpdateVal != null) Updater.checkFromUi(this, checkUpdateVal);
            }, true, val -> checkUpdateVal = val);
            addRow(card, "故障反馈 · 导出诊断日志", "一键导出", v ->
                    DiagLog.exportWithDialog(this), true);
            addRow(card, "隐私政策", "查看全文", v ->
                    startActivity(new Intent(this, PrivacyActivity.class)), true);
            addRow(card, "版本更新日志", "RELEASES", v ->
                    startActivity(new Intent(this, AboutActivity.class)), false);
        }
    }

    private void addRow(LinearLayout card, String label, String val, View.OnClickListener click, boolean divider) {
        addRow(card, label, val, click, divider, null);
    }

    private interface ValRef { void onVal(TextView v); }

    private void addRow(LinearLayout card, String label, String val, View.OnClickListener click,
                        boolean divider, ValRef ref) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), 0, dp(16), 0);
        r.setBackgroundResource(android.R.drawable.list_selector_background);
        r.setClickable(true);
        r.setOnClickListener(click);

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(14f);
        t.setTextColor(getColor(R.color.text_primary));
        r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setText(val);
        v.setTextSize(12f);
        v.setMaxLines(1);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setTextColor(getColor(R.color.text_muted));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlp.rightMargin = dp(6);
        r.addView(v, vlp);
        if (ref != null) ref.onVal(v);

        ImageView chev = new ImageView(this);
        chev.setImageResource(R.drawable.ic_chevron_right);
        chev.setColorFilter(getColor(R.color.text_muted));
        r.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));

        card.addView(r, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56)));
        if (divider) {
            View d = new View(this);
            d.setBackgroundColor(getColor(R.color.text_muted));
            d.setAlpha(0.18f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 1);
            dlp.leftMargin = dp(16);
            card.addView(d, dlp);
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
