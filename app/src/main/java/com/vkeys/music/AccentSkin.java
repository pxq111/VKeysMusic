package com.vkeys.music;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * 让「主题色」真正覆盖全应用。
 *
 * <p>布局 XML 里大量写死了 {@code @color/accent}（极光蓝）以及由它构成的渐变背景，
 * 运行时无法改资源，所以这里在页面恢复显示时遍历视图树，把仍是默认极光蓝的文字色、
 * 纯色/渐变背景替换成用户选中的主题色。自定义绘制控件（进度条、唱片、歌词、播放光球）
 * 则直接读 {@link ThemeColors#accent(android.content.Context)}。</p>
 */
final class AccentSkin {

    /** R.color.accent / accent_deep / accent_2 / accent_3 的默认值（Day/Night 相同）。 */
    private static final int BASE = 0xFF3D8BFF;
    private static final int BASE_DEEP = 0xFF2B6FE0;
    private static final int BASE_2 = 0xFF7C5CFF;
    private static final int BASE_3 = 0xFF12B5A0;

    private AccentSkin() {
    }

    static void apply(Activity activity) {
        if (activity == null) return;
        View root = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (root == null) return;
        int accent = ThemeColors.accent(activity);
        walk(root, accent);
    }

    private static void walk(View view, int accent) {
        if (view == null) return;
        tintView(view, accent);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0, n = group.getChildCount(); i < n; i++) {
                walk(group.getChildAt(i), accent);
            }
        }
    }

    private static void tintView(View view, int accent) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            int tc = tv.getCurrentTextColor();
            if (tc == BASE) {
                tv.setTextColor(accent);
            } else if (tc == BASE_DEEP) {
                tv.setTextColor(ThemeColors.accentDeep(accent));
            }
            ColorStateList hint = tv.getHintTextColors();
            if (hint != null && hint.getDefaultColor() == BASE) {
                tv.setHintTextColor(accent);
            }
            // 文本颜色对应的 compound drawable 渐变染色（如带图标的按钮）。
            Drawable[] comp = tv.getCompoundDrawablesRelative();
            boolean any = false;
            for (Drawable d : comp) {
                if (d != null && tintDrawable(d, accent)) any = true;
            }
            if (any) tv.setCompoundDrawablesRelative(comp[0], comp[1], comp[2], comp[3]);
        }
        Drawable bg = view.getBackground();
        if (bg != null && tintDrawable(bg, accent)) {
            view.setBackground(bg);
        }
    }

    /** 把包含默认极光蓝的 GradientDrawable（含 Ripple/Layer/Inset 包裹）替换成主题色。 */
    private static boolean tintDrawable(Drawable d, int accent) {
        if (d == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        if (d instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) d.mutate();
            boolean changed = false;
            int[] colors = g.getColors();
            if (colors != null && colors.length > 0) {
                int[] out = new int[colors.length];
                for (int i = 0; i < colors.length; i++) {
                    out[i] = map(colors[i], accent, i);
                    if (out[i] != colors[i]) changed = true;
                }
                if (changed) g.setColors(out);
            } else {
                ColorStateList solid = g.getColor();
                if (solid != null && solid.getDefaultColor() == BASE) {
                    g.setColor(accent);
                    changed = true;
                }
            }
            return changed;
        }
        if (d instanceof LayerDrawable) {
            LayerDrawable layer = (LayerDrawable) d.mutate();
            boolean changed = false;
            for (int i = 0; i < layer.getNumberOfLayers(); i++) {
                if (tintDrawable(layer.getDrawable(i), accent)) changed = true;
            }
            return changed;
        }
        return false;
    }

    private static int map(int color, int accent, int index) {
        if (color == BASE) return accent;
        if (color == BASE_DEEP) return ThemeColors.accentDeep(accent);
        if (color == BASE_2) return index > 0 ? lighten(accent, 0.30f) : accent;
        if (color == BASE_3) return lighten(accent, 0.45f);
        return color;
    }

    /** 把颜色向白色混合，得到同色系的浅色端，用于渐变第二段。 */
    static int lighten(int argb, float amount) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        r = Math.min(255, (int) (r + (255 - r) * amount));
        g = Math.min(255, (int) (g + (255 - g) * amount));
        b = Math.min(255, (int) (b + (255 - b) * amount));
        return Color.argb(255, r, g, b);
    }
}
