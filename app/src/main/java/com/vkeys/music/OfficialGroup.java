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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Random;

/**
 * VKeys 音乐官方公告：两条公告合并成一个双 Tab 弹窗——
 * 「宣群公告」（官方 QQ 群 + 配图 + 一键进群）与「分享应用」（二维码 + GitHub 最新版本链接 + 分享给朋友）。
 *
 * <p>冷启动时若「从未弹过」或「距上次弹出超过 {@link #INTERVAL_MS}（3 天）」，进入首页后自动弹一次；
 * 「我的」页的「加入官方群聊 · 反馈 BUG」入口复用同一弹窗。</p>
 */
final class OfficialGroup {

    static final String NUMBER = "1141702161";
    static final String URL =
            "https://qun.qq.com/universal-share/share?ac=1"
                    + "&authKey=tMTEX8wFl8iubWTQAOvVBSQDUIcuLKM1mXOqsNNHbG5HDW8ped%2BewejoHAwb%2F6p%2F"
                    + "&busi_data=eyJncm91cENvZGUiOiIxMTQxNzAyMTYxIiwidG9rZW4iOiJ1cjNwSW96cyt1L3c4S1VBenR5SmZyOXRYM0JOTTBmYjUyMnZpZlFwS0NraTBwTHI3VjF1SkdsWWJFTzB6OVBPIiwidWluIjoiODExNDQ4MzIzIn0%3D"
                    + "&data=UPLjfvBjQafWfZdPEufMe8hrIWo9W-6XXdDEHYDT2CgxuD-SSVBdU0P6iHS48xfJJoqPz2IOThSe1qrr372vEg"
                    + "&svctype=4&tempid=h5_group_info";

    /** 分享链接：GitHub Releases 最新版本页（自动跳转到最新 release）。 */
    static final String SHARE_URL = "https://github.com/pxq111/VKeysMusic/releases/latest";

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

    private static final int[] NOTICE_IMAGES = {
            R.drawable.notice_01, R.drawable.notice_02,
            R.drawable.notice_03, R.drawable.notice_04
    };

    private OfficialGroup() {
    }

    /** 冷启动时调用：从未弹过、或距上次弹出超过 3 天，就弹一次公告。 */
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

