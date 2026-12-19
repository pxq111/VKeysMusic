package com.vkeys.music;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * The panel that appears when an unlocked desktop lyric is tapped.
 *
 * <p>It lives inside the overlay window itself, so it moves with the lyric and never steals focus
 * from whatever is underneath. Contents: the lyric colour, both font sizes and the lock switch -
 * locking from here is the whole point, because a locked overlay cannot be tapped to unlock.</p>
 */
final class OverlayPanel {

    private final Context context;
    private final LinearLayout root;
    private final Runnable onChanged;
    private final Runnable onLockToggle;
    private final Runnable onClose;

    private LinearLayout colourRow;
    private SeekBar activeBar;
    private SeekBar nextBar;
    private TextView lockButton;
    private TextView activeValue;
    private TextView nextValue;

    OverlayPanel(Context context, Runnable onChanged, Runnable onLockToggle, Runnable onClose) {
        this.context = context;
        this.onChanged = onChanged;
        this.onLockToggle = onLockToggle;
        this.onClose = onClose;
        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.setBackground(panelBackground());
        root.setVisibility(View.GONE);
        // The panel must not claim gestures: it hosts its own children, and a clickable parent
        // would swallow the taps meant for the swatches and the seek bars.
        root.setClickable(false);
        root.setFocusable(false);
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
        // ---- Colour swatches ----
        colourRow = new LinearLayout(context);
        colourRow.setOrientation(LinearLayout.HORIZONTAL);
        colourRow.setGravity(Gravity.CENTER_VERTICAL);
        colourRow.setClickable(false);
        colourRow.addView(label("颜色"));
        for (int i = 0; i < ThemeColors.COLORS.length; i++) {
            final int index = i;
            TextView swatch = new TextView(context);
            // A TextView, not an ImageView: the background carries the colour, and a TextView is
            // reliably clickable here where an ImageView without a listener was not.
            swatch.setText("");
            swatch.setClickable(true);
            swatch.setFocusable(true);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(ThemeColors.COLORS[i]);
            swatch.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(26), dp(26));
            lp.rightMargin = dp(9);
            swatch.setLayoutParams(lp);
            swatch.setOnClickListener(v -> {
                ThemeColors.select(context, index);
                paintSwatchRing(index);
                notifyChanged();
            });
            colourRow.addView(swatch);
        }
        root.addView(colourRow);

        // ---- Font sizes ----
        activeValue = new TextView(context);
        root.addView(sizeRow("字号", true));

        nextValue = new TextView(context);
        root.addView(sizeRow("次行", false));

        // ---- Lock ----
        lockButton = new TextView(context);
        lockButton.setGravity(Gravity.CENTER);
        lockButton.setClickable(true);
        lockButton.setFocusable(true);
        lockButton.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams lockLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        lockLp.topMargin = dp(8);
        lockButton.setLayoutParams(lockLp);
        lockButton.setOnClickListener(v -> {
            if (onLockToggle != null) onLockToggle.run();
        });
        root.addView(lockButton);

        // ---- Close ----
        // An explicit, always-visible exit from the lyric itself. Without this the only way to
        // dismiss the overlay was to hunt for the toggle back in the player, which is impossible
        // while a locked overlay is passing every touch through to the app underneath.
        TextView closeButton = new TextView(context);
        closeButton.setGravity(Gravity.CENTER);
        closeButton.setClickable(true);
        closeButton.setFocusable(true);
        closeButton.setText("关闭桌面歌词");
        closeButton.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        closeLp.topMargin = dp(4);
        closeButton.setLayoutParams(closeLp);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setCornerRadius(dp(17));
        closeBg.setColor(0x33FFFFFF);
        closeButton.setBackground(closeBg);
        closeButton.setTextColor(0xFFF2F3F5);
        closeButton.setOnClickListener(v -> {
            if (onClose != null) onClose.run();
        });
        root.addView(closeButton);
    }

    /** Rings the selected swatch so the choice is visible without relying on the lyric text. */
    private void paintSwatchRing(int selected) {
        if (colourRow == null) return;
        // Skip index 0: it is the "颜色" caption.
        for (int i = 1; i < colourRow.getChildCount(); i++) {
            View child = colourRow.getChildAt(i);
            int index = i - 1;
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(ThemeColors.COLORS[index]);
            bg.setStroke(dp(index == selected ? 2.5f : 0f),
                    index == selected ? 0xFFFFFFFF : 0x00000000);
            child.setBackground(bg);
        }
    }

    private View sizeRow(String title, boolean active) {
        LinearLayout block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(4), 0, 0);
        block.setClickable(false);

        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setClickable(false);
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
        paintSwatchRing(ThemeColors.selectedIndex(context));
    }

    /** Reflects the lock state on the button, so the action reads as a toggle. */
    void setLocked(boolean locked) {
        if (lockButton == null) return;
        lockButton.setText(locked ? "已锁定 · 点击解锁" : "锁定歌词");
        lockButton.setTextColor(locked ? 0xFF121214 : 0xFFF2F3F5);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(17));
        bg.setColor(locked ? ThemeColors.accent(context) : 0x33FFFFFF);
        lockButton.setBackground(bg);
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
