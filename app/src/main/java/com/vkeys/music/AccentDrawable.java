package com.vkeys.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 主播放键的“流光光球”。
 *
 * <p>球体用主色做径向渐变（左上高光 → 主色 → 右下向邻近色相偏移的深色），外圈一圈很淡的
 * 主色光晕与细白玻璃边，左上一点镜面高光。{@link PlayerActivity} 每次换歌把封面取出的
 * 主色传进来。</p>
 */
final class AccentDrawable extends Drawable {
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private int accent;
    private int alpha = 255;

    private AccentDrawable(Context context, int accent) {
        density = context.getResources().getDisplayMetrics().density;
        body.setStyle(Paint.Style.FILL);
        halo.setStyle(Paint.Style.FILL);
        rim.setStyle(Paint.Style.STROKE);
        sheen.setStyle(Paint.Style.FILL);
        setAccent(accent);
    }

    static AccentDrawable of(Context context, int accent) {
        return new AccentDrawable(context, accent);
    }

    void setAccent(int accent) {
        this.accent = accent;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        final float cx = bounds.exactCenterX();
        final float cy = bounds.exactCenterY();
        final float a = alpha / 255f;
        final float radius = Math.min(bounds.width(), bounds.height()) / 2f - 5f * density;
        if (radius <= 0) return;

        // 1) 外层柔光：主色 26% → 0
        halo.setShader(new RadialGradient(cx, cy, radius + 5f * density,
                new int[]{withAlpha(accent, Math.round(66 * a)), withAlpha(accent, 0)},
                new float[]{0.74f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius + 5f * density, halo);
        halo.setShader(null);

        // 2) 球体：左上高光 → 主色 → 右下邻近色相深色（蓝→紫 / 橙→玫红）
        int light = mix(accent, Color.WHITE, 0.40f);
        int deep = mix(shiftHue(accent, 42f), Color.BLACK, 0.16f);
        body.setShader(new RadialGradient(cx - radius * 0.30f, cy - radius * 0.38f,
                radius * 1.75f,
                new int[]{withAlpha(light, Math.round(255 * a)),
                        withAlpha(accent, Math.round(255 * a)),
                        withAlpha(deep, Math.round(255 * a))},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius, body);
        body.setShader(null);

        // 3) 玻璃边
        rim.setStrokeWidth(1.2f * density);
        rim.setColor(Color.argb(Math.round(110 * a), 255, 255, 255));
        canvas.drawCircle(cx, cy, radius - 0.6f * density, rim);

        // 4) 左上镜面高光
        sheen.setColor(Color.argb(Math.round(64 * a), 255, 255, 255));
        canvas.drawCircle(cx - radius * 0.34f, cy - radius * 0.42f, radius * 0.19f, sheen);
    }

    @Override
    public void setAlpha(int alpha) {
        this.alpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return alpha;
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        // Recolour is driven by setAccent, so an external filter would fight it.
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private static int mix(int from, int to, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * k);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * k);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * k);
        return Color.rgb(r, g, b);
    }

    private static int shiftHue(int color, float delta) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + delta) % 360f;
        hsv[1] = Math.min(1f, Math.max(0.45f, hsv[1]));
        hsv[2] = Math.min(1f, Math.max(0.70f, hsv[2]));
        return Color.HSVToColor(hsv);
    }
}
