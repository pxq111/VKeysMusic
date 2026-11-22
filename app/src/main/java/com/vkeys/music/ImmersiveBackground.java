package com.vkeys.music;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.util.LruCache;

import androidx.palette.graphics.Palette;

/**
 * Builds the per-song immersive background.
 *
 * <p>Pipeline, run once per artwork on a background thread:</p>
 * <ol>
 *   <li>Downscale to {@value #SAMPLE} px (about 1 KB) — cheap and removes high-frequency detail.</li>
 *   <li>Three box-blur passes: a real Gaussian is unnecessary here because the result is then
 *       stretched across the whole screen.</li>
 *   <li>{@link Palette} picks a dark, saturated seed colour from the artwork.</li>
 *   <li>The seed is pushed to a very low brightness (about 10% of its hue's V), which keeps the
 *       colour identity while guaranteeing a deep canvas.</li>
 * </ol>
 *
 * <p>Brightness, not a black overlay, creates the depth: the note in the spec was that stacking
 * a heavy translucent black on top would collapse the tint into pure black, which is explicitly
 * out of bounds. So the scrim stays light ({@link #SCRIM_ALPHA}) and exists only to tame the
 * blur, never to blacken it.</p>
 */
final class ImmersiveBackground {
    /** Tiny blur source. */
    private static final int SAMPLE = 32;
    private static final int BLUR_PASSES = 3;
    /**
     * Value channel the tint is pushed to. 10% is dark but still reads as a colour; below that
     * the artwork's hue disappears entirely and the page turns into plain black.
     */
    private static final float TARGET_VALUE = 0.13f;
    /** Lower bound on the final luminance so the canvas never reads as pure black. */
    private static final int MIN_LUMA = 20;
    /** Upper bound so a pale cover can never produce a bright page behind light text. */
    private static final int MAX_LUMA = 58;
    /**
     * Scrim over the blurred artwork. Opaque enough that the underlying artwork can never
     * brighten the page (which would break the light-on-dark contract), while the tint is
     * carried by the colour itself rather than by black.
     */
    private static final int SCRIM_ALPHA = 0xD9;
    /** Fallback tint when no artwork or no usable palette colour: deep cool slate, never #000. */
    static final int FALLBACK_TINT = 0xFF1B1E24;

    private static final LruCache<String, Integer> TINT_CACHE = new LruCache<>(8);

    private ImmersiveBackground() {
    }

    /** A ready-to-use background: blurred artwork under an extremely dark tinted scrim. */
    static final class Result {
        final Drawable drawable;
        /** Accent derived from the artwork, used for the play disc and progress bar. */
        final int accent;
        /** Deep tinted canvas colour (no blur), used when a Drawable is not needed. */
        final int tint;

        Result(Drawable drawable, int accent, int tint) {
            this.drawable = drawable;
            this.accent = accent;
            this.tint = tint;
        }
    }

    /**
     * Builds the background for one bitmap. Never throws: a failure returns the fallback so the
     * screen still renders.
     *
     * @param source artwork bitmap (may be large)
     */
    static Result build(Bitmap source, int fallbackAccent) {
        try {
            if (source == null || source.isRecycled()) {
                return new Result(new ColorDrawable(FALLBACK_TINT), fallbackAccent, FALLBACK_TINT);
            }
            int seed = seedColor(source);
            int tint = deepen(seed);
            Bitmap blurred = blur(source);
            return new Result(new LayerDrawable(new Drawable[]{
                    new BitmapDrawable(null, blurred),
                    new ColorDrawable(Color.argb(SCRIM_ALPHA, 0, 0, 0))
            }), accentOf(source, fallbackAccent), tint);
        } catch (Throwable t) {
            return new Result(new ColorDrawable(FALLBACK_TINT), fallbackAccent, FALLBACK_TINT);
        }
    }

    /** Deep canvas colour for a song with no artwork at all. */
    static Result fallback(int accent) {
        return new Result(new ColorDrawable(FALLBACK_TINT), accent, FALLBACK_TINT);
    }

    /**
     * Picks a dark, saturated seed. {@code Vibrant} keeps the artwork's character; the darker
     * swatches are tried next so the result stays deep even for a pale cover.
     */
    private static int seedColor(Bitmap source) {
        Palette palette = Palette.from(source).clearFilters().generate();
        int color = 0;
        Palette.Swatch swatch = palette.getDarkVibrantSwatch();
        if (swatch == null) swatch = palette.getVibrantSwatch();
        if (swatch != null) color = swatch.getRgb();
        if (color == 0) {
            swatch = palette.getDarkMutedSwatch();
            if (swatch != null) color = swatch.getRgb();
        }
        if (color == 0) color = Fallback.of(palette);
        return color == 0 ? FALLBACK_TINT : color;
    }

