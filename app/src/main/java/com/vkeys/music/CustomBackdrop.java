package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The user's own player background.
 *
 * <p>The player tints itself from the current artwork, which is pleasant but not personal. This
 * lets the person pick any image as the player backdrop; it is copied into app storage once, so
 * the choice survives the source picker, a restart, and the original file being moved or
 * deleted.</p>
 *
 * <p>Stored at {@code files/player_background.jpg}. A single slot on purpose: several backgrounds
 * would need a picker UI and a way to name them, which is more than "换成我自己的图" asks for.</p>
 */
final class CustomBackdrop {

    private static final String NAME = "player_background.jpg";
    private static final String PREFS = "appearance";
    private static final String KEY_ENABLED = "backdrop_enabled";
    /** Longest side kept on disk; the player draws it behind a blur anyway. */
    private static final int MAX_DIMEN = 1440;

    private CustomBackdrop() {
    }

    private static File file(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), NAME);
    }

    static boolean hasImage(Context context) {
        File target = file(context);
        return target.exists() && target.length() > 0;
    }

    static boolean enabled(Context context) {
        return hasImage(context) && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, true);
    }

    static void setEnabled(Context context, boolean value) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, value).apply();
    }

    /** Decodes the stored backdrop, or null when there is none. */
    static Bitmap load(Context context) {
        File target = file(context);
        if (!target.exists() || target.length() == 0) return null;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(target.getAbsolutePath(), options);
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Copies the chosen image into app storage, downscaled.
     *
     * @return true when the image was stored; false means the URI could not be read
     */
    static boolean importFrom(Context context, Uri uri) {
        if (uri == null) return false;
        Bitmap decoded = decode(context, uri);
        if (decoded == null) return false;

        Bitmap scaled = decoded;
        int longest = Math.max(decoded.getWidth(), decoded.getHeight());
        if (longest > MAX_DIMEN) {
            float scale = MAX_DIMEN / (float) longest;
            scaled = Bitmap.createScaledBitmap(decoded,
                    Math.max(1, Math.round(decoded.getWidth() * scale)),
                    Math.max(1, Math.round(decoded.getHeight() * scale)), true);
            if (scaled != decoded) decoded.recycle();
        }

        File target = file(context);
        File tmp = new File(target.getParentFile(), NAME + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            scaled.compress(Bitmap.CompressFormat.JPEG, 88, out);
        } catch (Throwable e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return false;
        }
        setEnabled(context, true);
        return true;
    }

    private static Bitmap decode(Context context, Uri uri) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            return BitmapFactory.decodeStream(in);
        } catch (Throwable e) {
            return null;
        }
    }

    /** Removes the stored backdrop and turns the feature off. */
    static void clear(Context context) {
        File target = file(context);
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        setEnabled(context, false);
    }
}
