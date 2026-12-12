package com.vkeys.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 「外观 → 个性化」: every knob that changes how VKeys looks.
 *
 * <p>Rows are built in code rather than declared in XML because each one carries its own live
 * preview, and adding a knob should be a single method, not a layout edit plus a binding.</p>
 *
 * <p>Changes are written straight to {@link Appearance}; surfaces read them when they are next
 * drawn or re-created, so nothing needs a restart.</p>
 */
public class AppearanceActivity extends Activity {

    private LinearLayout container;
    private static final int ACCENT = 0xFFFF6B35;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_appearance);
        container = findViewById(R.id.appearanceContainer);
        findViewById(R.id.appearanceReset).setOnClickListener(v -> confirmReset());
        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        build();
    }

    // ---------------------------------------------------------------------------------
    // Row builders
    // ---------------------------------------------------------------------------------

    private void build() {
        container.removeAllViews();

        sectionLabel("主题");
        sectionHint("深色、浅色或跟随系统。切换后部分界面需要重新进入才会完全换色。");
        themeModeRow();

        sectionLabel("主题色");
        sectionHint("强调色用于播放按钮、进度条、选中态与歌词高亮。");
        accentRow();

        sectionLabel("歌词");
        sectionHint("桌面歌词与歌词页共用的字号；桌面歌词单独可调。");
        sizeRow("当前行字号", Appearance.KEY_ACTIVE_SP, Appearance.DEFAULT_ACTIVE_SP, 12, 30, 1);
        sizeRow("下一行字号", Appearance.KEY_NEXT_SP, Appearance.DEFAULT_NEXT_SP, 9, 22, 1);

        sectionLabel("桌面歌词");
        sectionHint("锁定时点击穿透到桌面；解锁后可拖动。");
        switchRow("逐字高亮", "随播放进度给当前行做卡拉 OK 染色",
                Appearance.KEY_KARAOKE, Appearance.karaoke(this));
        switchRow("显示下一行", "在当前行下方预览下一句",
                Appearance.KEY_OVERLAY_NEXT, Appearance.overlayNextLine(this));
        switchRow("显示进度条", "在当前行下方画一条细进度条",
                Appearance.KEY_OVERLAY_RAIL, Appearance.overlayRail(this));
        switchRow("按下时隐藏按钮", "手指按住时淡出锁与拖动把手，减少遮挡",
                Appearance.KEY_OVERLAY_FADE, Appearance.overlayFade(this));

        sectionLabel("播放器");
        sectionHint("影响播放页唱片与封面显示。");
        backdropRow();
        switchRow("黑胶旋转", "播放时唱片转动，暂停时停下",
                Appearance.KEY_VINYL_SPIN, Appearance.vinylSpin(this));
        cornerRow();

        sectionLabel("预览");
        previewCard();
    }

    private void sectionLabel(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(0xFFF2F3F5);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        view.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        view.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(22);
        view.setLayoutParams(lp);
        container.addView(view);
    }

    private void sectionHint(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(0xFF7E838C);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        view.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        lp.bottomMargin = dp(10);
        view.setLayoutParams(lp);
        container.addView(view);
    }

    /** Three-way theme mode: follow system / dark / light. */
    private void themeModeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(4), dp(2), dp(4), dp(2));
        final int current = Appearance.themeMode(this);
        for (int i = 0; i < Appearance.MODE_NAMES.length; i++) {
            final int mode = i;
            TextView chip = new TextView(this);
            chip.setText(Appearance.MODE_NAMES[i]);
            chip.setGravity(Gravity.CENTER);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            boolean selected = current == mode;
            chip.setTextColor(selected ? 0xFF121214 : 0xFFB2B6BE);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            bg.setColor(selected ? ThemeColors.accent(this) : 0xFF232428);
            chip.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            lp.rightMargin = dp(8);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                Appearance.setThemeMode(this, mode);
                Appearance.applyThemeMode(this);
                Toast.makeText(this, "已切换为" + Appearance.MODE_NAMES[mode],
                        Toast.LENGTH_SHORT).show();
                // Recreate so the resource-qualified colours actually reload.
                recreate();
            });
            row.addView(chip);
        }
        container.addView(row);
    }

    /** Swatch grid: every preset as a tappable circle, the current one ringed. */
    private void accentRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int current = ThemeColors.selectedIndex(this);
        for (int i = 0; i < ThemeColors.COLORS.length; i++) {
            final int index = i;
            ImageView dot = new ImageView(this);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(ThemeColors.COLORS[i]);
            bg.setStroke(dp(i == current ? 3 : 0), i == current ? 0xFFFFFFFF : 0x00000000);
            dot.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38));
            lp.rightMargin = dp(12);
            dot.setLayoutParams(lp);
            dot.setOnClickListener(v -> {
                ThemeColors.select(this, index);
                Toast.makeText(this, "已切换为 " + ThemeColors.NAMES[index],
                        Toast.LENGTH_SHORT).show();
                build();
            });
            row.addView(dot);
        }
        container.addView(row);

        TextView name = new TextView(this);
        name.setText(ThemeColors.NAMES[current]);
        name.setTextColor(ThemeColors.accent(this));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        name.setLayoutParams(lp);
        container.addView(name);
    }

    /** Picks a personal backdrop for the player, or clears the current one. */
    private void backdropRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setBackground(cardBackground());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText("播放页底图");
        name.setTextColor(0xFFF2F3F5);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        texts.addView(name);

        TextView detail = new TextView(this);
        boolean has = CustomBackdrop.hasImage(this);
        detail.setText(has ? "已设置 · 点击更换或长按清除" : "用你自己的图片替换封面取色的背景");
        detail.setTextColor(0xFF7E838C);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        detail.setPadding(0, dp(3), 0, 0);
        texts.addView(detail);
        row.addView(texts);

        row.setOnClickListener(v -> pickBackdrop());
        row.setOnLongClickListener(v -> {
            if (CustomBackdrop.hasImage(this)) {
                new AlertDialog.Builder(this)
                        .setTitle("清除底图")
                        .setMessage("播放页会回到根据封面自动取色的背景。")
                        .setPositiveButton("清除", (dialog, which) -> {
                            CustomBackdrop.clear(this);
                            Toast.makeText(this, "已清除", Toast.LENGTH_SHORT).show();
                            build();
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
            return true;
        });
        container.addView(row);
    }

    /** Opens the system image picker for the player backdrop. */
    private void pickBackdrop() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, REQUEST_BACKDROP);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_BACKDROP || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        if (CustomBackdrop.importFrom(this, uri)) {
            Toast.makeText(this, "底图已更新", Toast.LENGTH_SHORT).show();
            build();
        } else {
            Toast.makeText(this, "这张图片读不出来，换一张试试", Toast.LENGTH_SHORT).show();
        }
    }

    private static final int REQUEST_BACKDROP = 4101;

    /** A labelled seek bar with a live numeric readout. */
    private void sizeRow(String label, String key, float fallback, float min, float max,
                         float step) {
        SharedPreferences prefs = Appearance.prefs(this);
        float value = prefs.getFloat(key, fallback);

        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blockLp.topMargin = dp(12);
        block.setLayoutParams(blockLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(label);
        title.setTextColor(0xFFF2F3F5);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);

        TextView readout = new TextView(this);
        readout.setText(String.format(java.util.Locale.US, "%.0fsp", value));
        readout.setTextColor(ACCENT);
        readout.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        head.addView(readout);
        block.addView(head);

        SeekBar bar = new SeekBar(this);
        int steps = Math.round((max - min) / step);
        bar.setMax(steps);
        bar.setProgress(Math.round((value - min) / step));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float resolved = min + progress * step;
                readout.setText(String.format(java.util.Locale.US, "%.0fsp", resolved));
                if (fromUser) {
                    prefs.edit().putFloat(key, resolved).apply();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        block.addView(bar);
        container.addView(block);
    }

    /** Boolean row: title, explanation and a switch. */
    private void switchRow(String title, String hint, String key, boolean fallback) {
        SharedPreferences prefs = Appearance.prefs(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setBackground(cardBackground());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(0xFFF2F3F5);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        texts.addView(name);

        TextView detail = new TextView(this);
        detail.setText(hint);
        detail.setTextColor(0xFF7E838C);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        detail.setPadding(0, dp(3), 0, 0);
        texts.addView(detail);
        row.addView(texts);

        Switch toggle = new Switch(this);
        toggle.setChecked(prefs.getBoolean(key, fallback));
        toggle.setOnCheckedChangeListener((button, checked) ->
                prefs.edit().putBoolean(key, checked).apply());
        row.addView(toggle);

        container.addView(row);
    }

    /** Artwork corner radius, shown on a live rounded square. */
    private void cornerRow() {
        SharedPreferences prefs = Appearance.prefs(this);
        int value = prefs.getInt(Appearance.KEY_ART_CORNER, Appearance.DEFAULT_ART_CORNER);

        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blockLp.topMargin = dp(10);
        block.setLayoutParams(blockLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("封面圆角");
        title.setTextColor(0xFFF2F3F5);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);

        TextView readout = new TextView(this);
        readout.setText(value + "dp");
        readout.setTextColor(ACCENT);
        readout.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        head.addView(readout);
        block.addView(head);

        SeekBar bar = new SeekBar(this);
        bar.setMax(36);
        bar.setProgress(value);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                readout.setText(progress + "dp");
                if (fromUser) {
                    prefs.edit().putInt(Appearance.KEY_ART_CORNER, progress).apply();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        block.addView(bar);
        container.addView(block);
    }

    /** A live sample that shows the current accent and lyric sizes at a glance. */
    private void previewCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(16), dp(22), dp(16), dp(22));
        card.setBackground(cardBackground());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        card.setLayoutParams(lp);

        TextView active = new TextView(this);
        active.setText("这一段是我最喜欢的歌词");
        active.setTextColor(0xFFFFFFFF);
        active.setTextSize(TypedValue.COMPLEX_UNIT_SP, Appearance.activeSp(this));
        active.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        active.setShadowLayer(dp(4), 0, dp(1), 0xB3000000);
        card.addView(active);

        TextView next = new TextView(this);
        next.setText("下一句也会显示在这里");
        next.setTextColor(0xB3FFFFFF);
        next.setTextSize(TypedValue.COMPLEX_UNIT_SP, Appearance.nextSp(this));
        next.setPadding(0, dp(8), 0, 0);
        card.addView(next);

        View rail = new View(this);
        GradientDrawable railBg = new GradientDrawable();
        railBg.setColor(ThemeColors.accent(this));
        railBg.setCornerRadius(dp(1.5f));
        rail.setBackground(railBg);
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(dp(64), dp(3));
        railLp.topMargin = dp(12);
        rail.setLayoutParams(railLp);
        card.addView(rail);

        container.addView(card);
    }

    private GradientDrawable cardBackground() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1E1E1E);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0x14FFFFFF);
        return bg;
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("恢复默认外观")
                .setMessage("主题色、歌词字号、桌面歌词开关与播放器动效都会回到初始值。")
                .setPositiveButton("恢复", (dialog, which) -> {
                    Appearance.prefs(this).edit().clear().apply();
                    ThemeColors.select(this, 0);
                    Toast.makeText(this, "已恢复默认", Toast.LENGTH_SHORT).show();
                    build();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
