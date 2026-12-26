package com.vkeys.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * VKeys 音乐官方 QQ 群：群号、入群直链、群公告弹窗与启动自动提示。
 *
 * <p>启动时若「从未弹过」或「距上次弹出超过 {@link #INTERVAL_MS}」，在首页弹一次群公告；
 * 「我的」页的「加入官方群聊 · 反馈 BUG」入口复用同一个弹窗。</p>
 */
final class OfficialGroup {

    static final String NUMBER = "1141702161";
    static final String URL =
            "https://qun.qq.com/universal-share/share?ac=1"
                    + "&authKey=tMTEX8wFl8iubWTQAOvVBSQDUIcuLKM1mXOqsNNHbG5HDW8ped%2BewejoHAwb%2F6p%2F"
                    + "&busi_data=eyJncm91cENvZGUiOiIxMTQxNzAyMTYxIiwidG9rZW4iOiJ1cjNwSW96cyt1L3c4S1VBenR5SmZyOXRYM0JOTTBmYjUyMnZpZlFwS0NraTBwTHI3VjF1SkdsWWJFTzB6OVBPIiwidWluIjoiODExNDQ4MzIzIn0%3D"
                    + "&data=UPLjfvBjQafWfZdPEufMe8hrIWo9W-6XXdDEHYDT2CgxuD-SSVBdU0P6iHS48xfJJoqPz2IOThSe1qrr372vEg"
                    + "&svctype=4&tempid=h5_group_info";

    private static final String PREFS = "official_group";
    private static final String KEY_LAST_SHOWN = "last_shown_ms";
    /** 启动自动弹窗间隔：3 天内弹过就不再打扰。 */
    static final long INTERVAL_MS = 3L * 24L * 60L * 60L * 1000L;

    private static final String[] BULLETS = {
            "欢迎加入 VKeys 音乐官方群，和大家一起聊音乐、点歌。",
            "使用中遇到 BUG、播放失败或界面问题，进群直接反馈，我们会尽快处理。",
            "新版本发布、功能预告与更新公告，群里第一时间通知。",
            "觉得好用的话，也欢迎把 VKeys 音乐推荐给身边的朋友，感谢每一份支持与传播。"
    };

    private OfficialGroup() {
    }

    /** 冷启动时调用：从未弹过、或距上次弹出超过 3 天，就弹一次群公告。 */
    static void maybeShowOnLaunch(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        long last = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_SHOWN, 0L);
        long now = System.currentTimeMillis();
        if (last > 0 && now - last < INTERVAL_MS) return;
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putLong(KEY_LAST_SHOWN, now).apply();
        show(activity);
    }

    /** 展示群公告弹窗（启动自动弹与「我的」页入口共用）。 */
    static void show(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 20);
        root.setPadding(pad, dp(activity, 18), pad, dp(activity, 10));

        // 顶部小标签
        TextView badge = new TextView(activity);
        badge.setText("官方公告");
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setLetterSpacing(0.12f);
        badge.setTextColor(Color.WHITE);
        GradientDrawable badgeBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ThemeColors.accent(activity),
                        AccentSkin.lighten(ThemeColors.accent(activity), 0.35f)});
        badgeBg.setCornerRadius(dp(activity, 20));
        badge.setBackground(badgeBg);
        badge.setPadding(dp(activity, 10), dp(activity, 3), dp(activity, 10), dp(activity, 3));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(badge, badgeLp);

        TextView title = new TextView(activity);
        title.setText("VKeys 音乐官方群");
        title.setTextColor(activity.getColor(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(activity, 10);
        root.addView(title, titleLp);

        // 群号胶囊：点击复制
        TextView number = new TextView(activity);
        number.setText("群号  " + NUMBER + "  ·  点击复制");
        number.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        number.setTextColor(ThemeColors.accent(activity));
        GradientDrawable numberBg = new GradientDrawable();
        numberBg.setCornerRadius(dp(activity, 12));
        numberBg.setColor(ThemeColors.accentSoft(ThemeColors.accent(activity)));
        numberBg.setStroke(dp(activity, 1), 0x335AA7FF);
        number.setBackground(numberBg);
        number.setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 8));
        LinearLayout.LayoutParams numberLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        numberLp.topMargin = dp(activity, 10);
        number.setOnClickListener(v -> copyNumber(activity));
        root.addView(number, numberLp);

        // 公告正文卡片
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bodyBg = new GradientDrawable();
        bodyBg.setCornerRadius(dp(activity, 14));
        bodyBg.setColor(activity.getColor(R.color.surface));
        bodyBg.setStroke(dp(activity, 1), 0x1AFFFFFF);
        body.setBackground(bodyBg);
        body.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(activity, 14);
        for (int i = 0; i < BULLETS.length; i++) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView dot = new TextView(activity);
            dot.setText("·");
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            dot.setTextColor(ThemeColors.accent(activity));
            dot.setPadding(0, 0, dp(activity, 6), 0);
            row.addView(dot);
            TextView line = new TextView(activity);
            line.setText(BULLETS[i]);
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            line.setTextColor(activity.getColor(R.color.text_secondary));
            line.setLineSpacing(dp(activity, 3), 1f);
            row.addView(line, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) rowLp.topMargin = dp(activity, 8);
            body.addView(row, rowLp);
        }
        root.addView(body, bodyLp);

        // 主按钮：加入群聊
        TextView join = new TextView(activity);
        join.setText("加入群聊");
        join.setGravity(Gravity.CENTER);
        join.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        join.setTextColor(Color.WHITE);
        join.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        GradientDrawable joinBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ThemeColors.accent(activity),
                        ThemeColors.accentDeep(ThemeColors.accent(activity))});
        joinBg.setCornerRadius(dp(activity, 24));
        join.setBackground(joinBg);
        join.setPadding(0, dp(activity, 13), 0, dp(activity, 13));
        LinearLayout.LayoutParams joinLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        joinLp.topMargin = dp(activity, 18);
        join.setOnClickListener(v -> {
            dialog.dismiss();
            open(activity);
        });
        root.addView(join, joinLp);

        TextView later = new TextView(activity);
        later.setText("暂不加入");
        later.setGravity(Gravity.CENTER);
        later.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        later.setTextColor(activity.getColor(R.color.text_muted));
        later.setPadding(0, dp(activity, 12), 0, dp(activity, 4));
        later.setOnClickListener(v -> dialog.dismiss());
        root.addView(later);

        dialog.setContentView(root);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.88f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.66f;
            window.setAttributes(params);
        }
    }

    private static void copyNumber(Activity activity) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("VKeys 官方群号", NUMBER));
            Toast.makeText(activity, "已复制群号 " + NUMBER, Toast.LENGTH_SHORT).show();
        }
    }

    private static void open(Activity activity) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(URL));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("VKeys 官方群链接", URL));
            }
            Toast.makeText(activity, "没有可打开链接的应用，已复制入群链接和群号 " + NUMBER,
                    Toast.LENGTH_LONG).show();
        }
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
