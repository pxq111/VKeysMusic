package com.vkeys.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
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
    /** 下载来的锁与拖动手柄图标（Material Symbols），取代原来手绘的 Canvas 图形。 */
    private final Drawable lockIcon;
    private final Drawable dragIcon;

    private String currentText = "";
    private String nextText = "";
    /** Whether the following line is drawn under the active one. */
    private boolean showNext = true;
    /** Fade the lock / drag handles while the finger is down. */
    private boolean fadeControls = true;
    private boolean locked;
    private boolean pressed;

    private float activeSizeSp = ACTIVE_SP_DEFAULT;
    private float nextSizeSp = NEXT_SP_DEFAULT;
    /** 纯音乐占位歌词（“此歌曲为没有填词的纯音乐”）时桌面歌词不画任何文字，包括等待提示。 */
    private boolean suppressEmptyHint;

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
    /** Press point in view coordinates, used to tell a tap on the padlock from a tap elsewhere. */
    private float downLocalX;
    private float downLocalY;
    private boolean dragging;

    OverlayLyricsView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        lockIcon = context.getDrawable(R.drawable.ic_overlay_lock);
        dragIcon = context.getDrawable(R.drawable.ic_overlay_drag);
        setClickable(true);
        setFocusable(false);
        setBackgroundColor(Color.TRANSPARENT);

        activeStroke.setStyle(Paint.Style.STROKE);
        activeStroke.setStrokeJoin(Paint.Join.ROUND);
        activeStroke.setTextAlign(Paint.Align.CENTER);
        activeStroke.setColor(0xC8000000);
        activeFill.setTextAlign(Paint.Align.CENTER);
        activeFill.setShadowLayer(dp(5), 0, dp(1.5f), 0xD9000000);

        nextStroke.setStyle(Paint.Style.STROKE);
        nextStroke.setStrokeJoin(Paint.Join.ROUND);
        nextStroke.setTextAlign(Paint.Align.CENTER);
        nextStroke.setColor(0xB3000000);
        nextFill.setTextAlign(Paint.Align.CENTER);
        nextFill.setShadowLayer(dp(4), 0, dp(1), 0xCC000000);

        railPaint.setStyle(Paint.Style.STROKE);
        railPaint.setStrokeCap(Paint.Cap.ROUND);
        dotPaint.setStyle(Paint.Style.FILL);
        lockPaint.setStyle(Paint.Style.STROKE);
        lockPaint.setStrokeCap(Paint.Cap.ROUND);
        badgePaint.setStyle(Paint.Style.FILL);
        clipboard.setStyle(Paint.Style.FILL);

        applySizes();
        applyLyricColor();
    }

    /**
     * Paints the lyrics in the user's accent colour.
     *
     * <p>This is what the colour picker in the tap panel actually changes: the active line takes
     * the accent at full strength and the next line a dimmed version of the same hue, so the two
     * are visibly the chosen colour rather than white. Text keeps an outline and shadow so a light
     * accent (pink, yellow) still reads on a bright wallpaper.</p>
     */
    void applyLyricColor() {
        int mode = UserPrefs.overlayColorMode(getContext());
        int accent = mode == UserPrefs.COLOR_WHITE ? 0xFFFFFFFF
                : mode == UserPrefs.COLOR_GOLD ? 0xFFFFD86B : ThemeColors.accent(getContext());
        activeFill.setColor(accent);
        // The outline follows the accent too, but darker, so it frames the glyph instead of
        // creating a white halo on a pale background.
        activeStroke.setColor(darken(accent, 0.55f) | 0xC8000000);
        nextFill.setColor(withAlpha(accent, 0xB8));
        nextStroke.setColor(darken(accent, 0.55f) | 0xA6000000);
        invalidate();
    }

    /** Scales RGB toward black; alpha is left for the caller to set. */
    private static int darken(int color, float factor) {
        int r = Math.round(((color >> 16) & 0xFF) * factor);
        int g = Math.round(((color >> 8) & 0xFF) * factor);
        int b = Math.round((color & 0xFF) * factor);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    void setDragListener(DragListener listener) {
        dragListener = listener;
    }

    void setLocked(boolean value) {
        if (locked == value) return;
        locked = value;
        invalidate();
    }

    /** Retained for the settings toggle; the wipe it used to control is gone. */
    void setKaraoke(boolean value) {
        // Intentionally empty: see setLineProgress.
    }

    /** Whether the following line is drawn under the active one. */
    void setShowNext(boolean value) {
        if (showNext == value) return;
        showNext = value;
        invalidate();
    }

    /** Retained for the settings toggle; the rail it used to draw is gone. */
    void setShowRail(boolean value) {
        // Intentionally empty: the progress rail was removed with the karaoke wipe.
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

    /** Re-reads the accent; called when the panel changes the colour. */
    void refreshLyricColor() {
        applyLyricColor();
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

    void setSuppressEmptyHint(boolean suppress) {
        if (suppressEmptyHint == suppress) return;
        suppressEmptyHint = suppress;
        invalidate();
    }

    /**
     * Kept as a no-op entry point.
     *
     * <p>The karaoke wipe this used to drive was removed: repainting a clipped split on every
     * 400ms position tick made the overlay stutter, and real singing is not evenly paced so the
     * wipe never lined up with the voice. The host still calls this, so the signature stays.</p>
     */
    void setLineProgress(float progress) {
        // Intentionally empty.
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
        drawControls(canvas, w, h);
    }

    /**
     * The active line.
     *
     * <p>A single solid colour with an outline and a soft shadow. The karaoke wipe was removed
     * because the clipRect split had to be recomputed on every position tick (400ms), which made
     * the overlay feel like it stuttered, and because singing is not evenly paced - the wipe
     * therefore never matched the voice anyway.</p>
     */
    private void drawActiveLine(Canvas canvas, float cx, float activeCy, float maxWidth) {
        if (currentText.isEmpty()) {
            if (suppressEmptyHint) return;
            // Placeholder keeps the accent so the surface still looks themed while waiting.
            canvas.drawText("桌面歌词 · 等待播放", cx,
                    centerBaseline(activeFill, activeCy), activeFill);
            return;
        }
        String shown = ellipsize(currentText, activeFill, maxWidth, activeStroke, activeCy);
        Paint.FontMetrics fm = activeFill.getFontMetrics();
        float baseline = activeCy - (fm.ascent + fm.descent) / 2f;

        canvas.drawText(shown, cx, baseline, activeStroke);
        // Colour comes from applyLyricColor(); setting it here again would undo the theme.
        canvas.drawText(shown, cx, baseline, activeFill);
    }

    private void drawNextLine(Canvas canvas, float cx, float nextCy, float maxWidth) {
        String shown = ellipsize(nextText, nextFill, maxWidth * 0.86f, nextStroke, nextCy);
        Paint.FontMetrics fm = nextFill.getFontMetrics();
        float baseline = nextCy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(shown, cx, baseline, nextStroke);
        canvas.drawText(shown, cx, baseline, nextFill);
    }

    /** 极简悬浮窗角标：未锁定时桌面只留干净歌词；锁定才显示半透明小锁，按住拖动时显示细把手条。 */
    private void drawControls(Canvas canvas, int w, int h) {
        if (locked) {
            float lockCx = w - dp(13);
            float lockCy = h - dp(13);
            badgePaint.setColor(0x55000000);
            badgePaint.setAlpha(120);
            canvas.drawCircle(lockCx, lockCy, dp(9), badgePaint);
            drawIcon(canvas, lockIcon, lockCx, lockCy, dp(5.5f), 165, Color.WHITE);
        } else if (pressed) {
            float cx = w / 2f;
            float y = h - dp(6);
            badgePaint.setColor(0xCCFFFFFF);
            badgePaint.setAlpha(180);
            canvas.drawRoundRect(new android.graphics.RectF(cx - dp(13), y - dp(1.4f),
                    cx + dp(13), y + dp(1.4f)), dp(2), dp(2), badgePaint);
        }
    }

    /** Draws one download icon centred at (cx, cy) with a half-size of {@code half}. */
    private void drawIcon(Canvas canvas, Drawable icon, float cx, float cy, float half,
                          int alpha, int color) {
        if (icon == null) return;
        icon.setBounds(Math.round(cx - half), Math.round(cy - half),
                Math.round(cx + half), Math.round(cy + half));
        icon.setTint(color);
        icon.setAlpha(Math.max(0, Math.min(255, alpha)));
        icon.draw(canvas);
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
                downLocalX = event.getX();
                downLocalY = event.getY();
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
                } else if (hitLockHandle()) {
                    // The padlock in the corner is a direct lock toggle: the whole point of
                    // locking is to stop touching the lyric, so it must not require opening the
                    // panel first.
                    if (lockToggleListener != null) lockToggleListener.onLockToggle();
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

    /** True when the press started on the lock badge (bottom-right corner). */
    private boolean hitLockHandle() {
        int w = renderWidth > 0 ? renderWidth : getWidth();
        int h = renderHeight > 0 ? renderHeight : getHeight();
        if (w <= 0 || h <= 0) return false;
        float lockCx = w - dp(15);
        float lockCy = h - dp(15);
        // A generous radius: the glyph itself is ~11dp, but the target should be thumb-sized.
        float radius = dp(18);
        float dx = downLocalX - lockCx;
        float dy = downLocalY - lockCy;
        return dx * dx + dy * dy <= radius * radius;
    }

    /** Callback for the corner padlock. */
    interface LockToggleListener {
        void onLockToggle();
    }

    private LockToggleListener lockToggleListener;

    void setOnLockToggleListener(LockToggleListener listener) {
        lockToggleListener = listener;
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
