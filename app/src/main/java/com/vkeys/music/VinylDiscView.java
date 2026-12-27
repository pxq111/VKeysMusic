package com.vkeys.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * A vinyl record with a tonearm, drawn on the canvas.
 *
 * <p>Visual reference: QQ Music's player page - a near-black record with concentric grooves, a
 * circular album-art label in the middle, a soft specular sheen that turns with the disc, and a
 * metal tonearm pivoting in from the upper right. Written in plain Java/Canvas so it drops into the
 * existing View-based layouts; no Compose, no image assets.</p>
 *
 * <p>The grooves and sheen are painted with {@link RadialGradient} built from a single 2-stop
 * constructor call, because the multi-stop overload resolves ambiguously between {@code int[]} and
 * {@code long[]} on some compileSdk levels and fails to compile.</p>
 */
final class VinylDiscView extends View {

    private final Paint recordPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint groovePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint artPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armDarkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armLightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spindlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();
    private final RectF tmpRect = new RectF();
    private final Path clipPath = new Path();

    private Bitmap bitmap;
    private float rotation;
    private float armDrop;          // 0 = parked off the disc, 1 = needle down
    private ValueAnimator spin;
    private ValueAnimator armAnim;
    private boolean playing;
    /** 主色：唱片外圈光晕、标签环、唱臂轴心跟着它染色（默认取主题强调色）。 */
    private int accent;

    public VinylDiscView(Context context) {
        super(context);
        init();
    }

