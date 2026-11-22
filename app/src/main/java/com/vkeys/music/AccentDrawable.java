package com.vkeys.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * The play disc. Unlike a shape drawable it can be recoloured at runtime, so the button follows
 * the accent extracted from the current artwork instead of staying a fixed orange.
 *
 * <p>The soft halo is drawn as two concentric translucent rings with the same geometry as the
 * body: uniform offsets only, so the button always stays a perfect circle.</p>
 */
final class AccentDrawable extends Drawable {
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    private AccentDrawable(Context context, int accent) {
        density = context.getResources().getDisplayMetrics().density;
        body.setStyle(Paint.Style.FILL);
        halo.setStyle(Paint.Style.FILL);
        setAccent(accent);
    }

    static AccentDrawable of(Context context, int accent) {
        return new AccentDrawable(context, accent);
    }

    void setAccent(int accent) {
        body.setColor(accent);
        int r = Color.red(accent);
        int g = Color.green(accent);
        int b = Color.blue(accent);
        halo.setColor(Color.argb(26, r, g, b));
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        float cx = bounds.exactCenterX();
        float cy = bounds.exactCenterY();
        // Body radius is inset a little so the halo has room without being clipped.
        float radius = Math.min(bounds.width(), bounds.height()) / 2f - 3f * density;
        halo.setAlpha(Math.round(26 * (getAlpha() / 255f)));
        canvas.drawCircle(cx, cy, radius + 3f * density, halo);
        int saved = body.getAlpha();
        body.setAlpha(getAlpha());
        canvas.drawCircle(cx, cy, radius, body);
        body.setAlpha(saved);
    }

    @Override
    public void setAlpha(int alpha) {
        body.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        // Recolour is driven by setAccent, so an external filter would fight it.
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
