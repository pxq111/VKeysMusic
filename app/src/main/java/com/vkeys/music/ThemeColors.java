package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * User-selectable accent colour for the View layer.
 *
 * <p>QQ Music uses a green accent ({@code #5CC979}); VKeys ships with orange ({@code #FF6B35}).
 * Rather than forcing one over the other, the setting lets the person choose. This class is the
 * single source of truth: every View that paints an accent asks {@link #accent(Context)} instead of
 * hard-coding a resource, so a change takes effect everywhere without touching resources (which
 * are shared with code this change is not allowed to modify).</p>
 *
 * <p>Values are stored as a plain ARGB integer in SharedPreferences. Unknown / unset values fall
 * back to the shipped orange.</p>
 */
final class ThemeColors {

    private static final String PREFS = "theme";
    private static final String KEY_ACCENT = "accent_argb";

    /** Named presets shown in the settings chooser: 冷调为主，暖色保留为可选。 */
    static final String[] NAMES = {
            "极光蓝（VKeys）", "星河紫", "薄荷青", "活力橙", "樱花粉", "日落金"
    };

    static final int[] COLORS = {
            0xFF5AA7FF, // aurora blue (default)
            0xFF7C5CFF, // nebula violet
            0xFF19C8B2, // mint teal
            0xFFFF7A45, // sunset orange (optional warm)
            0xFFFF6FA5, // sakura pink
            0xFFFFB547  // golden hour
    };

    private ThemeColors() {
    }

    /** The accent the user picked, or the default orange. */
    static int accent(Context context) {
        if (context == null) return COLORS[0];
        int argb = prefs(context).getInt(KEY_ACCENT, COLORS[0]);
        // Sanitize: an out-of-range or transparent stored value is treated as unset.
        if (((argb >>> 24) & 0xFF) < 0x80) return COLORS[0];
        return argb;
    }

    /** Persists a chosen preset index. */
    static void select(Context context, int index) {
        if (index < 0 || index >= COLORS.length) index = 0;
        prefs(context).edit().putInt(KEY_ACCENT, COLORS[index]).apply();
    }

    /** Index of the current accent inside {@link #COLORS}, for the settings radio dialog. */
    static int selectedIndex(Context context) {
        int argb = accent(context);
        for (int i = 0; i < COLORS.length; i++) {
            if (COLORS[i] == argb) return i;
        }
        return 0;
    }

    /** A slightly deeper shade, for pressed / progress states. */
    static int accentDeep(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (0xFF000000)
                | (Math.max(0, (int) (r * 0.82)) << 16)
                | (Math.max(0, (int) (g * 0.82)) << 8)
                | Math.max(0, (int) (b * 0.82));
    }

    /** A faint tint of the accent, for chips and soft backgrounds. */
    static int accentSoft(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (0xFF000000)
                | ((r / 5 + 0x14) << 16)
                | ((g / 5 + 0x14) << 8)
                | (b / 5 + 0x14);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
