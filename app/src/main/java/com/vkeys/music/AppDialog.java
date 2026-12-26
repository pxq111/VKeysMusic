package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 应用内统一风格的确认/提示/输入弹窗，替代系统原生 AlertDialog。
 *
 * <p>沿用项目卡片语言：{@code bg_dialog}（20dp 圆角、surface 底、细描边）、
 * 主题色主按钮、ghost 次按钮。纯代码构造，调用方一行即可，避免为每种确认各写一个布局。</p>
 */
final class AppDialog {
    private AppDialog() {
    }

    /** 输入框回调。 */
    interface OnText {
        void onText(String text);
    }

    /** 带取消/确定的确认框。positive 为 null 时不显示确定按钮。 */
    static Dialog confirm(Activity activity, String title, String message,
                          String positiveLabel, Runnable onPositive) {
        return build(activity, title, message, positiveLabel, onPositive, "取消", null, false);
    }

    /** 只有"好"的提示框（无取消）。 */
    static Dialog info(Activity activity, String title, String message, Runnable onOk) {
        return build(activity, title, message, "好", onOk, null, null, false);
    }

    /** 危险操作确认框：确定按钮用 danger 色。 */
    static Dialog danger(Activity activity, String title, String message,
                         String positiveLabel, Runnable onPositive) {
        return build(activity, title, message, positiveLabel, onPositive, "取消", null, true);
    }

    /**
     * 统一风格的输入弹窗：标题 + 可选说明 + 单行输入框 + 取消/确定。
     * 用于新建歌单等场景，替代各页面自己拼的 AlertDialog。
     */
    static Dialog prompt(Activity activity, String title, String message, String hint,
                         String positiveLabel, int maxLen, OnText onPositive) {
        return prompt(activity, title, message, hint, positiveLabel, maxLen,
                (String) null, (Runnable) null, onPositive);
    }

    /** 带底部文字入口（如「从 QQ 音乐导入歌单 ›」）的输入弹窗。 */
    static Dialog prompt(Activity activity, String title, String message, String hint,
                         String positiveLabel, int maxLen,
                         String linkLabel, Runnable onLink, OnText onPositive) {
        return prompt(activity, title, message, hint, positiveLabel, maxLen,
                linkLabel == null ? null : new String[]{linkLabel},
                onLink == null ? null : new Runnable[]{onLink}, onPositive);
    }

    /** 带多个底部文字入口的输入弹窗（如同时提供 QQ 音乐 / 哔哩哔哩导入）。 */
    static Dialog prompt(Activity activity, String title, String message, String hint,
                         String positiveLabel, int maxLen,
                         String[] linkLabels, Runnable[] linkActions, OnText onPositive) {
        if (activity == null || activity.isFinishing()) return null;
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 18);
        root.setPadding(pad, pad, pad, dp(activity, 8));

        TextView t = new TextView(activity);
        t.setText(title == null ? "" : title);
        t.setTextColor(res(activity, R.color.text_primary));
        t.setTextSize(17);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(t);

