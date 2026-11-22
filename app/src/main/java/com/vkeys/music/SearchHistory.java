package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/**
 * Recent search keywords, newest first.
 *
 * <p>Deliberately a tiny JSON list in SharedPreferences: no database, no extra dependency, and
 * the whole feature costs a few hundred bytes in the APK. Capped at {@link #MAX} entries as
 * specified.</p>
 */
public final class SearchHistory {
    private static final String PREFS = "search_history";
    private static final String KEY = "items";
    static final int MAX = 10;

    private SearchHistory() {
    }

    static List<String> all(Context context) {
        List<String> items = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY, "[]");
            JSONArray array = new JSONArray(raw == null ? "[]" : raw);
            for (int i = 0; i < array.length() && items.size() < MAX; i++) {
                String value = array.optString(i, "").trim();
                if (!value.isEmpty()) items.add(value);
            }
        } catch (Exception ignored) {
        }
        return items;
    }

    /** Records a keyword, moving duplicates to the front and trimming to {@link #MAX}. */
    static void add(Context context, String keyword) {
        String value = keyword == null ? "" : keyword.trim();
        if (value.isEmpty()) return;
        List<String> items = all(context);
        items.remove(value);
        items.add(0, value);
        while (items.size() > MAX) items.remove(items.size() - 1);
        save(context, items);
    }

    static void clear(Context context) {
        prefs(context).edit().remove(KEY).commit();
    }

    private static void save(Context context, List<String> items) {
        JSONArray array = new JSONArray();
        for (String item : items) array.put(item);
        prefs(context).edit().putString(KEY, array.toString()).commit();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
