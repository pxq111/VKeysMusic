package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 应用内统一风格的确认/提示弹窗，替代系统原生 AlertDialog。
 *
 * <p>沿用项目卡片语言：{@code bg_dialog}（20dp 圆角、surface 底、细描边）、
 * 主题色主按钮、ghost 次按钮。纯代码构造，调用方一行即可，避免为每种确认各写一个布局。</p>
 */
final class AppDialog {
    private AppDialog() {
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
        return dialog;
    }

    private static TextView button(Activity activity, String label, boolean primary, boolean danger) {
        TextView b = new TextView(activity);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(13);
        b.setPadding(dp(activity, 8), dp(activity, 11), dp(activity, 8), dp(activity, 11));
        b.setBackgroundResource(primary && !danger
                ? R.drawable.bg_button_primary : R.drawable.bg_button_ghost);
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
