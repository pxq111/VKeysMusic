package com.vkeys.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * The lyric text surface drawn inside the desktop overlay window.
 *
 * <p>Reference: QQ Music's floating lyrics - one bright active line with a per-character karaoke
 * wipe, a dimmed next line underneath, a thin progress rail with a dot at the current word, and a
 * small control cluster that fades away while the finger is down.</p>
 *
 * <p>Everything is drawn on a transparent window: no card, no scrim. Readability comes from a dark
 * outline and a soft shadow, so arbitrary wallpapers stay legible.</p>
 */
final class OverlayLyricsView extends View {

    private static final int PAD_H_DP = 14;
    private static final int ACTIVE_SP_DEFAULT = 19;
    private static final int NEXT_SP_DEFAULT = 12;

    private final Paint activeFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nextFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nextStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint railPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lockPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clipboard = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float density;
    private final int touchSlop;

    private String currentText = "";
    private String nextText = "";
    /** 0..1 progress inside the active line, driving the karaoke wipe. */
    private float lineProgress;
    /** Karaoke mode draws the sung part in a different colour; off draws one solid colour. */
    private boolean karaoke = true;
    /** Draw the following line under the active one. */
    private boolean showNext = true;
    /** Draw the thin progress rail. */
    private boolean showRail = true;
    /** Fade the lock / drag handles while the finger is down. */
    private boolean fadeControls = true;
    private boolean locked;
    private boolean pressed;

    private float activeSizeSp = ACTIVE_SP_DEFAULT;
    private float nextSizeSp = NEXT_SP_DEFAULT;

    /** Drag bookkeeping, handed to the hosting window so it can move itself. */
    interface DragListener {
        /** Absolute delta from where the press started. */
        void onDrag(float dx, float dy);

        void onDragEnd();

        /** A tap that was not a drag. */
        void onTap();
    }

    private DragListener dragListener;
    private float downX;
    private float downY;
    private boolean dragging;

    OverlayLyricsView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClickable(true);
        setFocusable(false);
        setBackgroundColor(Color.TRANSPARENT);

        activeStroke.setStyle(Paint.Style.STROKE);
        activeStroke.setStrokeJoin(Paint.Join.ROUND);
        activeStroke.setTextAlign(Paint.Align.CENTER);
        activeStroke.setColor(0xC8000000);
        activeFill.setTextAlign(Paint.Align.CENTER);
        activeFill.setColor(0xFFFFFFFF);
        activeFill.setShadowLayer(dp(5), 0, dp(1.5f), 0xD9000000);

        nextStroke.setStyle(Paint.Style.STROKE);
        nextStroke.setStrokeJoin(Paint.Join.ROUND);
        nextStroke.setTextAlign(Paint.Align.CENTER);
        nextStroke.setColor(0xB3000000);
        nextFill.setTextAlign(Paint.Align.CENTER);
        nextFill.setColor(0xB3FFFFFF);
        nextFill.setShadowLayer(dp(4), 0, dp(1), 0xCC000000);

        railPaint.setStyle(Paint.Style.STROKE);
        railPaint.setStrokeCap(Paint.Cap.ROUND);
        dotPaint.setStyle(Paint.Style.FILL);
        lockPaint.setStyle(Paint.Style.STROKE);
        lockPaint.setStrokeCap(Paint.Cap.ROUND);
        badgePaint.setStyle(Paint.Style.FILL);
        clipboard.setStyle(Paint.Style.FILL);