        if (message != null && !message.isEmpty()) {
            TextView m = new TextView(activity);
            m.setText(message);
            m.setTextColor(res(activity, R.color.text_muted));
            m.setTextSize(12);
            m.setLineSpacing(0, 1.25f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(activity, 6);
            m.setLayoutParams(lp);
            root.addView(m);
        }

        final EditText input = new EditText(activity);
        input.setHint(hint == null ? "" : hint);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        if (maxLen > 0) input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLen)});
        input.setTextColor(res(activity, R.color.text_primary));
        input.setHintTextColor(res(activity, R.color.text_muted));
        input.setBackgroundResource(R.drawable.bg_edittext);
        input.setPadding(dp(activity, 12), dp(activity, 11), dp(activity, 12), dp(activity, 11));
        input.setTextSize(14);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = dp(activity, 14);
        root.addView(input, inputLp);

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(activity, 16), 0, 0);

        TextView neg = button(activity, "取消", false, false);
        LinearLayout.LayoutParams negLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        neg.setLayoutParams(negLp);
        neg.setOnClickListener(v -> dialog.dismiss());
        actions.addView(neg);

        TextView pos = button(activity, positiveLabel, true, false);
        LinearLayout.LayoutParams posLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        posLp.leftMargin = dp(activity, 10);
        pos.setLayoutParams(posLp);
        pos.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                input.setError("请输入名称");
                return;
            }
            dialog.dismiss();
            if (onPositive != null) onPositive.onText(text);
        });
        actions.addView(pos);
        root.addView(actions);

        if (linkLabels != null && linkLabels.length > 0) {
            for (int i = 0; i < linkLabels.length; i++) {
                final String label = linkLabels[i];
                final Runnable action = linkActions != null && i < linkActions.length
                        ? linkActions[i] : null;
                if (label == null || label.isEmpty()) continue;
                TextView link = new TextView(activity);
                link.setText(label);
                link.setGravity(Gravity.CENTER);
                link.setTextColor(ThemeColors.accent(activity));
                link.setTextSize(13);
                link.setPadding(0, dp(activity, 14), 0, dp(activity, 4));
                link.setOnClickListener(v -> {
                    dialog.dismiss();
                    if (action != null) action.run();
                });
                root.addView(link);
            }
        }

        dialog.setContentView(root);
        dialog.show();
        applyWindow(activity, dialog);
        return dialog;
    }

    /** 统一风格的列表弹窗：标题 + 若干可点行（TextView）。调用方把行加进返回的容器即可。 */
    static final class Sheet {
        final Dialog dialog;
        final LinearLayout rows;

        Sheet(Dialog dialog, LinearLayout rows) {
            this.dialog = dialog;
            this.rows = rows;
        }

        void dismiss() {
            dialog.dismiss();
        }
    }

    static Sheet sheet(Activity activity, String title, String caption) {
        if (activity == null || activity.isFinishing()) return null;
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 18);
        root.setPadding(pad, pad, pad, dp(activity, 12));

        if (title != null && !title.isEmpty()) {
            TextView t = new TextView(activity);
            t.setText(title);
            t.setTextColor(res(activity, R.color.text_primary));
            t.setTextSize(17);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            root.addView(t);
        }
        if (caption != null && !caption.isEmpty()) {
            TextView c = new TextView(activity);
            c.setText(caption);
            c.setTextColor(res(activity, R.color.text_muted));
            c.setTextSize(12);
            c.setLineSpacing(0, 1.25f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(activity, 6);
            lp.bottomMargin = dp(activity, 10);
            c.setLayoutParams(lp);
            root.addView(c);
        }

        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        root.addView(rows, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(root);
        dialog.show();
        applyWindow(activity, dialog);
        return new Sheet(dialog, rows);
    }

    /** 弹窗里的一行：主题色行 / 普通行。 */
    static TextView sheetRow(Activity activity, String text, boolean accent) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(14);
        view.setPadding(dp(activity, 14), dp(activity, 13), dp(activity, 14), dp(activity, 13));
        view.setTextColor(accent ? ThemeColors.accent(activity)
                : res(activity, R.color.text_primary));
        view.setBackgroundResource(R.drawable.bg_tile_ripple);
        view.setClickable(true);
        view.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(activity, 6);
        view.setLayoutParams(lp);
        return view;
    }

    private static Dialog build(Activity activity, String title, String message,
                                String positiveLabel, Runnable onPositive,
                                String negativeLabel, Runnable onNegative, boolean danger) {
        if (activity == null || activity.isFinishing()) return null;
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 18);
        root.setPadding(pad, pad, pad, dp(activity, 8));

        TextView t = new TextView(activity);
        t.setText(title == null ? "" : title);
        t.setTextColor(res(activity, R.color.text_primary));
        t.setTextSize(17);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(t);

        if (message != null && !message.isEmpty()) {
            TextView m = new TextView(activity);
            m.setText(message);
            m.setTextColor(res(activity, R.color.text_muted));
            m.setTextSize(13);
            m.setLineSpacing(0, 1.25f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(activity, 8);
            lp.bottomMargin = dp(activity, 6);
            m.setLayoutParams(lp);
            root.addView(m);
        }

        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(activity, 12), 0, 0);

        if (negativeLabel != null) {
            TextView neg = button(activity, negativeLabel, false, false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            neg.setLayoutParams(lp);
            neg.setOnClickListener(v -> {
                dialog.dismiss();
                if (onNegative != null) onNegative.run();
            });
            actions.addView(neg);
        }

        if (positiveLabel != null) {
            TextView pos = button(activity, positiveLabel, true, danger);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (negativeLabel != null) lp.leftMargin = dp(activity, 10);
            pos.setLayoutParams(lp);
            pos.setOnClickListener(v -> {
                dialog.dismiss();
                if (onPositive != null) onPositive.run();
            });
            actions.addView(pos);
        }
        root.addView(actions);

        TextView close = new TextView(activity);
        close.setText("关闭");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(res(activity, R.color.text_secondary));
        close.setTextSize(14);
        close.setPadding(0, dp(activity, 14), 0, dp(activity, 6));
        close.setOnClickListener(v -> dialog.dismiss());
        root.addView(close);

        dialog.setContentView(root);
        dialog.show();
        applyWindow(activity, dialog);
        return dialog;
    }

    private static void applyWindow(Activity activity, Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.86f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.62f;
            window.setAttributes(params);
        }
    }

    private static TextView button(Activity activity, String label, boolean primary, boolean danger) {
        TextView b = new TextView(activity);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(14);
        b.setPadding(dp(activity, 8), dp(activity, 12), dp(activity, 8), dp(activity, 12));
        if (primary && !danger) {
            // 主按钮跟随用户选择的主题色，而不是写死的资源色。
            GradientDrawable bg = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{ThemeColors.accent(activity),
                            ThemeColors.accentDeep(ThemeColors.accent(activity))});
            bg.setCornerRadius(dp(activity, 22));
            b.setBackground(bg);
        } else {
            b.setBackgroundResource(R.drawable.bg_button_ghost);
        }
        b.setTextColor(primary
                ? Color.WHITE
                : res(activity, danger ? R.color.danger : R.color.text_secondary));
        return b;
    }

    private static int dp(Activity activity, int v) {
        return (int) (v * activity.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static int res(Activity activity, int id) {
        return activity.getResources().getColor(id);
    }
}