    public VinylDiscView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public VinylDiscView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init();
    }

    private void init() {
        setClickable(true);
        groovePaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStyle(Paint.Style.STROKE);
        armPaint.setStyle(Paint.Style.STROKE);
        armPaint.setStrokeCap(Paint.Cap.ROUND);
        armDarkPaint.setStyle(Paint.Style.STROKE);
        armDarkPaint.setStrokeCap(Paint.Cap.ROUND);
        armLightPaint.setStyle(Paint.Style.STROKE);
        armLightPaint.setStrokeCap(Paint.Cap.ROUND);
        spindlePaint.setStyle(Paint.Style.FILL);
        accent = ThemeColors.accent(getContext());
    }

    /** 主色：给唱片外圈光晕、标签环与唱臂轴心染色。 */
    void setAccent(int color) {
        if (color == 0 || color == accent) return;
        accent = color;
        invalidate();
    }

    /** New artwork for the centre label. */
    void setBitmap(Bitmap next) {
        if (next == bitmap) return;
        bitmap = next;
        invalidate();
    }

    /** Starts/stops the rotation and drops/lifts the tonearm. */
    void setPlaying(boolean nowPlaying) {
        if (playing == nowPlaying) return;
        playing = nowPlaying;
        if (playing) startSpin(); else stopSpin();
        animateArm(playing ? 1f : 0f);
    }

    /**
     * Disables the spin while keeping the tonearm behaviour, for the 外观 toggle that lets the
     * record sit still. A paused turntable still shows the arm down, so the arm is untouched.
     */
    void setSpinEnabled(boolean enabled) {
        spinEnabled = enabled;
        if (!enabled) stopSpin();
        else if (playing) startSpin();
    }

    private boolean spinEnabled = true;

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncSpinVisibility();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncSpinVisibility();
    }

    private void syncSpinVisibility() {
        boolean windowVisible = getVisibility() == VISIBLE && getWindowVisibility() == VISIBLE;
        if (!windowVisible) stopSpin();
        else if (playing && spinEnabled) startSpin();
    }

    private void startSpin() {
        if (!spinEnabled || getWindowVisibility() != VISIBLE || getVisibility() != VISIBLE) return;
        if (spin != null && spin.isRunning()) return;
        spin = ValueAnimator.ofFloat(0f, 360f);
        spin.setDuration(6000L);
        spin.setInterpolator(new LinearInterpolator());
        spin.setRepeatCount(ValueAnimator.INFINITE);
        spin.addUpdateListener(a -> {
            rotation = (float) a.getAnimatedValue();
            invalidate();
        });
        spin.start();
    }

    private void stopSpin() {
        if (spin != null) {
            spin.cancel();
            spin = null;
        }
    }

    private void animateArm(float target) {
        if (armAnim != null) armAnim.cancel();
        armAnim = ValueAnimator.ofFloat(armDrop, target);
        armAnim.setDuration(480L);
        armAnim.addUpdateListener(a -> {
            armDrop = (float) a.getAnimatedValue();
            invalidate();
        });
        armAnim.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) return;

        final float cx = w / 2f;
        final float cy = h / 2f;
        // The pivot housing sits at 1.06r up-right and its own radius is 0.115r, so the disc must
        // stay inside 1 / (1.06 + 0.115) ~= 0.85 of the half-width to keep the deck on screen.
        final float r = Math.min(w, h) / 2f * 0.82f;
        if (r <= 0) return;

        drawHalo(canvas, cx, cy, r);
        drawRecord(canvas, cx, cy, r);
        drawArtwork(canvas, cx, cy, r);
        drawSpindle(canvas, cx, cy, r);
        drawTonearm(canvas, cx, cy, r);
    }

    /** 唱片外圈的柔光：主色向外散开，让黑胶像悬浮在光里。 */
    private void drawHalo(Canvas canvas, float cx, float cy, float r) {
        recordPaint.setShader(new RadialGradient(cx, cy, r * 1.22f,
                new int[]{withAlpha(accent, 0), withAlpha(accent, 52), withAlpha(accent, 0)},
                new float[]{0.70f, 0.84f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r * 1.22f, recordPaint);
        recordPaint.setShader(null);
    }

    /** The black disc: radial body, fine grooves, rotating specular sheen. */
    private void drawRecord(Canvas canvas, float cx, float cy, float r) {
        recordPaint.setShader(new RadialGradient(cx, cy, r,
                0xFF20242F, 0xFF07080D, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, recordPaint);
        recordPaint.setShader(null);

        // Grooves. Two passes: a dense quiet set and a sparse brighter set, so the surface reads as
        // machined vinyl rather than a flat black circle.
        int grooves = 42;
        for (int i = 1; i <= grooves; i++) {
            float gr = r * (0.30f + 0.685f * i / grooves);
            boolean accent = (i % 6 == 0);
            groovePaint.setStrokeWidth(dp(accent ? 0.9f : 0.55f));
            groovePaint.setColor(accent ? 0x1FFFFFFF : 0x0CFFFFFF);
            canvas.drawCircle(cx, cy, gr, groovePaint);
        }

        // Rotating sheen: a bright arc plus its opposite, both turning with the disc. This is what
        // makes the spin visible even on a nearly black record.
        canvas.save();
        canvas.rotate(rotation, cx, cy);
        tmpRect.set(cx - r, cy - r, cx + r, cy + r);
        sheenPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setColor(0x1FFFFFFF);
        canvas.drawArc(tmpRect, -52f, 34f, true, sheenPaint);
        sheenPaint.setColor(0x0FFFFFFF);
        canvas.drawArc(tmpRect, 128f, 26f, true, sheenPaint);
        sheenPaint.setColor(withAlpha(accent, 38));
        canvas.drawArc(tmpRect, 36f, 30f, true, sheenPaint);
        canvas.restore();

        // Outer rim: 主色细环 + 白色高光，让唱片从背景里浮起来。
        ringPaint.setStrokeWidth(dp(1.6f));
        ringPaint.setColor(withAlpha(accent, 105));
        canvas.drawCircle(cx, cy, r - dp(0.8f), ringPaint);
        ringPaint.setStrokeWidth(dp(0.8f));
        ringPaint.setColor(0x59FFFFFF);
        canvas.drawCircle(cx, cy, r - dp(0.8f), ringPaint);
    }

    /** Circular album art in the middle, rotating with the disc. */
    private void drawArtwork(Canvas canvas, float cx, float cy, float r) {
        // 0.38 keeps the printed label well inside the groove band, so the needle at 0.81r never
        // lands on top of the artwork (the previous 0.46 did).
        final float artR = r * 0.40f;
        canvas.save();
        canvas.rotate(rotation, cx, cy);
        clipPath.reset();
        clipPath.addCircle(cx, cy, artR, Path.Direction.CW);
        canvas.clipPath(clipPath);

        if (bitmap != null && bitmap.getWidth() > 0 && bitmap.getHeight() > 0) {
            BitmapShader shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP,
                    Shader.TileMode.CLAMP);
            float scale = Math.max(2f * artR / bitmap.getWidth(),
                    2f * artR / bitmap.getHeight());
            shaderMatrix.reset();
            shaderMatrix.setScale(scale, scale);
            shaderMatrix.postTranslate(cx - bitmap.getWidth() * scale / 2f,
                    cy - bitmap.getHeight() * scale / 2f);
            shader.setLocalMatrix(shaderMatrix);
            artPaint.setShader(shader);
            canvas.drawCircle(cx, cy, artR, artPaint);
            artPaint.setShader(null);
        } else {
            artPaint.setColor(0xFF1C1C20);
            canvas.drawCircle(cx, cy, artR, artPaint);
        }
        canvas.restore();

        // 标签外圈：主色光环 + 细白高光，像被玻璃包住的宝石。
        ringPaint.setStrokeWidth(dp(2.2f));
        ringPaint.setColor(withAlpha(accent, 190));
        canvas.drawCircle(cx, cy, artR + dp(1.3f), ringPaint);
        ringPaint.setStrokeWidth(dp(1f));
        ringPaint.setColor(0x73FFFFFF);
        canvas.drawCircle(cx, cy, artR + dp(3.6f), ringPaint);
    }

    private void drawSpindle(Canvas canvas, float cx, float cy, float r) {
        spindlePaint.setColor(0xFF101014);
        canvas.drawCircle(cx, cy, r * 0.055f, spindlePaint);
        spindlePaint.setColor(0xFFD9DBE0);
        canvas.drawCircle(cx, cy, r * 0.030f, spindlePaint);
        spindlePaint.setColor(accent);
        canvas.drawCircle(cx, cy, r * 0.014f, spindlePaint);
    }

    /**
     * The tonearm: a pivot housing at the upper right, a straight arm, and a head that lands on
     * the outer groove.
     *
     * <p>Geometry is expressed relative to the disc radius so it stays correct at any size. The
     * pivot sits just outside the rim (0.78r up-right); the arm is 1.05r long and, when dropped,
     * points down-left so the needle lands at roughly 0.80r from the centre - on the record
     * surface, which is what the reference does. The earlier version put the pivot at 0.92r with a
     * 1.34r arm, which threw the needle off the view entirely.</p>
     */
    private void drawTonearm(Canvas canvas, float cx, float cy, float r) {
        // Pivot sits OUTSIDE the rim at the upper right, like a real turntable deck. Putting it
        // inside (the previous 0.72r) made the arm appear to grow out of the record.
        final float pivotX = cx + r * 1.06f;
        final float pivotY = cy - r * 1.06f;
        // Long enough to reach across to the outer groove when dropped.
        final float armLen = r * 1.44f;
        // Angles in degrees clockwise from +x (y grows downward). With the pivot at 1.50r from the
        // centre, 102 degrees lands the needle at 0.84r - the outer groove. A larger angle swings
        // it toward the label (110 -> 0.64r), which is the parked look: arm lifted, tip clear.
        final double dropped = Math.toRadians(102f);
        final double parked = Math.toRadians(88f);
        final double angle = parked + (dropped - parked) * armDrop;
        final float tipX = pivotX + (float) Math.cos(angle) * armLen;
        final float tipY = pivotY + (float) Math.sin(angle) * armLen;

        // Pivot housing
        canvas.drawCircle(pivotX, pivotY, r * 0.115f, spindlePaint);
        spindlePaint.setColor(0xFF141826);
        canvas.drawCircle(pivotX, pivotY, r * 0.115f, spindlePaint);
        spindlePaint.setColor(0xFF272D45);
        canvas.drawCircle(pivotX, pivotY, r * 0.085f, spindlePaint);
        spindlePaint.setColor(accent);
        canvas.drawCircle(pivotX, pivotY, r * 0.042f, spindlePaint);

        // Arm: a dark underlay for depth, a light body, and a thin highlight on top.
        float w = r * 0.040f;
        armDarkPaint.setStrokeWidth(w * 1.9f);
        armDarkPaint.setColor(0x66000000);
        canvas.drawLine(pivotX + dp(1.5f), pivotY + dp(2f), tipX + dp(1.5f), tipY + dp(2f),
                armDarkPaint);

        armPaint.setStrokeWidth(w);
        armPaint.setColor(0xFFC3C9DA);
        canvas.drawLine(pivotX, pivotY, tipX, tipY, armPaint);

        armLightPaint.setStrokeWidth(w * 0.34f);
        armLightPaint.setColor(0xFFEDEFF3);
        canvas.drawLine(pivotX, pivotY, tipX, tipY, armLightPaint);

        // Headshell: a small rounded block sitting at the tip.
        float headAngle = (float) Math.toDegrees(angle);
        canvas.save();
        canvas.rotate(headAngle, tipX, tipY);
        spindlePaint.setColor(0xFFC3C9DA);
        tmpRect.set(tipX - r * 0.075f, tipY - r * 0.048f,
                tipX + r * 0.075f, tipY + r * 0.048f);
        canvas.drawRoundRect(tmpRect, dp(3), dp(3), spindlePaint);
        spindlePaint.setColor(0xFF1A1E2C);
        tmpRect.set(tipX - r * 0.030f, tipY - r * 0.020f,
                tipX + r * 0.030f, tipY + r * 0.020f);
        canvas.drawRoundRect(tmpRect, dp(2), dp(2), spindlePaint);
        canvas.restore();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private static int withAlpha(int color, int alpha) {
        return ((Math.max(0, Math.min(255, alpha))) << 24) | (color & 0x00FFFFFF);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (playing) startSpin();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSpin();
        if (armAnim != null) armAnim.cancel();
        super.onDetachedFromWindow();
    }
}
