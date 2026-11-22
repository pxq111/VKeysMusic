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
     * Sets the artwork drawn when no bitmap is available.
     *
     * @param seed  text the gradient colours derive from (name, title, genre...)
     * @param glyph one of {@link ArtworkPlaceholder}'s {@code GLYPH_*} marks
     */
    public void setPlaceholder(String seed, int glyph) {
        String next = seed == null ? "" : seed;
        int hash = next.hashCode() * 31 + glyph;
        if (hash == placeholderSeed && next.equals(placeholderText)) return;
        placeholderSeed = hash;
        placeholderText = next;
        placeholderGlyph = glyph;
        if (getDrawable() == null) invalidate();
    }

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
            drawPlaceholder(canvas);
            return;
        }
        canvas.save();
        canvas.clipPath(clip);
        super.onDraw(canvas);
        canvas.restore();
    }

    /**
     * The designed fallback: the seed's gradient, a top sheen and the glyph, so a card without
     * artwork still looks like a cover instead of a hole in the layout.
     */
    private void drawPlaceholder(Canvas canvas) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        int base = ArtworkPlaceholder.colorFromText(placeholderText);
        canvas.save();
        canvas.clipPath(clip);
        backgroundPaint.setShader(new LinearGradient(0, 0, bounds.width(), bounds.height(),
                new int[]{ArtworkPlaceholder.lighten(base, 0.22f), base,
                        ArtworkPlaceholder.darken(base, 0.48f)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(bounds, backgroundPaint);
        backgroundPaint.setShader(null);
        sheenPaint.setShader(new LinearGradient(0, 0, 0, bounds.height() * 0.62f,
                new int[]{0x26FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, bounds.width(), bounds.height() * 0.62f, sheenPaint);
        sheenPaint.setShader(null);

        RectF glyphBox = circular
                ? new RectF(bounds.centerX() - bounds.width() / 2f,
                bounds.centerY() - bounds.height() / 2f,
                bounds.centerX() + bounds.width() / 2f,
                bounds.centerY() + bounds.height() / 2f)
                : bounds;
        ArtworkPlaceholder.drawGlyph(canvas, glyphBox, placeholderGlyph,
                circular ? 0.46f : 0.42f, 0xA6FFFFFF);
        if (circular) {
            // Ring so a portrait badge reads as a deliberate avatar, not a cropped square.
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2));
            ring.setColor(0x33FFFFFF);
            float r = Math.min(bounds.width(), bounds.height()) / 2f - dp(1);
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), r, ring);
        }
        canvas.restore();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
