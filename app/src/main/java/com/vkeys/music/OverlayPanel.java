package com.vkeys.music;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * The panel that appears when an unlocked desktop lyric is tapped.
 *
 * <p>It lives inside the overlay window itself, so it moves with the lyric and never steals focus
 * from whatever is underneath. Contents mirror what the person wants to change at that moment:
 * the lyric colour, both font sizes, and the lock switch.</p>
 */
final class OverlayPanel {

    private final Context context;
    private final LinearLayout root;
    private final Runnable onChanged;

    private LinearLayout colourRow;
    private SeekBar activeBar;
    private SeekBar nextBar;
    private TextView lockLabel;
    private TextView activeValue;
    private TextView nextValue;

    OverlayPanel(Context context, Runnable onChanged) {
        this.context = context;
        this.onChanged = onChanged;
        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.setBackground(panelBackground());
        root.setVisibility(View.GONE);
        build();
    }

    View view() {
        return root;
    }

    boolean isShowing() {
        return root.getVisibility() == View.VISIBLE;
    }

    void show() {
        refresh();
        root.setVisibility(View.VISIBLE);
    }

    void hide() {
        root.setVisibility(View.GONE);
    }

    void toggle() {
        if (isShowing()) hide();
        else show();
    }

    private void build() {
        // ---- Colour ----
        colourRow = new LinearLayout(context);
        colourRow.setOrientation(LinearLayout.HORIZONTAL);
        colourRow.setGravity(Gravity.CENTER_VERTICAL);
        colourRow.addView(label("颜色"));
        for (int i = 0; i < ThemeColors.COLORS.length; i++) {
            final int index = i;
            ImageView dot = new ImageView(context);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(ThemeColors.COLORS[i]);
            dot.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = dp(8);
            dot.setLayoutParams(lp);
            dot.setOnClickListener(v -> {
                ThemeColors.select(context, index);
                refresh();
                notifyChanged();
            });
            colourRow.addView(dot);
        }
        root.addView(colourRow);

        // ---- Font sizes ----
        activeValue = new TextView(context);
        root.addView(sizeRow("字号", true));

        nextValue = new TextView(context);
        root.addView(sizeRow("次行", false));

        // ---- Lock ----
        LinearLayout lockRow = new LinearLayout(context);
        lockRow.setOrientation(LinearLayout.HORIZONTAL);
        lockRow.setGravity(Gravity.CENTER_VERTICAL);
        lockRow.setPadding(0, dp(8), 0, 0);

        lockLabel = label("锁定");
        lockLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        lockRow.addView(lockLabel);

        TextView hint = new TextView(context);
        hint.setText("锁定后点击穿透");
        hint.setTextColor(0xFF9A9A9F);
        hint.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10);
        lockRow.addView(hint);
        root.addView(lockRow);
    }

    private View sizeRow(String title, boolean active) {
        LinearLayout block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(6), 0, 0);

        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(label(title));

        TextView value = new TextView(context);
        value.setTextColor(0xFFFF6B35);
        value.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10);
        value.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        value.setGravity(Gravity.END);
        head.addView(value);
        if (active) activeValue = value;
        else nextValue = value;

        block.addView(head);

        SeekBar bar = new SeekBar(context);
        if (active) {
            bar.setMax(18);
            activeBar = bar;
        } else {
            bar.setMax(13);
            nextBar = bar;
        }
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (active) {
                    float sp = 12f + progress;
                    value.setText(String.format(java.util.Locale.US, "%.0f", sp));
                    if (fromUser) {
                        Appearance.prefs(context).edit()
                                .putFloat(Appearance.KEY_ACTIVE_SP, sp).apply();
                        notifyChanged();
                    }
                } else {
                    float sp = 9f + progress;
                    value.setText(String.format(java.util.Locale.US, "%.0f", sp));
                    if (fromUser) {
                        Appearance.prefs(context).edit()
                                .putFloat(Appearance.KEY_NEXT_SP, sp).apply();
                        notifyChanged();
                    }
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
        return block;
    }

    /** Pulls current values back into the widgets; called before showing. */
    void refresh() {
        if (activeBar != null) {
            float active = Appearance.activeSp(context);
            activeBar.setProgress(Math.round(active - 12f));
            activeValue.setText(String.format(java.util.Locale.US, "%.0f", active));
        }
        if (nextBar != null) {
            float next = Appearance.nextSp(context);
            nextBar.setProgress(Math.round(next - 9f));
            nextValue.setText(String.format(java.util.Locale.US, "%.0f", next));
        }
    }

    void setLocked(boolean locked) {
        if (lockLabel == null) return;
        lockLabel.setText(locked ? "已锁定" : "锁定");
        lockLabel.setTextColor(locked ? 0xFFFF6B35 : 0xFFF2F3F5);
    }

    private TextView label(String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(0xFFF2F3F5);
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
        view.setPadding(0, 0, dp(10), 0);
        return view;
    }

    private GradientDrawable panelBackground() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF0141418);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), 0x26FFFFFF);
        return bg;
    }

    private void notifyChanged() {
        if (onChanged != null) onChanged.run();
    }

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
