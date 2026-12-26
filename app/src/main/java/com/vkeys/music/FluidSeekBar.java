package com.vkeys.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.animation.DecelerateInterpolator;
import android.widget.SeekBar;

/**
 * 流光进度条：胶囊轨道 + accent→accent_2 渐变进度 + 会呼吸的光晕滑块。
 *
 * <p>继承 {@link SeekBar}，原有的 setMax / setProgress / OnSeekBarChangeListener 拖动逻辑
 * 完全保留（播放页只替换了 XML 标签名），只是把系统自带的细线轨道与圆点滑块换成自绘。</p>
 */
public class FluidSeekBar extends SeekBar {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int accent;
    private int accent2;
    private Shader progressShader;
    private float shaderLeft = Float.NaN;
    private float shaderRight = Float.NaN;
    private float shaderWidth = Float.NaN;
    private float press;      // 0..1 平滑按下系数
    private ValueAnimator pressAnim;

    public FluidSeekBar(Context context) {
        this(context, null);
    }

    public FluidSeekBar(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FluidSeekBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        // 关掉系统轨道与滑块：像素由 onDraw 接管，触摸 / 进度 / 无障碍沿用 SeekBar。
        setProgressDrawable(null);
        setThumb(null);
        setThumbOffset(0);
        setSplitTrack(false);
        setMinimumHeight(Math.round(dp(26)));
        accent = context.getColor(R.color.accent);
        accent2 = context.getColor(R.color.accent_2);
        trackPaint.setColor(0x33FFFFFF);
        ringPaint.setStyle(Paint.Style.STROKE);
    }

    /** 按封面主色重绘渐变与光晕；第二色取色相 +48° 的紫 / 玫红。 */
    public void setAccent(int color) {
        if (color == 0) return;
        this.accent = color;
        this.accent2 = shiftHue(color, 48f);
        shaderLeft = Float.NaN;
        invalidate();
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        animatePress(pressed ? 1f : 0f);
    }

    private void animatePress(float target) {
        if (pressAnim != null) pressAnim.cancel();
        pressAnim = ValueAnimator.ofFloat(press, target);
        pressAnim.setDuration(target > press ? 120L : 260L);
        pressAnim.setInterpolator(new DecelerateInterpolator());
        pressAnim.addUpdateListener(a -> {
            press = (float) a.getAnimatedValue();
            invalidate();
        });
        pressAnim.start();
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) return;

        final float density = getResources().getDisplayMetrics().density;
        final float cy = h / 2f;
        final float trackH = 4.5f * density;
        final float thumbBase = 6.5f * density;
        final float thumbR = thumbBase * (1f + 0.30f * press);
        final float padL = getPaddingLeft() + thumbBase + 4f * density;
        final float padR = w - getPaddingRight() - thumbBase - 4f * density;
        final float trackLeft = padL;
        final float trackRight = Math.max(trackLeft + 1f, padR);

        final int max = Math.max(1, getMax());
        final float ratio = Math.max(0f, Math.min(1f, getProgress() / (float) max));
        final float px = trackLeft + (trackRight - trackLeft) * ratio;

        // 1) 轨道
        rect.set(trackLeft, cy - trackH / 2f, trackRight, cy + trackH / 2f);
        canvas.drawRoundRect(rect, trackH, trackH, trackPaint);

        // 2) 渐变进度（shader 只在宽度变化时重建）
        if (progressShader == null || shaderLeft != trackLeft || shaderRight != trackRight
                || shaderWidth != w) {
            progressShader = new LinearGradient(trackLeft, 0, trackRight, 0,
                    new int[]{accent, accent2}, null, Shader.TileMode.CLAMP);
            shaderLeft = trackLeft;
            shaderRight = trackRight;
            shaderWidth = w;
        }
        progressPaint.setShader(progressShader);
        if (px > trackLeft + 0.5f) {
            rect.set(trackLeft, cy - trackH / 2f, px, cy + trackH / 2f);
            canvas.drawRoundRect(rect, trackH, trackH, progressPaint);
        }
        progressPaint.setShader(null);

        // 3) 光晕：常态一圈很淡的光，按下时散开成柔光球
        final float glowR = thumbBase * (2.0f + 1.8f * press);
        glowPaint.setColor(withAlpha(accent, Math.round(40 + 64 * press)));
        canvas.drawCircle(px, cy, glowR, glowPaint);

        // 4) 滑块：主色外环 + 白色实心核
        ringPaint.setStrokeWidth(2.2f * density);
        ringPaint.setColor(withAlpha(accent, 240));
        canvas.drawCircle(px, cy, thumbR, ringPaint);
        thumbPaint.setColor(Color.WHITE);
        canvas.drawCircle(px, cy, thumbR - 1.05f * density, thumbPaint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private static int shiftHue(int color, float delta) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + delta) % 360f;
        hsv[1] = Math.min(1f, Math.max(0.55f, hsv[1]));
        hsv[2] = Math.max(0.85f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pressAnim != null) {
            pressAnim.cancel();
            pressAnim = null;
        }
        super.onDetachedFromWindow();
    }
}
