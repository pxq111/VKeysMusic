package com.vkeys.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * ImageView with a true rounded clip and a restrained local placeholder drawn in code.
 * No blur, no translucent overlay, no external image library.
 */
public class CoverImageView extends ImageView {
    private final Path clip = new Path();
    private final RectF bounds = new RectF();
    private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float radius;

    /**
     * Fallback artwork drawn while (or instead of) a network cover. Every image in the app gets
     * one, so a missing or failed load leaves a designed card rather than an empty grey box.
     */
    private int placeholderSeed = 0;
    private String placeholderText = "";
    private int placeholderGlyph = ArtworkPlaceholder.GLYPH_NOTE;
    /** Circular placeholder badge, used for artist portraits. */
    private boolean circular;

    public CoverImageView(Context context) {
        this(context, null);
    }

    public CoverImageView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CoverImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        radius = dp(14);
        setScaleType(ScaleType.CENTER_CROP);
        // Dark placeholder so an unloaded cover never flashes white on the dark canvas.
        sheenPaint.setShader(new LinearGradient(0, 0, 0, 1,
                new int[]{0x26FFFFFF, 0x00000000}, null, Shader.TileMode.CLAMP));
    }

    /**
     * Sets the artwork shown when no bitmap of the caller's own is available.
     *
     * <p>This used to configure a drawn gradient plus a glyph. It now picks a real photograph, so
     * a card without its own picture looks like a cover rather than a coloured rectangle. The
     * {@code glyph} argument is kept because it still distinguishes the <em>kind</em> of tile
     * (a genre, a portrait, a chart) and therefore steers which pool of photos is used.</p>
     *
     * @param seed  text that picks a stable photo (name, title, genre...)
     * @param glyph one of {@link ArtworkPlaceholder}'s {@code GLYPH_*} marks
     */
    public void setPlaceholder(String seed, int glyph) {
        String next = seed == null ? "" : seed;
        int hash = next.hashCode() * 31 + glyph;
        if (hash == placeholderSeed && next.equals(placeholderText)) return;
        placeholderSeed = hash;
        placeholderText = next;
        placeholderGlyph = glyph;
        if (getDrawable() == null) loadPlaceholder();
    }

    /** Explicit photo URL for the placeholder, overriding the seed-derived pick. */
    private String placeholderUrl;

    /** Packaged drawable for the placeholder, or 0 to fall back to {@link #placeholderUrl}. */
    private int placeholderRes;

    /**
     * Points the placeholder at a bundled drawable. Preferred over any URL: a packaged image
     * decodes synchronously, so the tile is painted on the very first frame with no spinner and
     * no network.
     */
    public void setPlaceholderRes(int resId) {
        if (resId == placeholderRes) return;
        placeholderRes = resId;
        if (getDrawable() == null) loadPlaceholder();
    }

    /**
     * Shows a bundled drawable immediately as the tile's artwork.
     *
     * @return true when the drawable was applied
     */
    public boolean showBundled(int resId) {
        if (resId == 0) return false;
        android.graphics.drawable.Drawable drawable = loadBundledDrawable(resId);
        if (drawable == null) return false;
        setImageDrawable(drawable);
        return true;
    }

    /** Decoded-once cache shared by every tile that shows the same bundled artwork. */
    private static final java.util.Map<Integer, android.graphics.drawable.Drawable> BUNDLED =
            new java.util.HashMap<>();

    private android.graphics.drawable.Drawable loadBundledDrawable(int resId) {
        synchronized (BUNDLED) {
            android.graphics.drawable.Drawable cached = BUNDLED.get(resId);
            if (cached != null) return cached;
        }
        try {
            android.graphics.BitmapFactory.Options options =
                    new android.graphics.BitmapFactory.Options();
            options.inScaled = false;
            android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeResource(
                    getResources(), resId, options);
            if (bitmap == null) return null;
            android.graphics.drawable.BitmapDrawable drawable =
                    new android.graphics.drawable.BitmapDrawable(getResources(), bitmap);
            synchronized (BUNDLED) {
                BUNDLED.put(resId, drawable);
            }
            return drawable;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** Points the placeholder at one specific photo (banners, charts, the AI card). */
    public void setPlaceholderPhoto(String url) {
        placeholderUrl = url == null ? "" : url.trim();
        if (getDrawable() == null) loadPlaceholder();
    }

    /**
     * Resolves and fetches the fallback photograph.
     *
     * <p>Deliberately routed through {@link ImageLoader}: the photo is a normal remote image, so it
     * gets the same LRU cache as every real cover and costs nothing on the second scroll.</p>
     */
    private void loadPlaceholder() {
        if (placeholderLoading) return;
        // A packaged image always wins: it is already on disk, so there is nothing to wait for.
        if (placeholderRes != 0) {
            android.graphics.drawable.Drawable bundled = loadBundledDrawable(placeholderRes);
            if (bundled != null) {
                setImageDrawable(bundled);
                return;
            }
        }
        String url = placeholderUrl;
        if (url == null || url.isEmpty()) {
            url = Photos.bySeed(placeholderText + "#" + placeholderGlyph, Photos.PLACEHOLDERS);
        }
        if (url.isEmpty()) return;
        placeholderLoading = true;
        final String expected = url;
        final String seedAtStart = placeholderText;
        ImageLoader.loadInto(expected, this, new ImageLoader.Callback() {
            @Override
            public void onBitmap(Bitmap bitmap) {
                placeholderLoading = false;
                // Ignore a late arrival after the tile was rebound to another item.
                if (!seedAtStart.equals(placeholderText)) return;
                if (bitmap != null && getDrawable() == null) setImageBitmap(bitmap);
            }
        });
    }

    private boolean placeholderLoading;

    public void setPlaceholder(String seed) {
        setPlaceholder(seed, ArtworkPlaceholder.GLYPH_NOTE);
    }

    /** Draws the placeholder as a circle (artist portraits) instead of a rounded square. */
    public void setCircularPlaceholder(boolean value) {
        circular = value;
        invalidate();
    }

    /** True once a real bitmap is shown, so callers can decide about extra overlays. */
    public boolean hasArtwork() {
        Drawable drawable = getDrawable();
        return drawable instanceof BitmapDrawable
                && ((BitmapDrawable) drawable).getBitmap() != null;
    }

    public void setCornerRadiusDp(float value) {
        radius = dp(value);
        buildClip();
        invalidate();
    }

    /**
     * Called whenever a new bitmap lands in this view, so callers can derive things from the
     * artwork (the immersive background tint) without re-fetching the image.
     */
    public interface OnArtworkAvailable {
        void onArtwork(Bitmap bitmap);
    }

    private OnArtworkAvailable artworkListener;
    /** Identity of the bitmap already reported, so a redraw does not retrigger the callback. */
    private Bitmap reported;

    public void setOnArtworkAvailable(OnArtworkAvailable listener) {
        artworkListener = listener;
        reported = null;
        notifyArtworkIfReady();
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        reported = null;
        notifyArtworkIfReady();
    }

    private void notifyArtworkIfReady() {
        if (artworkListener == null) return;
        Drawable drawable = getDrawable();
        if (!(drawable instanceof BitmapDrawable)) return;
        Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
        if (bitmap == null || bitmap.isRecycled() || bitmap == reported) return;
        reported = bitmap;
        artworkListener.onArtwork(bitmap);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        bounds.set(0, 0, w, h);
        buildClip();
    }

    private void buildClip() {
        clip.reset();
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (getDrawable() == null) {
            drawEmptyState(canvas);
            return;
        }
        canvas.save();
        canvas.clipPath(clip);
        super.onDraw(canvas);
        canvas.restore();
    }

    /**
     * First frame before any photograph has arrived.
     *
     * <p>A flat near-black fill in the card's own colour: it is a loading state visible for a few
     * hundred milliseconds, and it keeps the grid from flashing white on a dark canvas. The real
     * fallback photo is fetched by {@link #loadPlaceholder()} and replaces this as soon as it
     * decodes.</p>
     */
    private void drawEmptyState(Canvas canvas) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        canvas.save();
        canvas.clipPath(clip);
        backgroundPaint.setShader(null);
        backgroundPaint.setColor(0xFF23262C);
        canvas.drawRect(bounds, backgroundPaint);
        if (circular) {
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2));
            ring.setColor(0x22FFFFFF);
            float r = Math.min(bounds.width(), bounds.height()) / 2f - dp(1);
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), r, ring);
        }
        canvas.restore();
        // Kick the download off after the first frame so layout is never blocked by it.
        if (!placeholderLoading) post(this::loadPlaceholder);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
