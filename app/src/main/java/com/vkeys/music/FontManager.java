package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.util.Log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * User-selectable lyric typeface.
 *
 * <p>Every bundled face is an open-source (SIL OFL 1.1) family, subset to the same character set
 * as the original 霞鹜文楷 build: ASCII + GB2312 level-1 (3755 hanzi) + CJK punctuation, 3970
 * glyphs. That keeps each file between 0.9 and 2.4 MB instead of the 8–13 MB originals while still
 * covering every character a Chinese lyric realistically uses; anything rarer falls back to the
 * system font through Android's normal fallback chain.</p>
 *
 * <p>Sources, licences and the exact subsetting command live in {@code docs/FONTS.md}. The list is
 * data-driven: a face whose asset was not shipped simply does not appear in the picker, so adding
 * or dropping a font is a one-line change here plus the file itself.</p>
 */
final class FontManager {
    private static final String TAG = "VKeysFont";
    private static final String PREFS = "lyric_font";
    private static final String KEY_FONT = "font_id";

    static final String ID_SYSTEM = "system";

    /** One selectable face: an id, a human label, the packaged asset (null = system font). */
    static final class Face {
        final String id;
        final String label;
        final String asset;
        /** Short description shown under the preview line. */
        final String note;

        Face(String id, String label, String asset, String note) {
            this.id = id;
            this.label = label;
            this.asset = asset;
            this.note = note;
        }
    }

    static final Face SYSTEM = new Face(ID_SYSTEM, "系统字体", null, "跟随手机，最省心");
    static final Face WENKAI = new Face("wenkai", "霞鹜文楷", "fonts/wenkai.ttf", "楷体 · 温和耐看");
    static final Face SMILE = new Face("smile", "得意黑", "fonts/smile.ttf", "斜切黑体 · 有冲劲");
    static final Face ZHUQUE = new Face("zhuque", "朱雀仿宋", "fonts/zhuque.ttf", "仿宋 · 书卷气");
    static final Face NOTO_SANS = new Face("notosans", "思源黑体", "fonts/notosans.ttf", "黑体 · 端正通用");
    static final Face NOTO_SERIF = new Face("notoserif", "思源宋体", "fonts/notoserif.ttf", "宋体 · 适合长句");
    static final Face PIXEL = new Face("pixel", "方舟像素", "fonts/pixel.ttf", "像素 · 复古味道");

    /** Declaration order is the order the picker shows. */
    private static final Face[] ALL = {
            SYSTEM, WENKAI, ZHUQUE, NOTO_SERIF, NOTO_SANS, SMILE, PIXEL,
    };

    /** Loaded faces, by id. Fonts are large; loading one twice would be wasteful. */
    private static final Map<String, Typeface> CACHE = new LinkedHashMap<>();

    private FontManager() {
    }

    /** The faces whose asset is actually packaged, system font always first. */
    static List<Face> faces(Context context) {
        List<Face> out = new ArrayList<>();
        for (Face face : ALL) {
            if (face.asset == null || assetExists(context, face.asset)) out.add(face);
        }
        return out;
    }

    static String selectedId(Context context) {
        String id = prefs(context).getString(KEY_FONT, ID_SYSTEM);
        // A face dropped from a later build must not leave the app pointing at a missing file.
        return faceById(context, id) == null ? ID_SYSTEM : id;
    }

    static void select(Context context, String id) {
        Face face = faceById(context, id);
        prefs(context).edit().putString(KEY_FONT, face == null ? ID_SYSTEM : face.id).apply();
    }

    /**
     * Typeface for the current selection, or {@code null} to mean "use the view's default".
     * A broken or missing asset degrades to the system font instead of throwing.
     */
    static Typeface lyricTypeface(Context context) {
        return typeface(context, faceById(context, selectedId(context)));
    }

    /** Typeface of one face; {@code null} for the system font or a missing asset. */
    static Typeface typeface(Context context, Face face) {
        if (face == null || face.asset == null) return null;
        Typeface cached = CACHE.get(face.id);
        if (cached != null) return cached;
        try {
            Typeface loaded = Typeface.createFromAsset(context.getAssets(), face.asset);
            CACHE.put(face.id, loaded);
            return loaded;
        } catch (Exception e) {
            Log.w(TAG, "asset font unavailable (" + face.asset + "): " + e.getMessage());
            return null;
        }
    }

    /** Human label for the currently selected font. */
    static String label(Context context) {
        Face face = faceById(context, selectedId(context));
        return face == null ? "系统字体" : face.label;
    }

    /** True when at least one bundled face exists, so a row can say so honestly. */
    static boolean assetAvailable(Context context) {
        return faces(context).size() > 1;
    }

    static Face faceById(Context context, String id) {
        if (id == null) return null;
        for (Face face : faces(context)) {
            if (face.id.equals(id)) return face;
        }
        return null;
    }

    /**
     * Asset names packaged under {@code assets/fonts}, listed once.
     *
     * <p>Listing the asset directory is disk IO; {@link #selectedId} is called from every lyric
     * surface, so it must not touch the file system on the main thread more than once.</p>
     */
    private static volatile java.util.Set<String> packaged;

    private static boolean assetExists(Context context, String asset) {
        java.util.Set<String> names = packaged;
        if (names == null) {
            names = new java.util.HashSet<>();
            try {
                String[] list = context.getAssets().list("fonts");
                if (list != null) java.util.Collections.addAll(names, list);
            } catch (Exception ignored) {
            }
            packaged = names;
        }
        return names.contains(asset.substring(asset.lastIndexOf('/') + 1));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
