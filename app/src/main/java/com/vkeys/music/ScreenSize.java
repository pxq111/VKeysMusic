package com.vkeys.music;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ScrollView;

import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.constraintlayout.widget.ConstraintSet;

/** 屏幕尺寸自适应工具：手机（<600dp）保持原布局不变；平板/大屏（≥600dp）限宽居中、放大网格列数并适配横竖屏播放页。 */
final class ScreenSize {
    private ScreenSize() { }

    static int widthDp(Context c) {
        int w = c.getResources().getConfiguration().screenWidthDp;
        if (w > 0) return w;
        return Math.round(c.getResources().getDisplayMetrics().widthPixels / c.getResources().getDisplayMetrics().density);
    }

    static int heightDp(Context c) {
        int h = c.getResources().getConfiguration().screenHeightDp;
        if (h > 0) return h;
        return Math.round(c.getResources().getDisplayMetrics().heightPixels / c.getResources().getDisplayMetrics().density);
    }

    private static void setHorizMargins(View v, int sideDp) {
        ViewGroup.LayoutParams raw = v.getLayoutParams();
        if (!(raw instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) raw;
        lp.leftMargin = dp(v.getContext(), sideDp);
        lp.rightMargin = dp(v.getContext(), sideDp);
        v.setLayoutParams(lp);
    }

    private static void capCentered(View v, int targetMaxDp, int fallbackMarginDp) {
        if (v == null) return;
        int wDp = widthDp(v.getContext());
        if (wDp < 600) { setHorizMargins(v, fallbackMarginDp); return; }
        int cap = Math.min(wDp - 24, targetMaxDp);
        int side = Math.max(fallbackMarginDp, (wDp - cap) / 2);
        setHorizMargins(v, side);
    }

    /** 首页：平板限宽底栏/迷你播放器/顶栏与信息流，手机保持原边距。 */
    static void adaptMainActivity(Activity act) {
        final View root = act.findViewById(android.R.id.content);
        if (root == null) return;
        root.post(() -> {
            View bottom = act.findViewById(R.id.bottomNav);
            if (bottom != null) capCentered(bottom, 520, 22);

            View mini = act.findViewById(R.id.miniPlayer);
            if (mini != null) capCentered(mini, 740, 14);
            View top = act.findViewById(R.id.topBar);
            if (top != null) capCentered(top, 980, 17);
            View feed = act.findViewById(R.id.homeFeed);
            if (feed != null) capCentered(feed, 1080, 0);
        });
    }

    /** 其他带底部共享导航坞的页面：宽屏收拢底栏宽度。 */
    static void adaptBottomDock(Activity act) {
        View bottom = act.findViewById(R.id.bottomNav);
        if (bottom != null) capCentered(bottom, 520, 22);
    }

    /** 首页网格列数与封面高度按宽度自适应（手机数值与原版本完全一致）。 */
    static int gridColumns(Context c, boolean genre, boolean artist) {
        int w = widthDp(c);
        if (w < 600) return genre ? 3 : (artist ? 3 : 2);
        if (w < 840) return genre ? 4 : (artist ? 4 : 3);
        return genre ? 6 : (artist ? 6 : 4);
    }

    static int gridCoverHeightDp(Context c, boolean genre, boolean artist, int columns) {
        int w = widthDp(c);
        if (w < 600) return genre ? 96 : (artist ? 112 : 128);
        int cellApprox = (w - 32 - columns * 10) / Math.max(1, columns);
        int h = cellApprox - (artist ? 20 : 24);
        return Math.max(genre ? 100 : 108, Math.min(artist ? 180 : 200, h));
    }

    /** 播放页：横屏/宽屏改左右双栏（左黑胶、右信息+歌词+控制），平板竖屏限宽居中。 */
    static void applyPlayerResponsive(Activity act, View playerPage) {
        if (!(playerPage instanceof ConstraintLayout)) return;
        final ConstraintLayout root = (ConstraintLayout) playerPage;
        root.post(() -> {
            int wDp = widthDp(act), hDp = heightDp(act);
            if (wDp < 600 && wDp >= hDp * 1.25f && hDp >= 560) return; // 普通竖屏手机不动
            ConstraintSet cs = new ConstraintSet();
            cs.clone(root);

            boolean landscape = wDp > hDp * 1.12f || hDp < 560;
            if (landscape) {
                int vinyl = Math.min(dp(act, 280), (int) (dp(act, hDp) * 0.56f));
                cs.clear(R.id.playerVinyl, ConstraintSet.TOP);
                cs.clear(R.id.playerVinyl, ConstraintSet.BOTTOM);
                cs.clear(R.id.playerVinyl, ConstraintSet.START);
                cs.clear(R.id.playerVinyl, ConstraintSet.END);
                cs.connect(R.id.playerVinyl, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, dp(act, Math.max(24, wDp / 24)));
                cs.connect(R.id.playerVinyl, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, 0);
                cs.connect(R.id.playerVinyl, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM, 0);
                cs.constrainWidth(R.id.playerVinyl, vinyl);
                cs.constrainHeight(R.id.playerVinyl, vinyl);

                int[] rightIds = {R.id.playerTitle, R.id.playerArtist, R.id.sourceStatus,
                        R.id.inlineLyrics, R.id.playerSeek, R.id.timeRow, R.id.playerControls, R.id.lyricsMismatchBanner};
                for (int id : rightIds) {
                    cs.clear(id, ConstraintSet.START);
                    cs.clear(id, ConstraintSet.END);
                    cs.connect(id, ConstraintSet.START, R.id.playerVinyl, ConstraintSet.END, dp(act, 26));
                    cs.connect(id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, dp(act, 26));
                }
                cs.clear(R.id.playerTitle, ConstraintSet.TOP);
                int topOff = (int) Math.max(58f, hDp * 0.14f);
                cs.connect(R.id.playerTitle, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, dp(act, topOff));
                cs.setMargin(R.id.playerControls, ConstraintSet.BOTTOM, dp(act, 12));
                cs.applyTo(root);
            } else if (wDp >= 600) {
                int side = Math.max(28, (wDp - 620) / 2);
                int[] ids = {R.id.playerTitle, R.id.playerArtist, R.id.sourceStatus,
                        R.id.inlineLyrics, R.id.playerSeek, R.id.timeRow, R.id.playerControls, R.id.lyricsMismatchBanner};
                for (int id : ids) {
                    cs.setMargin(id, ConstraintSet.START, dp(act, side));
                    cs.setMargin(id, ConstraintSet.END, dp(act, side));
                }
                cs.applyTo(root);
            }
        });
    }

    private static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
