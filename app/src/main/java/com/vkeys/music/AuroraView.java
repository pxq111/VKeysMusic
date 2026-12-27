package com.vkeys.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * VKeys Flow 的流动极光背景：墨色底上四团缓慢游走的冷调柔光。
 *
 * <p>配色是有意的冷调虹彩：主光斑跟随主题强调色（或播放页的封面主色），另外三团固定为
 * 星河紫 / 薄荷青 / 樱粉，只做点缀，不抢内容。每个光斑预渲染成 72px 软边贴图，每帧只做
 * 缩放与叠加，30fps 节流；首页铺底，播放页以 overlay 模式压在模糊封面上只加光。</p>
 */
public class AuroraView extends View {

    private static final int SPRITE = 72;
    /** 30fps 上限：极光移动很慢，没必要跟屏幕 120Hz 刷。 */
    private static final long FRAME_INTERVAL_MS = 32L;
    private static final long CYCLE_MS = 36000L;

    /** 固定的冷调点缀色：星河紫 / 薄荷青 / 樱粉。 */
    private static final int COMPANION_VIOLET = 0xFF7C5CFF;
    private static final int COMPANION_AQUA = 0xFF2ED3B7;
    private static final int COMPANION_PINK = 0xFFFF6FA5;

    private final Paint basePaint = new Paint();
    private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint veilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final Rect spriteRect = new Rect(0, 0, SPRITE, SPRITE);
    private final Bitmap[] sprites = new Bitmap[4];
    private final float[] dx = new float[4];
    private final float[] dy = new float[4];
    private final float[] dr = new float[4];

    private int baseColor = 0xFF070910;
    private int accent = 0xFF5AA7FF;
    private boolean overlay;
    private float alphaScale = 1f;
    private float speed = 1f;
    private boolean night;
    private float phase;
    private long lastFrameAt;
    private ValueAnimator animator;

    public AuroraView(Context context) {
        this(context, null);
    }

    public AuroraView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AuroraView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.AuroraView);
            overlay = a.getBoolean(R.styleable.AuroraView_auroraOverlay, false);
            alphaScale = clamp(a.getFloat(R.styleable.AuroraView_auroraAlpha, 1f), 0f, 1f);
            speed = clamp(a.getFloat(R.styleable.AuroraView_auroraSpeed, 1f), 0.1f, 4f);
            a.recycle();
        }
        baseColor = context.getColor(R.color.bg);
        night = luma(baseColor) < 128;
        setAccent(ThemeColors.accent(context));
    }

    /** 重新着色：主光斑用传入的主色，其余三团保持冷调虹彩点缀。 */
    public void setAccent(int color) {
        if (color == 0 || ((color >>> 24) & 0xFF) < 0x40) color = 0xFF5AA7FF;
        this.accent = color;
        int[] colors = {color, COMPANION_VIOLET, COMPANION_AQUA, COMPANION_PINK};
        // 夜间玻璃需要一点光才通透；日间极光要更淡，避免脏。
        int[] alphas = night
                ? (overlay ? new int[]{54, 42, 34, 24} : new int[]{62, 48, 40, 28})
                : (overlay ? new int[]{44, 34, 28, 18} : new int[]{50, 38, 32, 20});
        for (int i = 0; i < 4; i++) {
            if (sprites[i] != null) sprites[i].recycle();
            sprites[i] = makeSprite(colors[i], Math.min(255, Math.round(alphas[i] * alphaScale)));
        }
        invalidate();
    }

    private Bitmap makeSprite(int color, int alpha) {
        Bitmap bmp = Bitmap.createBitmap(SPRITE, SPRITE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = SPRITE / 2f;
        int core = withAlpha(color, alpha);
        int mid = withAlpha(color, Math.round(alpha * 0.40f));
        int edge = withAlpha(color, 0);
        p.setShader(new RadialGradient(r, r, r, new int[]{core, mid, edge},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(r, r, r, p);
        return bmp;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (!overlay) {
            basePaint.setColor(baseColor);
            basePaint.setAlpha(Math.round(255 * alphaScale));
            canvas.drawRect(0, 0, w, h, basePaint);
        }

        final float a = (float) (phase * Math.PI * 2.0);
        final float unit = Math.min(w, h);
        // 左上主色、右上紫、左下青、右下粉；彼此错相缓慢游走，幅度克制。
        setBlob(0, w * (0.12f + 0.08f * (float) Math.sin(a)), h * (0.08f + 0.04f * (float) Math.cos(a * 1.3)),
                unit * (0.68f + 0.04f * (float) Math.sin(a * 0.7)));
        setBlob(1, w * (0.92f + 0.08f * (float) Math.cos(a * 0.9 + 1.1)), h * (0.14f + 0.06f * (float) Math.sin(a * 0.8 + 0.4)),
                unit * (0.58f + 0.04f * (float) Math.cos(a * 0.6)));
        setBlob(2, w * (0.18f + 0.10f * (float) Math.sin(a * 0.7 + 2.1)), h * (0.82f + 0.06f * (float) Math.cos(a * 0.9 + 1.2)),
                unit * (0.62f + 0.05f * (float) Math.sin(a * 0.5 + 1.0)));
        setBlob(3, w * (0.94f + 0.06f * (float) Math.sin(a * 1.1 + 0.6)), h * (0.78f + 0.06f * (float) Math.cos(a * 0.8 + 2.0)),
                unit * (0.48f + 0.04f * (float) Math.cos(a * 0.7 + 0.8)));

        for (int i = 0; i < 4; i++) {
            if (sprites[i] == null) continue;
            dst.set(dx[i] - dr[i], dy[i] - dr[i], dx[i] + dr[i], dy[i] + dr[i]);
            canvas.drawBitmap(sprites[i], spriteRect, dst, blobPaint);
        }

        if (!overlay) {
            // 底部压一层底色：越往下越沉，托住卡片与文字。
            int clear = baseColor & 0x00FFFFFF;
            veilPaint.setShader(new LinearGradient(0, h * 0.45f, 0, h,
                    new int[]{withAlpha(clear, 0), withAlpha(baseColor, night ? 168 : 120)},
                    null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, h * 0.45f, w, h, veilPaint);
            veilPaint.setShader(null);
        }
    }

    private void setBlob(int i, float cx, float cy, float radius) {
        dx[i] = cx;
        dy[i] = cy;
        dr[i] = radius;
    }

    private void startAurora() {
        if (animator != null && animator.isRunning()) return;
        if (!isAttachedToWindow() || getVisibility() != VISIBLE) return;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(Math.max(8000L, Math.round(CYCLE_MS / speed)));
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(animation -> {
            long now = SystemClock.uptimeMillis();
            if (now - lastFrameAt < FRAME_INTERVAL_MS) return;
            lastFrameAt = now;
            phase = (float) animation.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void stopAurora() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startAurora();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAurora();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncAuroraAnimation();
    }

    private void syncAuroraAnimation() {
        if (getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE) startAurora();
        else stopAurora();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncAuroraAnimation();
    }

    private static int withAlpha(int color, int alpha) {
        return (clampInt(alpha, 0, 255) << 24) | (color & 0x00FFFFFF);
    }

    private static int luma(int color) {
        return Math.round(0.2126f * Color.red(color) + 0.7152f * Color.green(color)
                + 0.0722f * Color.blue(color));
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