        applySizes();
    }

    void setDragListener(DragListener listener) {
        dragListener = listener;
    }

    void setLocked(boolean value) {
        if (locked == value) return;
        locked = value;
        invalidate();
    }

    void setKaraoke(boolean value) {
        if (karaoke == value) return;
        karaoke = value;
        invalidate();
    }

    /** Whether the following line is drawn under the active one. */
    void setShowNext(boolean value) {
        if (showNext == value) return;
        showNext = value;
        invalidate();
    }

    /** Whether the thin progress rail is drawn. */
    void setShowRail(boolean value) {
        if (showRail == value) return;
        showRail = value;
        invalidate();
    }

    /** Whether holding the lyric fades the lock / drag handles out of the way. */
    void setFadeControls(boolean value) {
        if (fadeControls == value) return;
        fadeControls = value;
        invalidate();
    }

    /** Active/next font sizes in sp, driven by the appearance settings. */
    void setFontSizes(float activeSp, float nextSp) {
        activeSizeSp = Math.max(12f, Math.min(30f, activeSp));
        nextSizeSp = Math.max(9f, Math.min(22f, nextSp));
        applySizes();
        invalidate();
    }

    private void applySizes() {
        Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        activeFill.setTypeface(bold);
        activeStroke.setTypeface(bold);
        activeFill.setTextSize(sp(activeSizeSp));
        activeStroke.setTextSize(sp(activeSizeSp));
        activeStroke.setStrokeWidth(dp(activeSizeSp * 0.19f));

        Typeface normal = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
        nextFill.setTypeface(normal);
        nextStroke.setTypeface(normal);
        nextFill.setTextSize(sp(nextSizeSp));
        nextStroke.setTextSize(sp(nextSizeSp));
        nextStroke.setStrokeWidth(dp(nextSizeSp * 0.21f));
    }

    void setLyrics(String current, String next) {
        String c = current == null ? "" : current.trim();
        String n = next == null ? "" : next.trim();
        if (c.equals(currentText) && n.equals(nextText)) return;
        currentText = c;
        nextText = n;
        invalidate();
    }

    /** Progress inside the current line; only the wipe colour changes, so no relayout. */
    void setLineProgress(float progress) {
        float clamped = Math.max(0f, Math.min(1f, progress));
        if (Math.abs(clamped - lineProgress) < 0.004f) return;
        lineProgress = clamped;
        invalidate();
    }

    /**
     * Paints the whole lyric surface into {@code canvas}, pretending to be {@code w x h}.
     *
     * <p>The hosting window owns layout (it is positioned and sized by the window manager), so the
     * surface is told its size for each frame instead of going through measure/layout. Keep
     * {@link #renderWidth}/{@link #renderHeight} in sync with what {@link #onDraw} reads.</p>
     */
    void draw(Canvas canvas, int w, int h) {
        if (w <= 0 || h <= 0) return;
        renderWidth = w;
        renderHeight = h;
        onDraw(canvas);
    }

    /** Size handed in by the host for this frame; the surface is never laid out itself. */
    private int renderWidth;
    private int renderHeight;

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final int w = renderWidth > 0 ? renderWidth : getWidth();
        final int h = renderHeight > 0 ? renderHeight : getHeight();
        if (w <= 0 || h <= 0) return;

        final float padH = dp(PAD_H_DP);
        final float maxWidth = w - padH * 2;
        final float cx = w / 2f;

        boolean hasNext = showNext && nextText.length() > 0;
        float activeCy = hasNext ? h * 0.38f : h * 0.50f;
        float nextCy = h * 0.78f;

        drawActiveLine(canvas, cx, activeCy, maxWidth);
        if (hasNext) drawNextLine(canvas, cx, nextCy, maxWidth);
        if (showRail) drawProgressRail(canvas, cx, activeCy, maxWidth);
        drawControls(canvas, w, h);
    }

    /**
     * The active line, with a karaoke wipe: the sung part is painted white and the rest dim, the
     * split falling exactly at {@code lineProgress}. Two draws with a clip are what keeps the
     * outline crisp at the seam.
     */
    private void drawActiveLine(Canvas canvas, float cx, float activeCy, float maxWidth) {
        if (currentText.isEmpty()) {
            activeFill.setColor(0xCCFFFFFF);
            canvas.drawText("桌面歌词 · 等待播放", cx, centerBaseline(activeFill, activeCy), activeFill);
            return;
        }
        String shown = ellipsize(currentText, activeFill, maxWidth, activeStroke, activeCy);
        Paint.FontMetrics fm = activeFill.getFontMetrics();
        float baseline = activeCy - (fm.ascent + fm.descent) / 2f;

        // Outline first, so every glyph keeps its edge regardless of the wipe.
        canvas.drawText(shown, cx, baseline, activeStroke);

        if (!karaoke || lineProgress >= 0.999f) {
            activeFill.setColor(0xFFFFFFFF);
            canvas.drawText(shown, cx, baseline, activeFill);
            return;
        }

        float textWidth = activeFill.measureText(shown);
        float left = cx - textWidth / 2f;
        float right = left + textWidth * lineProgress;

        // Unsung remainder: a muted grey that still reads against a busy wallpaper.
        canvas.save();
        canvas.clipRect(right, 0f, left + textWidth + dp(4), getHeight());
        activeFill.setColor(0x99FFFFFF);
        canvas.drawText(shown, cx, baseline, activeFill);
        canvas.restore();

        // Sung part: bright with a faint accent glow.
        canvas.save();
        canvas.clipRect(left - dp(4), 0f, right, getHeight());
        activeFill.setColor(0xFFFFFFFF);
        canvas.drawText(shown, cx, baseline, activeFill);
        canvas.restore();
    }

    private void drawNextLine(Canvas canvas, float cx, float nextCy, float maxWidth) {
        String shown = ellipsize(nextText, nextFill, maxWidth * 0.86f, nextStroke, nextCy);
        Paint.FontMetrics fm = nextFill.getFontMetrics();
        float baseline = nextCy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(shown, cx, baseline, nextStroke);
        canvas.drawText(shown, cx, baseline, nextFill);
    }

    /**
     * A hairline rail with a dot travelling across it: QQ's faint cue for where inside the line the
     * playback is. Kept very low contrast so it never competes with the words.
     */
    private void drawProgressRail(Canvas canvas, float cx, float activeCy, float maxWidth) {
        Paint.FontMetrics fm = activeFill.getFontMetrics();
        float y = activeCy + (fm.descent - fm.ascent) / 2f + dp(9);
        if (y > getHeight() - dp(6)) return;
        float half = maxWidth * 0.26f;
        railPaint.setStrokeWidth(dp(1.2f));
        railPaint.setColor(0x33FFFFFF);
        canvas.drawLine(cx - half, y, cx + half, y, railPaint);
        railPaint.setColor(0x66FFFFFF);
        canvas.drawLine(cx - half, y, cx - half + half * 2f * lineProgress, y, railPaint);
        dotPaint.setColor(0xCCFFFFFF);
        canvas.drawCircle(cx - half + half * 2f * lineProgress, y, dp(2.2f), dotPaint);
    }

    /** Lock badge (bottom right) plus a small drag handle (bottom left). */
    private void drawControls(Canvas canvas, int w, int h) {
        final float alpha = (fadeControls && pressed) ? 0.35f : 1f;

        float lockCx = w - dp(15);
        float lockCy = h - dp(15);
        badgePaint.setColor(locked ? ThemeColors.accent(getContext()) : 0x33000000);
        badgePaint.setAlpha(Math.round(locked ? 255 : (0x33 * alpha)));
        canvas.drawCircle(lockCx, lockCy, dp(11), badgePaint);

        lockPaint.setStrokeWidth(dp(1.7f));
        lockPaint.setColor(locked ? Color.WHITE : 0xD9FFFFFF);
        lockPaint.setAlpha(Math.round(lockPaint.getAlpha() * alpha));
        RectF body = new RectF(lockCx - dp(4.5f), lockCy - dp(1.5f),
                lockCx + dp(4.5f), lockCy + dp(5.5f));
        canvas.drawRoundRect(body, dp(1.5f), dp(1.5f), lockPaint);
        RectF shackle = new RectF(lockCx - dp(3f), lockCy - dp(6f),
                lockCx + dp(3f), lockCy + dp(1f));
        canvas.drawArc(shackle, 180f, 180f, false, lockPaint);

        // Drag handle: three short lines, like a grip.
        float gx = dp(10);
        float gy = h - dp(15);
        clipboard.setColor(0xD9FFFFFF);
        clipboard.setAlpha(Math.round(clipboard.getAlpha() * alpha));
        for (int i = -1; i <= 1; i++) {
            float y = gy + i * dp(3.4f);
            float half = i == 0 ? dp(5.5f) : dp(3.5f);
            canvas.drawRoundRect(new RectF(gx - half, y - dp(0.9f),
                    gx + half, y + dp(0.9f)), dp(1), dp(1), clipboard);
        }
    }

    private float centerBaseline(Paint paint, float centerY) {
        Paint.FontMetrics fm = paint.getFontMetrics();
        return centerY - (fm.ascent + fm.descent) / 2f;
    }

    /**
     * Truncates with an ellipsis, walking down from the full string so the widest fitting prefix
     * wins. {@code TextUtils.ellipsize} needs the stroke paint tried as well, but the fill is what
     * actually bounds the visible text, so measuring here keeps the two draws aligned.
     */
    private String ellipsize(String text, Paint fill, float maxWidth, Paint stroke, float cy) {
        if (fill.measureText(text) <= maxWidth) return text;
        String ellipsisText = "…";
        int lo = 0;
        int hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            String candidate = text.substring(0, mid) + ellipsisText;
            if (fill.measureText(candidate) <= maxWidth) lo = mid;
            else hi = mid - 1;
        }
        return text.substring(0, lo) + ellipsisText;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (locked) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                dragging = false;
                pressed = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                    dragging = true;
                    pressed = false;
                }
                if (dragging && dragListener != null) dragListener.onDrag(dx, dy);
                return true;
            }
            case MotionEvent.ACTION_UP:
                pressed = false;
                invalidate();
                if (dragging) {
                    dragging = false;
                    if (dragListener != null) dragListener.onDragEnd();
                } else if (dragListener != null) {
                    dragListener.onTap();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = false;
                dragging = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }
}
