package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 底部导航四个平级页签：首页 / 本地音乐 / 最近播放 / 我的。
 *
 * <p>四个页面是同级 Tab 而非「进入子页」：没有返回箭头，不做整页横向翻页，
 * 页面切换为无过渡直接替换并结束旧页；底部栏里的高亮胶囊是独立浮层 {@code navPillIndicator}，
 * 切换页签时只让胶囊从上一个槽位丝滑滑到新槽位。</p>
 */
final class TabNav {

    static final int HOME = 0;
    static final int LOCAL = 1;
    static final int RECENT = 2;
    static final int MINE = 3;

    private static final String EXTRA_FROM_TAB = "vkeys_tab_nav_from";

    private static final Class<?>[] TABS = {
            MainActivity.class, DiscoverActivity.class, RecentActivity.class, MineActivity.class
    };

    private TabNav() {
    }

    /** 从页签 from 切到页签 to：横向滑动 + 胶囊滑块平移 + 结束旧页。 */
    static void switchTab(Activity from, int fromIndex, int toIndex) {
        if (from == null || from.isFinishing() || fromIndex == toIndex) return;
        Intent intent = new Intent(from, TABS[toIndex]);
        intent.putExtra(EXTRA_FROM_TAB, fromIndex);
        if (toIndex == HOME) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        }
        from.startActivity(intent);
        // 去掉整页横向翻页动画，只保留底部胶囊自身的滑动。
        from.overridePendingTransition(0, 0);
        from.finish();
        from.overridePendingTransition(0, 0);
    }

    /** 渲染当前页签高亮并绑定四项点击。 */
    static void bind(final Activity activity, final int active) {
        LinearLayout home = activity.findViewById(R.id.navHome);
        LinearLayout local = activity.findViewById(R.id.navDiscover);
        LinearLayout recent = activity.findViewById(R.id.navRecent);
        LinearLayout mine = activity.findViewById(R.id.navMine);
        int from = active;
        Intent intent = activity.getIntent();
        if (intent != null && intent.hasExtra(EXTRA_FROM_TAB)) {
            from = intent.getIntExtra(EXTRA_FROM_TAB, active);
            intent.removeExtra(EXTRA_FROM_TAB);
        }
        renderColors(activity, active);
        if (from != active) {
            movePill(activity, from, active, true);
        } else {
            movePill(activity, active, active, false);
        }
        if (home != null) {
            home.setOnClickListener(v -> {
                if (active == HOME) return;
                switchTab(activity, active, HOME);
            });
        }
        if (local != null) {
            local.setOnClickListener(v -> {
                if (active == LOCAL) return;
                switchTab(activity, active, LOCAL);
            });
        }
        if (recent != null) {
            recent.setOnClickListener(v -> {
                if (active == RECENT) return;
                switchTab(activity, active, RECENT);
            });
        }
        if (mine != null) {
            mine.setOnClickListener(v -> {
                if (active == MINE) return;
                switchTab(activity, active, MINE);
            });
        }
    }

    /** 选中项：主题色图标与粗体标签；胶囊背景统一由 navPillIndicator 承担。 */
    static void render(Activity activity, int active) {
        renderColors(activity, active);
        movePill(activity, active, active, false);
    }

    private static void renderColors(Activity activity, int active) {
        LinearLayout[] items = {
                activity.findViewById(R.id.navHome), activity.findViewById(R.id.navDiscover),
                activity.findViewById(R.id.navRecent), activity.findViewById(R.id.navMine)
        };
        int[] icons = {R.id.navHomeIcon, R.id.navDiscoverIcon, R.id.navRecentIcon,
                R.id.navMineIcon};
        int[] labels = {R.id.navHomeLabel, R.id.navDiscoverLabel, R.id.navRecentLabel,
                R.id.navMineLabel};
        for (int i = 0; i < items.length; i++) {
            if (items[i] == null) continue;
            boolean on = i == active;
            int color = on ? ThemeColors.accent(activity)
                    : activity.getColor(R.color.text_muted);
            items[i].setBackgroundResource(0);
            ImageView icon = items[i].findViewById(icons[i]);
            TextView label = items[i].findViewById(labels[i]);
            if (icon != null) icon.setColorFilter(color);
            if (label != null) {
                label.setTextColor(color);
                label.setTypeface(Typeface.create("sans-serif",
                        on ? Typeface.BOLD : Typeface.NORMAL));
            }
        }
    }

    /** 计算两个槽位的水平位置，让胶囊从 fromSlot 平滑滑到 toSlot（首帧前定位避免闪跳）。 */
    private static void movePill(final Activity activity, final int fromSlot,
                                 final int toSlot, final boolean animate) {
        final View dock = activity.findViewById(R.id.bottomNav);
        final View pill = activity.findViewById(R.id.navPillIndicator);
        if (dock == null || pill == null) return;
        if (!animate) {
            dock.post(() -> {
                LinearLayout[] items = slots(activity);
                if (items == null || activity.isFinishing()) return;
                placePillAt(pill, items[toSlot], activity, toSlot == fromSlot);
            });
            return;
        }
        dock.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                dock.getViewTreeObserver().removeOnPreDrawListener(this);
                if (activity.isFinishing()) return true;
                LinearLayout[] items = slots(activity);
                if (items == null) return true;
                int pw = pillWidth(items[toSlot], activity);
                ViewGroup.LayoutParams lp = pill.getLayoutParams();
                if (lp.width != pw) {
                    lp.width = pw;
                    pill.setLayoutParams(lp);
                }
                float fromX = targetX(items[fromSlot], pill, pw);
                float toX = targetX(items[toSlot], pill, pw);
                pill.animate().cancel();
                pill.setTranslationX(fromX);
                pill.post(() -> {
                    if (activity.isFinishing()) return;
                    pill.animate().translationX(toX)
                            .setDuration(320L)
                            .setInterpolator(new PathInterpolator(0.22f, 0.9f, 0.24f, 1f))
                            .start();
                });
                return true;
            }
        });
    }

    private static LinearLayout[] slots(Activity activity) {
        LinearLayout[] items = {
                activity.findViewById(R.id.navHome), activity.findViewById(R.id.navDiscover),
                activity.findViewById(R.id.navRecent), activity.findViewById(R.id.navMine)
        };
        for (LinearLayout item : items) {
            if (item == null || item.getWidth() <= 0) return null;
        }
        return items;
    }

    private static int pillWidth(LinearLayout item, Activity activity) {
        return item.getWidth() - dp(activity, 4);
    }

    private static void placePillAt(View pill, LinearLayout item, Activity activity, boolean widthToo) {
        int pillWidth = pillWidth(item, activity);
        ViewGroup.LayoutParams lp = pill.getLayoutParams();
        if (lp.width != pillWidth) {
            lp.width = pillWidth;
            pill.setLayoutParams(lp);
        }
        pill.setAlpha(1f);
        pill.setTranslationX(targetX(item, pill, pillWidth));
    }

    private static float targetX(View item, View pill, int pillWidth) {
        float itemCenterInDock = item.getLeft() + item.getWidth() / 2f;
        float pillLeftInDock = itemCenterInDock - pillWidth / 2f;
        return pillLeftInDock - pill.getLeft();
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    static void hideBack(Activity activity, int id) {
        View back = activity.findViewById(id);
        if (back != null) back.setVisibility(View.GONE);
    }
}
