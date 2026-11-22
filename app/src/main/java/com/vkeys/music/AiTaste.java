package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The one preference the 豆包 flow still needs: an optional taste hint ("更摇滚一点") that is
 * appended to the question.
 *
 * <p>Everything that used to live next to it - provider presets, API keys, base URLs, model
 * names - is gone with the direct-API implementation. 豆包's own session is the credential now,
 * and it is kept by the platform cookie store, not here.</p>
 */
final class AiTaste {
    private static final String PREFS = "ai_taste";
    private static final String KEY_CHIP = "chip";

    private AiTaste() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The selected hint, or "" for none. */
    static String chip(Context context) {
        if (context == null) return "";
        String value = prefs(context).getString(KEY_CHIP, "");
        return value == null ? "" : value.trim();
    }

    /** Stores the hint; "" clears it. */
    static void setChip(Context context, String chip) {
        if (context == null) return;
        prefs(context).edit().putString(KEY_CHIP, chip == null ? "" : chip.trim()).apply();
    }
}
