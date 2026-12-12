package com.vkeys.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * A vinyl record + tonearm, drawn entirely with the canvas API.
 *
 * <p>The visual reference is QQ Music's player page (a near-black record with concentric grooves,
 * a centred piece of album art and a metal tonearm resting on the rim). No external image assets
 * and no Compose dependency: it is a plain View so it drops into the existing Java layouts.</p>
 *
 * <p>Call {@link #setBitmap(Bitmap)} when a new cover is decoded and {@link #setPlaying(boolean)}
 * on every play/pause state change. The record rotates at a constant speed while playing; the arm
 * swings onto the record and back off with a short animation.</p>
 */
final class VinylDiscView extends View {

    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint groovePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint artPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint armShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spindlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Bitmap bitmap;
    private float rotation;
    private float armAngle;
    private ValueAnimator spin;
    private ValueAnimator armAnim;
    private boolean playing;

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
        setClickable(false);
        groovePaint.setStyle(Paint.Style.STROKE);
        armPaint.setStyle(Paint.Style.FILL);
        armPaint.setColor(0xFFC9CCD2);
        armShadowPaint.setStyle(Paint.Style.FILL);
        armShadowPaint.setColor(0x55000000);
        spindlePaint.setColor(0xFFD8D9DD);
    }

    /** New artwork; the disc keeps spinning from its current angle. */
    void setBitmap(Bitmap next) {
        if (next == bitmap) return;
        bitmap = next;
        invalidate();
    }

    /** Starts/stops the rotation and moves the tonearm on/off the record. */
    void setPlaying(boolean nowPlaying) {
        if (playing == nowPlaying) return;
        playing = nowPlaying;
        if (playing) {
            startSpin();
        } else {
            stopSpin();
        }
        animateArm(playing ? 1f : 0f);
    }

    private void startSpin() {
        if (spin != null && spin.isRunning()) return;
        spin = ValueAnimator.ofFloat(rotation, rotation + 360f);
        // One revolution every 4 seconds: slow enough to read the artwork, fast enough to feel alive.
        spin.setDuration(4000L);
        spin.setInterpolator(new LinearInterpolator());
        spin.setRepeatCount(ValueAnimator.INFINITE);
        spin.addUpdateListener(animation -> {
            rotation = (float) animation.getAnimatedValue();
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
        armAnim = ValueAnimator.ofFloat(armAngle, target);
        armAnim.setDuration(450L);
        armAnim.addUpdateListener(animation -> {
            armAngle = (float) animation.getAnimatedValue();
            invalidate();
        });
        armAnim.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float radius = Math.min(w, h) / 2f - dp(2);
        if (radius <= 0) return;

        drawDisc(canvas, cx, cy, radius);
        drawArt(canvas, cx, cy, radius);
        drawSpindle(canvas, cx, cy);
        drawTonearm(canvas, cx, cy, radius);
    }

    /** The black record: a dark body, fine concentric grooves and a rotating sheen. */
    private void drawDisc(Canvas canvas, float cx, float cy, float r) {
        // Body: stacked circles from dark rim to a slightly lighter centre. Built from plain
        // circles rather than a Gradient shader - those constructors differ (int[] vs long[])
        // across SDK levels and cause an ambiguous overload on some compileSdk versions.
        int steps = 20;
        for (int i = steps; i >= 1; i--) {
            float rr = r * i / steps;
            int shade = 0x0A + (int) (0x16 * (1f - i / (float) steps));
            discPaint.setColor(0xFF000000 | (shade << 16) | (shade << 8) | (shade + 2));
            canvas.drawCircle(cx, cy, rr, discPaint);
        }

        // Grooves: 28 thin rings. The subtle alpha keeps them from looking like a target.
        int grooves = 28;
        for (int i = 1; i <= grooves; i++) {
            float rr = r * (0.34f + 0.63f * i / grooves);
            groovePaint.setStrokeWidth(dp(0.6f));
            groovePaint.setColor((i % 4 == 0) ? 0x1AFFFFFF : 0x0DFFFFFF);
            canvas.drawCircle(cx, cy, rr, groovePaint);
        }

        // Rotating highlight: two soft fan slices that make the spin readable on a dark disc.
        canvas.save();
        canvas.rotate(rotation, cx, cy);
        RectF sheenRect = new RectF(cx - r, cy - r, cx + r, cy + r);
        sheenPaint.setColor(0x16FFFFFF);
        canvas.drawArc(sheenRect, -34, 26, true, sheenPaint);
        sheenPaint.setColor(0x0CFFFFFF);
        canvas.drawArc(sheenRect, 132, 22, true, sheenPaint);
        canvas.restore();
    }

    /** The album art in the centre, clipped to a circle and rotated with the record. */
    private void drawArt(Canvas canvas, float cx, float cy, float r) {
        float artR = r * 0.42f;
        canvas.save();
        canvas.rotate(rotation, cx, cy);
        Path circle = new Path();
        circle.addCircle(cx, cy, artR, Path.Direction.CW);
        canvas.clipPath(circle);
        if (bitmap != null && bitmap.getWidth() > 0) {
            BitmapShader shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP,
                    Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            float scale = Math.max(2f * artR / bitmap.getWidth(),
                    2f * artR / bitmap.getHeight());
            m.setScale(scale, scale);
            m.postTranslate(cx - bitmap.getWidth() * scale / 2f,
                    cy - bitmap.getHeight() * scale / 2f);
            shader.setLocalMatrix(m);
            artPaint.setShader(shader);
            canvas.drawCircle(cx, cy, artR, artPaint);
        } else {
            artPaint.setShader(null);
            artPaint.setColor(0xFF242428);
            canvas.drawCircle(cx, cy, artR, artPaint);
        }
        canvas.restore();

        // Thin golden ring around the art, like the reference.
        groovePaint.setStyle(Paint.Style.STROKE);
        groovePaint.setStrokeWidth(dp(1));
        groovePaint.setColor(0x55E8C9A0);
        canvas.drawCircle(cx, cy, artR, groovePaint);
        groovePaint.setStyle(Paint.Style.FILL);
    }

    private void drawSpindle(Canvas canvas, float cx, float cy) {
        canvas.drawCircle(cx, cy, dp(5), spindlePaint);
        canvas.drawCircle(cx, cy, dp(2), armPaint);
    }

    /**
     * The tonearm pivots from the upper-right. {@code armAngle} 0 = parked off the disc,
     * 1 = needle resting near the outer groove.
     */
    private void drawTonearm(Canvas canvas, float cx, float cy, float r) {
        float pivotX = cx + r * 0.86f;
        float pivotY = cy - r * 0.86f;
        float swing = (float) Math.toRadians(-18 + 30 * armAngle);
        float length = r * 1.15f;

        float needleX = pivotX + (float) Math.cos(swing + Math.PI) * length;
        float needleY = pivotY + (float) Math.sin(swing + Math.PI) * length;

        // Base
        canvas.drawCircle(pivotX, pivotY, dp(17), armShadowPaint);
        canvas.drawCircle(pivotX, pivotY, dp(13), spindlePaint);
        canvas.drawCircle(pivotX, pivotY, dp(7), armPaint);

        // Arm with a slight shadow, drawn as a thick rounded line.
        armPaint.setStrokeWidth(dp(7));
        armPaint.setStrokeCap(Paint.Cap.ROUND);
        armPaint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(pivotX, pivotY, needleX, needleY, armShadowPaint);
        canvas.drawLine(pivotX - dp(1), pivotY - dp(1), needleX - dp(1), needleY - dp(1),
                armPaint);
        armPaint.setStyle(Paint.Style.FILL);

        // Needle head
        canvas.drawCircle(needleX, needleY, dp(9), armPaint);
        canvas.drawCircle(needleX, needleY, dp(4), spindlePaint);
    }

    /** Converts dp to px using this view's density. */
    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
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