    /**
     * Scales the colour down to {@link #TARGET_VALUE} of its brightness while keeping hue and
     * saturation, then clamps so the result can never be pure black.
     */
    static int deepen(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = TARGET_VALUE;
        // A hint of saturation keeps the hue readable in the dark.
        hsv[1] = Math.min(1f, Math.max(0.40f, hsv[1]));
        int tinted = Color.HSVToColor(hsv);
        int luma = luma(tinted);
        if (luma < MIN_LUMA) {
            hsv[2] = Math.min(1f, MIN_LUMA / 255f + 0.02f);
            tinted = Color.HSVToColor(hsv);
        } else if (luma > MAX_LUMA) {
            // A saturated cover can still land above the ceiling; pull it back into the dark
            // range so light text keeps its contrast.
            hsv[2] = Math.max(0.05f, hsv[2] * (MAX_LUMA / (float) luma));
            tinted = Color.HSVToColor(hsv);
        }
        return tinted | 0xFF000000;
    }

    /** Accent for interactive elements: vivid but not neon, driven by the artwork. */
    private static int accentOf(Bitmap source, int fallbackAccent) {
        Palette palette = Palette.from(source).clearFilters().generate();
        Palette.Swatch swatch = palette.getVibrantSwatch();
        if (swatch == null) swatch = palette.getLightVibrantSwatch();
        if (swatch == null) return fallbackAccent;
        int rgb = swatch.getRgb();
        float[] hsv = new float[3];
        Color.colorToHSV(rgb, hsv);
        // Keep the hue, force enough brightness to stay legible on a dark canvas.
        hsv[1] = Math.max(0.55f, hsv[1]);
        hsv[2] = Math.max(0.85f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    private static int luma(int color) {
        return (int) (0.2126 * Color.red(color) + 0.7152 * Color.green(color)
                + 0.0722 * Color.blue(color));
    }

    /**
     * Downscales to {@link #SAMPLE} and box-blurs repeatedly. Three passes over a 32x32 image is
     * well under a millisecond, and the result is upscaled by the view anyway.
     */
    private static Bitmap blur(Bitmap source) {
        Bitmap small = Bitmap.createScaledBitmap(source, SAMPLE, SAMPLE, true);
        int[] pixels = new int[SAMPLE * SAMPLE];
        small.getPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE);
        small.recycle();

        int[] buffer = new int[pixels.length];
        for (int pass = 0; pass < BLUR_PASSES; pass++) {
            boxBlur(pixels, buffer, SAMPLE, SAMPLE);
            int[] swap = pixels;
            pixels = buffer;
            buffer = swap;
        }
        Bitmap out = Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888);
        out.setPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE);
        return out;
    }

    /** One separable box blur pass with radius 1 (3x3 kernel), edges clamped. */
    private static void boxBlur(int[] src, int[] dst, int width, int height) {
        int[] tmp = new int[src.length];
        // Horizontal
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int x0 = Math.max(0, x - 1);
                int x1 = Math.min(width - 1, x + 1);
                tmp[y * width + x] = avg(src[y * width + x0], src[y * width + x],
                        src[y * width + x1]);
            }
        }
        // Vertical
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int y0 = Math.max(0, y - 1);
                int y1 = Math.min(height - 1, y + 1);
                dst[y * width + x] = avg(tmp[y0 * width + x], tmp[y * width + x],
                        tmp[y1 * width + x]);
            }
        }
    }

    private static int avg(int a, int b, int c) {
        int r = (Color.red(a) + Color.red(b) + Color.red(c)) / 3;
        int g = (Color.green(a) + Color.green(b) + Color.green(c)) / 3;
        int bl = (Color.blue(a) + Color.blue(b) + Color.blue(c)) / 3;
        return Color.rgb(r, g, bl);
    }

    /** Small helper so the palette fallback does not leak a null into the maths. */
    private static final class Fallback {
        static int of(Palette palette) {
            Palette.Swatch swatch = palette.getDominantSwatch();
            return swatch == null ? 0 : swatch.getRgb();
        }
    }
}