    /** 展示双 Tab 公告弹窗（启动自动弹与「我的」页入口共用）。 */
    static void show(final Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        final int accent = ThemeColors.accent(activity);
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(activity, 18);
        root.setPadding(pad, dp(activity, 16), pad, dp(activity, 8));

        // 顶部：公告标签 + 关闭
        LinearLayout topRow = new LinearLayout(activity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = new TextView(activity);
        badge.setText("官方公告");
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setLetterSpacing(0.12f);
        badge.setTextColor(Color.WHITE);
        GradientDrawable badgeBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accent, AccentSkin.lighten(accent, 0.35f)});
        badgeBg.setCornerRadius(dp(activity, 20));
        badge.setBackground(badgeBg);
        badge.setPadding(dp(activity, 8), dp(activity, 3), dp(activity, 8), dp(activity, 3));
        topRow.addView(badge);
        TextView spacer = new TextView(activity);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(activity);
        close.setText("关闭");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        close.setTextColor(activity.getColor(R.color.text_muted));
        close.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 2), dp(activity, 4));
        close.setOnClickListener(v -> dialog.dismiss());
        topRow.addView(close);
        root.addView(topRow);

        // Tab 切换：宣群公告 / 分享应用
        final LinearLayout tabRow = new LinearLayout(activity);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tabRowLp.topMargin = dp(activity, 12);
        final TextView tabGroup = new TextView(activity);
        tabGroup.setText("宣群公告");
        tabGroup.setGravity(Gravity.CENTER);
        tabGroup.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tabGroup.setPadding(0, dp(activity, 9), 0, dp(activity, 9));
        LinearLayout.LayoutParams tabLp1 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tabRow.addView(tabGroup, tabLp1);
        final TextView tabShare = new TextView(activity);
        tabShare.setText("分享应用");
        tabShare.setGravity(Gravity.CENTER);
        tabShare.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tabShare.setPadding(0, dp(activity, 9), 0, dp(activity, 9));
        LinearLayout.LayoutParams tabLp2 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tabLp2.leftMargin = dp(activity, 8);
        tabRow.addView(tabShare, tabLp2);
        root.addView(tabRow, tabRowLp);

        final LinearLayout groupPage = buildGroupPage(activity, dialog, accent);
        final LinearLayout sharePage = buildSharePage(activity, dialog, accent);
        root.addView(groupPage);
        root.addView(sharePage);

        final Runnable styleTabs = () -> {
            boolean group = groupPage.getVisibility() == LinearLayout.VISIBLE;
            styleTab(activity, tabGroup, group, accent);
            styleTab(activity, tabShare, !group, accent);
        };
        tabGroup.setOnClickListener(v -> {
            groupPage.setVisibility(LinearLayout.VISIBLE);
            sharePage.setVisibility(LinearLayout.GONE);
            styleTabs.run();
        });
        tabShare.setOnClickListener(v -> {
            groupPage.setVisibility(LinearLayout.GONE);
            sharePage.setVisibility(LinearLayout.VISIBLE);
            styleTabs.run();
        });
        styleTabs.run();

        TextView later = new TextView(activity);
        later.setText("暂不查看");
        later.setGravity(Gravity.CENTER);
        later.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        later.setTextColor(activity.getColor(R.color.text_muted));
        later.setPadding(0, dp(activity, 8), 0, dp(activity, 4));
        later.setOnClickListener(v -> dialog.dismiss());
        root.addView(later);

        dialog.setContentView(root);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (activity.getResources().getDisplayMetrics().widthPixels * 0.9f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.gravity = Gravity.CENTER;
            params.dimAmount = 0.68f;
            window.setAttributes(params);
        }
    }

    private static void styleTab(Activity activity, TextView tab, boolean selected, int accent) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(activity, 22));
        if (selected) {
            bg.setColor(accent);
        } else {
            bg.setColor(activity.getColor(R.color.chip_bg));
            bg.setStroke(dp(activity, 1), activity.getColor(R.color.chip_stroke));
        }
        tab.setBackground(bg);
        tab.setTextColor(selected ? Color.WHITE : activity.getColor(R.color.text_secondary));
    }

    /** 宣群公告页：配图 + 群号 + 公告要点 + 加入群聊。 */
    private static LinearLayout buildGroupPage(Activity activity, Dialog dialog, int accent) {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pageLp.topMargin = dp(activity, 12);
        page.setLayoutParams(pageLp);

        // 两张随机配图（并排、圆角裁切）
        LinearLayout pics = new LinearLayout(activity);
        pics.setOrientation(LinearLayout.HORIZONTAL);
        int first = new Random().nextInt(NOTICE_IMAGES.length);
        int second = (first + 1 + new Random().nextInt(NOTICE_IMAGES.length - 1))
                % NOTICE_IMAGES.length;
        for (int k = 0; k < 2; k++) {
            CoverImageView image = new CoverImageView(activity);
            image.setCornerRadiusDp(14);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageResource(NOTICE_IMAGES[k == 0 ? first : second]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(activity, 150), 1f);
            if (k == 1) lp.leftMargin = dp(activity, 8);
            pics.addView(image, lp);
        }
        page.addView(pics);

        LinearLayout nameRow = new LinearLayout(activity);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams nameRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nameRowLp.topMargin = dp(activity, 14);
        TextView title = new TextView(activity);
        title.setText("VKeys 音乐官方群");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTextColor(activity.getColor(R.color.text_primary));
        title.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        nameRow.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView number = new TextView(activity);
        number.setText(NUMBER + " · 点击复制");
        number.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        number.setTextColor(accent);
        GradientDrawable numberBg = new GradientDrawable();
        numberBg.setCornerRadius(dp(activity, 12));
        numberBg.setColor(ThemeColors.accentSoft(accent));
        numberBg.setStroke(dp(activity, 1), 0x335AA7FF);
        number.setBackground(numberBg);
        number.setPadding(dp(activity, 9), dp(activity, 5), dp(activity, 9), dp(activity, 5));
        number.setOnClickListener(v -> copyText(activity, "VKeys 官方群号", NUMBER,
                "已复制群号 " + NUMBER));
        nameRow.addView(number);
        page.addView(nameRow, nameRowLp);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bodyBg = new GradientDrawable();
        bodyBg.setCornerRadius(dp(activity, 14));
        bodyBg.setColor(activity.getColor(R.color.surface));
        bodyBg.setStroke(dp(activity, 1), 0x1AFFFFFF);
        body.setBackground(bodyBg);
        body.setPadding(dp(activity, 13), dp(activity, 11), dp(activity, 13), dp(activity, 11));
        for (int i = 0; i < BULLETS.length; i++) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView dot = new TextView(activity);
            dot.setText("·");
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            dot.setTextColor(accent);
            dot.setPadding(0, 0, dp(activity, 6), 0);
            row.addView(dot);
            TextView line = new TextView(activity);
            line.setText(BULLETS[i]);
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            line.setTextColor(activity.getColor(R.color.text_secondary));
            line.setLineSpacing(dp(activity, 2), 1f);
            row.addView(line, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) rowLp.topMargin = dp(activity, 7);
            body.addView(row, rowLp);
        }
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(activity, 10);
        page.addView(body, bodyLp);

        page.addView(primaryButton(activity, "加入群聊", accent, dp(activity, 16), v -> {
            dialog.dismiss();
            openUrl(activity, URL);
        }));

        TextView copy = ghostButton(activity, "仅复制群号");
        copy.setOnClickListener(v -> copyText(activity, "VKeys 官方群号", NUMBER,
                "已复制群号 " + NUMBER));
        page.addView(copy);
        return page;
    }

    /** 分享应用页：二维码 + 最新 GitHub 版本链接 + 分享给朋友。 */
    private static LinearLayout buildSharePage(Activity activity, Dialog dialog, int accent) {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setVisibility(LinearLayout.GONE);
        LinearLayout.LayoutParams pageLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pageLp.topMargin = dp(activity, 12);
        page.setLayoutParams(pageLp);

        // 二维码放在白色圆角卡片里，保证任何壁纸/主题下都能扫
        LinearLayout qrCard = new LinearLayout(activity);
        qrCard.setGravity(Gravity.CENTER);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setCornerRadius(dp(activity, 18));
        qrBg.setColor(Color.WHITE);
        qrCard.setBackground(qrBg);
        qrCard.setPadding(dp(activity, 10), dp(activity, 10), dp(activity, 10), dp(activity, 10));
        final ImageView qr = new ImageView(activity);
        qr.setImageResource(R.drawable.share_qr);
        qrCard.addView(qr, new LinearLayout.LayoutParams(dp(activity, 168), dp(activity, 168)));
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qrLp.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(qrCard, qrLp);

        TextView title = new TextView(activity);
        title.setText("分享 VKeys 音乐");
        title.setGravity(Gravity.CENTER);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTextColor(activity.getColor(R.color.text_primary));
        title.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(activity, 12);
        page.addView(title, titleLp);

        TextView desc = new TextView(activity);
        desc.setText("扫码或打开下面链接，直接读取 GitHub 上发布的最新版本。\n"
                + "如果觉得好用，欢迎把 VKeys 音乐分享给身边的朋友，感谢每一份支持与传播。");
        desc.setGravity(Gravity.CENTER);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        desc.setTextColor(activity.getColor(R.color.text_secondary));
        desc.setLineSpacing(dp(activity, 3), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(activity, 6);
        page.addView(desc, descLp);

        TextView link = new TextView(activity);
        link.setText(SHARE_URL);
        link.setGravity(Gravity.CENTER);
        link.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        link.setTextColor(accent);
        GradientDrawable linkBg = new GradientDrawable();
        linkBg.setCornerRadius(dp(activity, 12));
        linkBg.setColor(ThemeColors.accentSoft(accent));
        linkBg.setStroke(dp(activity, 1), 0x335AA7FF);
        link.setBackground(linkBg);
        link.setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8));
        link.setOnClickListener(v -> copyText(activity, "VKeys 音乐下载链接", SHARE_URL,
                "已复制链接，可发送给朋友"));
        LinearLayout.LayoutParams linkLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        linkLp.topMargin = dp(activity, 10);
        page.addView(link, linkLp);

        page.addView(primaryButton(activity, "分享给朋友", accent, dp(activity, 14), v -> {
            dialog.dismiss();
            shareApp(activity);
        }));

        LinearLayout ghostRow = new LinearLayout(activity);
        ghostRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView copyLink = ghostButton(activity, "复制链接");
        copyLink.setOnClickListener(v -> copyText(activity, "VKeys 音乐下载链接", SHARE_URL,
                "已复制链接，可发送给朋友"));
        ghostRow.addView(copyLink, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView openLink = ghostButton(activity, "打开最新版本");
        openLink.setOnClickListener(v -> openUrl(activity, SHARE_URL));
        ghostRow.addView(openLink, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(ghostRow);
        return page;
    }

    private static TextView primaryButton(Activity activity, String label, int accent,
                                          int topMargin, android.view.View.OnClickListener l) {
        TextView b = new TextView(activity);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTextColor(Color.WHITE);
        b.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accent, ThemeColors.accentDeep(accent)});
        bg.setCornerRadius(dp(activity, 24));
        b.setBackground(bg);
        b.setPadding(0, dp(activity, 13), 0, dp(activity, 13));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        b.setLayoutParams(lp);
        return b;
    }

    private static TextView ghostButton(Activity activity, String label) {
        TextView b = new TextView(activity);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setTextColor(activity.getColor(R.color.text_secondary));
        b.setPadding(0, dp(activity, 11), 0, dp(activity, 6));
        return b;
    }

    private static void copyText(Activity activity, String label, String text, String toast) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(activity, toast, Toast.LENGTH_SHORT).show();
        }
    }

    private static void shareApp(Activity activity) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "VKeys 音乐");
            send.putExtra(Intent.EXTRA_TEXT,
                    "推荐一个好用又好看的本地音乐播放器：VKeys 音乐\n"
                            + "最新版本在这里，打开即可下载：\n" + SHARE_URL);
            activity.startActivity(Intent.createChooser(send, "分享 VKeys 音乐"));
        } catch (Exception e) {
            copyText(activity, "VKeys 音乐下载链接", SHARE_URL, "已复制链接，可发送给朋友");
        }
    }

    private static void openUrl(Activity activity, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            copyText(activity, "VKeys 链接", url, "没有可打开链接的应用，已复制链接");
        }
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
