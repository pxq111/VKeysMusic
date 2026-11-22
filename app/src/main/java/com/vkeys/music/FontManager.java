package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;

/**
 * User-selectable lyric typeface.
 *
 * <p>Two options only, on purpose: the system font and a bundled LXGW WenKai subset. The subset
 * was cut to GB2312 level-1 (3876 glyphs, 1.7 MB) instead of shipping the 13 MB original, which
 * keeps the APK small while still covering every common Chinese lyric character. Missing rare
 * characters fall back to the system font through Android's normal font fallback.</p>
 */
final class FontManager {
    private static final String PREFS = "lyric_font";
    private static final String KEY_FONT = "font_id";
    private static final String ASSET = "fonts/wenkai.ttf";

    static final String ID_SYSTEM = "system";
    static final String ID_WENKAI = "wenkai";

    /** Loaded once; the file is large enough that reloading per screen would be wasteful. */
    private static Typeface wenkai;

    private FontManager() {
    }

    static String selectedId(Context context) {
        return prefs(context).getString(KEY_FONT, ID_SYSTEM);
    }

    static void select(Context context, String id) {
        String value = ID_WENKAI.equals(id) ? ID_WENKAI : ID_SYSTEM;
        prefs(context).edit().putString(KEY_FONT, value).apply();
    }

    /**
     * Typeface for the current selection, or {@code null} to mean "use the view's default".
     * A broken or missing asset degrades to the system font instead of throwing.
     */
    static Typeface lyricTypeface(Context context) {
        if (!ID_WENKAI.equals(selectedId(context))) return null;
        return wenkai != null ? wenkai : loadWenkai(context);
    }

    private static synchronized Typeface loadWenkai(Context context) {
        if (wenkai != null) return wenkai;
        try {
            wenkai = Typeface.createFromAsset(context.getAssets(), ASSET);
        } catch (Exception e) {
            android.util.Log.w("VKeysFont", "asset font unavailable: " + e.getMessage());
            wenkai = null;
        }
        return wenkai;
    }

    /** Human label for the currently selected font. */
    static String label(Context context) {
        return ID_WENKAI.equals(selectedId(context)) ? "霞鹜文楷" : "系统字体";
    }

    /** True when the bundled font asset exists, so the settings row can say so honestly. */
    static boolean assetAvailable(Context context) {
        try {
            String[] list = context.getAssets().list("fonts");
            if (list != null) {
                for (String name : list) {
                    if (name.endsWith(".ttf")) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
