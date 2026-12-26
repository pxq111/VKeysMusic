package com.vkeys.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A lightweight lyric canvas: the active line stays centered while neighbouring lines
 * slide vertically with an eased transition. No RecyclerView or third-party view needed.
 *
 * <p>Two modes:</p>
 * <ul>
 *   <li><b>Follow</b> (default): highlights and centers the line matching the playback position.</li>
 *   <li><b>Manual</b> ({@link #setManualScroll(boolean)}): used when the audible stream is a
 *       substituted version whose timeline does not match the original. Auto highlight and
 *       auto centering stop, and the user can drag the text freely, because a time-based
 *       highlight would just be wrong.</li>
 * </ul>
 */
public class LyricsView extends View {
    /** 点击歌词行时回调，参数是该行的时间戳（毫秒）。 */
    public interface OnLyricClickListener {
        void onLyricClick(int timeMs);
    }

    /** 横向滑动回调：direction <0 向左、>0 向右，供外部切页。 */
    public interface OnHorizontalSwipeListener {
        void onHorizontalSwipe(int direction);
    }

    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private OnLyricClickListener clickListener;
    private OnHorizontalSwipeListener swipeListener;
    private android.view.GestureDetector followDetector;
    private float followDownX;
    private float followDownY;
    private boolean followSwiped;
    private List<LrcLine> lines = Collections.emptyList();
    private int currentIndex = -1;
    private float linePosition = 0f;
    /** 当前播放毫秒，逐字高亮用它判断每个字是否已唱到。 */
    private int currentPositionMs = 0;
    private ValueAnimator animator;
    private String emptyTitle = "暂无歌词";
    private String emptyHint = "播放歌曲后，歌词会自动出现在这里";

    private boolean manualScroll = false;
    private float scrollPosition = 0f;
    private float downY;
    private float lastY;
    private float scrollVelocity;
    private boolean dragging;
    private VelocityTracker tracker;
    private final int touchSlop;
    private float lineHeight;
    /** Compact rendering for the inline preview on the player page. */
    private boolean compact = false;
    /**
     * User-selected lyric face (null = the platform sans-serif). Applied live: the picker calls
     * this on both lyric views the moment a face is chosen, so the change is visible while the
     * page is open instead of on the next cold start.
     */
    private Typeface baseTypeface = null;

    /** Applies the user's lyric font. {@code null} restores the system sans-serif. */
    public void setLyricTypeface(Typeface typeface) {
        this.baseTypeface = typeface;
        invalidate();
    }

    /** Sans-serif for the current weight, honouring the user-selected face when it has one. */
    private Typeface typefaceFor(boolean bold) {
        if (baseTypeface != null) {
            // The bundled face ships a single weight; bold is synthesised by the platform.
            return bold ? Typeface.create(baseTypeface, Typeface.BOLD) : baseTypeface;
        }
        return Typeface.create(Typeface.SANS_SERIF, bold ? Typeface.BOLD : Typeface.NORMAL);
    }

    public LyricsView(Context context) {
        this(context, null);
    }

    public LyricsView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LyricsView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        lineHeight = dp(50);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(typefaceFor(false));
        setWillNotDraw(false);
    }

    /**
     * Compact mode for the inline preview on the player page: tighter line height and smaller
     * type, so three lines fit in the gap between metadata and transport without dominating it.
     */
    public void setCompact(boolean compact) {
        this.compact = compact;
        // QQ Music's sung line sits ~44-48dp from its neighbours; 46dp is inside that band.
        lineHeight = dp(compact ? 31 : 50);
        requestLayout();
        invalidate();
    }

    public void setLyrics(List<LrcLine> newLines) {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        lines = newLines == null ? Collections.<LrcLine>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(newLines));
        currentIndex = -1;
        linePosition = 0f;
        scrollPosition = 0f;
        invalidate();
    }

    public void setEmptyText(String title, String hint) {
        emptyTitle = title == null ? "" : title;
        emptyHint = hint == null ? "" : hint;
        invalidate();
    }

    /** Switches between timeline-following and free manual scrolling. */
    public void setManualScroll(boolean manual) {
        if (manualScroll == manual) return;
        manualScroll = manual;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (!manual) {
            // Returning to follow mode: resume from the playback position on the next tick.
            scrollPosition = linePosition;
            currentIndex = -1;
        }
        invalidate();
    }

    public boolean isManualScroll() {
        return manualScroll;
    }

    public void setOnLyricClickListener(OnLyricClickListener listener) {
        this.clickListener = listener;
    }

    public void setOnHorizontalSwipeListener(OnHorizontalSwipeListener listener) {
        this.swipeListener = listener;
    }

    /** 把点击的 y 坐标换算成歌词行，回调该行时间戳。 */
    private void dispatchLineClick(float y) {
        if (clickListener == null || lines.isEmpty()) return;
        float position = manualScroll ? scrollPosition : linePosition;
        float centerY = getHeight() / 2f + dp(2);
        int index = Math.round(position + (y - centerY) / lineHeight);
        if (index < 0 || index >= lines.size()) return;
        LrcLine line = lines.get(index);
        if (line == null || line.timeMs < 0) return;
        clickListener.onLyricClick(line.timeMs);
    }

    public void setPosition(int positionMs) {
        currentPositionMs = positionMs;
        if (lines.isEmpty()) {
            invalidate();
            return;
        }
        // In manual mode the timestamp is deliberately ignored: the audio belongs to a different
        // timeline, so any highlight derived from it would point at the wrong line.
        if (manualScroll) return;
        int index = LrcParser.indexAt(lines, positionMs);
        if (index == currentIndex) return;
        currentIndex = index;
        float target = index < 0 ? 0f : index;
        if (index < 0) {
            linePosition = 0f;
            scrollPosition = 0f;
            invalidate();
            return;
        }
        if (!isAttachedToWindow()) {
            linePosition = target;
            scrollPosition = target;
            invalidate();
            return;
        }
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(linePosition, target);
        // A trace of overshoot gives the line the "snap" of a hand-followed lyric sheet; the old
        // pure-decelerate curve read as a slide that simply stopped.
        animator.setDuration(430L);
        animator.setInterpolator(new OvershootInterpolator(0.45f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                linePosition = (float) animation.getAnimatedValue();
                if (!manualScroll) scrollPosition = linePosition;
                invalidate();
            }
        });
        animator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        if (lines.isEmpty()) {
            paint.setTypeface(typefaceFor(false));
            paint.setTextSize(sp(compact ? 13 : 15));
            paint.setColor(0xB3FFFFFF);
            paint.setAlpha(255);
            canvas.drawText(compact ? "暂无歌词" : emptyTitle, width / 2f, height / 2f - dp(4),
                    paint);
            if (!compact) {
                paint.setTextSize(sp(11));
                paint.setColor(0x80FFFFFF);
                canvas.drawText(emptyHint, width / 2f, height / 2f + dp(20), paint);
            }
            return;
        }

        float centerY = height / 2f + dp(2);
        float position = manualScroll ? scrollPosition : linePosition;
        // The inline preview shows the active line plus one neighbour on each side.
        int window = compact ? 1 : 3;
        int start = Math.max(0, (int) Math.floor(position) - window);
        int end = Math.min(lines.size() - 1, (int) Math.ceil(position) + window + 1);
        float maxWidth = width - dp(compact ? 24 : 48);

        // Keep the outermost line inside the canvas: without this the line above the window is
        // drawn partly outside the view and its glyphs bleed over the header, which read as the
        // lyrics "overlapping the top bar".
        float topGuard = dp(8);
        float bottomGuard = height - dp(8);

        for (int i = start; i <= end; i++) {
            LrcLine line = lines.get(i);
            if (line.text == null || line.text.trim().isEmpty()) continue;
            // Manual mode shows a flat, neutral text: no active line, no accent highlight.
            boolean active = !manualScroll && i == currentIndex;
            float distance = Math.abs(i - position);
            // Continuous emphasis instead of two hard states: focus is 1 on the line being sung and
            // reaches 0 one line away, so size, colour and opacity all travel together.
            float focus = Math.max(0f, 1f - Math.min(1f, distance));
            float eased = focus * focus * (3f - 2f * focus); // smoothstep: soft at both ends

            int alpha;
            if (manualScroll) {
                alpha = 205;
            } else {
                // Farther lines fade further out, but the neighbour stays legible rather than
                // turning into a watermark (the old ramp bottomed out at 140 for all of them).
                int floor = compact ? 150 : 105;
                alpha = Math.round(floor + (255 - floor) * eased);
            }
            if (compact && !active) alpha = Math.min(alpha, 185);

            paint.setShader(null);
            paint.setTypeface(typefaceFor(!manualScroll && eased > 0.62f));
            // VKeys Flow：当前行放大到 24sp，其余行克制地缩小淡出；内联预览用 12.5→16sp。
            paint.setTextSize(sp(compact ? 12.5f + 3.5f * eased : 15.5f + 8.5f * eased));
            if (manualScroll) {
                paint.setColor(0xFFB4BCCE);
            } else {
                int inactive = compact ? 0xFFC6CEDF : 0xFFCDD4E4;
                int themeAccent = ThemeColors.accent(getContext());
                int themeAccent2 = blendColor(themeAccent, 0xFF7C5CFF, 0.70f);
                int focused = blendColor(0xFFFFFFFF, themeAccent, 0.14f);
                paint.setColor(blendColor(inactive, focused, eased));
                if (eased > 0.55f) {
                    // 当前行：从主题色到邻近色的横向流光渐变（Paint 的 shader 对文字生效）。
                    float half = maxWidth / 2f;
                    paint.setShader(new LinearGradient(width / 2f - half, 0,
                            width / 2f + half, 0,
                            new int[]{blendColor(focused, themeAccent, eased * 0.85f),
                                    blendColor(focused, themeAccent2, eased * 0.55f)},
                            null, Shader.TileMode.CLAMP));
                }
            }
            paint.setAlpha(alpha);

            CharSequence text = TextUtils.ellipsize(line.text, paint, maxWidth,
                    TextUtils.TruncateAt.END);
            float y = centerY + (i - position) * lineHeight;
            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = y - (fm.ascent + fm.descent) / 2f;
            // Skip the outer lines entirely once their glyph box would cross the canvas edge,
            // and clip the rest so a tall resized line cannot bleed past it either.
            float glyphTop = baseline + fm.ascent;
            float glyphBottom = baseline + fm.descent;
            if (glyphBottom < topGuard || glyphTop > bottomGuard) continue;
            canvas.save();
            canvas.clipRect(0f, topGuard, width, bottomGuard);
            if (active && line.chars != null && !manualScroll && !compact) {
                drawKaraokeLine(canvas, line, text.toString(), baseline, width / 2f, alpha, eased);
            } else {
                canvas.drawText(text.toString(), width / 2f, baseline, paint);
            }
            paint.setShader(null);
            // 译文：只在当前行下方画一行小字，不参与逐字高亮。
            if (active && line.translation != null && !line.translation.isEmpty()
                    && !manualScroll) {
                float savedSize = paint.getTextSize();
                int savedAlpha = paint.getAlpha();
                int savedColor = paint.getColor();
                paint.setTextSize(sp(compact ? 10f : 12f));
                paint.setColor(blendColor(0xFFA5A5A5, 0xFFFFFFFF, eased * 0.7f));
                paint.setAlpha(Math.round(190 * eased) + 40);
                String translated = TextUtils.ellipsize(line.translation, paint, maxWidth,
                        TextUtils.TruncateAt.END).toString();
                canvas.drawText(translated, width / 2f, baseline + sp(compact ? 15f : 20f),
                        paint);
                paint.setTextSize(savedSize);
                paint.setAlpha(savedAlpha);
                paint.setColor(savedColor);
            }
            canvas.restore();
        }
    }

    /**
     * 逐字高亮：已唱到的字用主题强调色，未唱的字保持当前行的白色。
     * 按字符逐个绘制，起点由每字的中点居中累加得出，保证整行仍然居中。
     */
    private void drawKaraokeLine(Canvas canvas, LrcLine line, String text,
                                 float baseline, float centerX, int alpha, float eased) {
        if (text.isEmpty()) return;
        paint.setShader(null);
        float[] widths = new float[text.length()];
        float total = 0f;
        for (int i = 0; i < text.length(); i++) {
            widths[i] = paint.measureText(text, i, i + 1);
            total += widths[i];
        }
        if (total <= 0f) return;
        int sung = 0;
        for (int i = 0; i < text.length(); i++) {
            if (i < line.chars.size() && currentPositionMs >= line.charEnd(i)) sung = i + 1;
        }
        float x = centerX - total / 2f;
        int accent = ThemeColors.accent(getContext());
        int accent2 = blendColor(accent, 0xFF7C5CFF, 0.70f);
        for (int i = 0; i < text.length(); i++) {
            // 已唱到的字从主题色渐变到邻近色，未唱的字保持冷白。
            paint.setColor(i < sung
                    ? blendColor(accent, accent2, (float) i / Math.max(1, text.length() - 1))
                    : blendColor(0xFFD0D7E6, 0xFFFFFFFF, eased));
            paint.setAlpha(i < sung ? alpha : Math.max(160, alpha - 40));
            canvas.drawText(text, i, i + 1, x, baseline, paint);
            x += widths[i];
        }
        paint.setAlpha(alpha);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 跟随模式：必须消费 DOWN，否则收不到 UP，单击永远不触发（这是"点歌词没反应"的根因）。
        // 横向滑动改为回调 swipeListener 让外层切页，功能上等价于 ViewPager2 原来的切页。
        if (!manualScroll || lines.isEmpty()) {
            if (followDetector == null) followDetector = new android.view.GestureDetector(
                    getContext(), new android.view.GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public boolean onDown(MotionEvent e) {
                            return true; // 消费，保证收到 UP
                        }

                        @Override
                        public boolean onSingleTapConfirmed(MotionEvent e) {
                            dispatchLineClick(e.getY());
                            return true;
                        }
                    });
            // 有歌词时：自己做点击/横滑判定（GestureDetector 只用来保证 DOWN 被消费）。
            if (!lines.isEmpty()) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        followDownX = event.getX();
                        followDownY = event.getY();
                        followSwiped = false;
                        followDetector.onTouchEvent(event);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!followSwiped) {
                            float dx = event.getX() - followDownX;
                            float dy = event.getY() - followDownY;
                            if (Math.abs(dx) > touchSlop * 2
                                    && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                                if (swipeListener != null) {
                                    swipeListener.onHorizontalSwipe(dx < 0 ? -1 : 1);
                                }
                                followSwiped = true;
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        boolean cancel = event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                        if (!cancel && !followSwiped) {
                            float totalMove = Math.abs(event.getY() - followDownY)
                                    + Math.abs(event.getX() - followDownX);
                            if (totalMove <= touchSlop) dispatchLineClick(event.getY());
                        }
                        followSwiped = false;
                        return true;
                    default:
                        return true;
                }
            }
            followDetector.onTouchEvent(event);
            return true;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (animator != null) {
                    animator.cancel();
                    animator = null;
                }
                downY = event.getY();
                lastY = downY;
                scrollVelocity = 0f;
                dragging = false;
                if (tracker == null) tracker = VelocityTracker.obtain();
                tracker.clear();
                tracker.addMovement(event);
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (tracker != null) tracker.addMovement(event);
                float dy = event.getY() - downY;
                if (!dragging && Math.abs(dy) > touchSlop) dragging = true;
                if (dragging) {
                    // Natural direction: dragging up reveals later lines.
                    float deltaLines = (lastY - event.getY()) / lineHeight;
                    scrollPosition = clampPosition(scrollPosition + deltaLines);
                    lastY = event.getY();
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (tracker != null) {
                    tracker.addMovement(event);
                    tracker.computeCurrentVelocity(1000);
                    scrollVelocity = tracker.getYVelocity();
                    tracker.recycle();
                    tracker = null;
                }
                float totalMove = Math.abs(event.getY() - downY);
                if (dragging && Math.abs(scrollVelocity) > 400) {
                    fling();
                } else if (dragging) {
                    snapToLine();
                }
                if (!dragging && totalMove <= touchSlop) {
                    dispatchLineClick(event.getY());
                    performClick();
                }
                dragging = false;
                return true;
            }
            default:
                return super.onTouchEvent(event);
        }
    }

    /** Eases the free-scrolled text to end on a line boundary. */
    private void snapToLine() {
        float target = clampPosition(Math.round(scrollPosition));
        animateScrollTo(target);
    }

    private void fling() {
        float lines = -(scrollVelocity / 1000f) / lineHeight * 6f;
        float target = clampPosition(Math.round(scrollPosition + lines));
        animateScrollTo(target);
    }

    private void animateScrollTo(final float target) {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(scrollPosition, target);
        animator.setDuration(280L);
        animator.setInterpolator(new DecelerateInterpolator(1.5f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                scrollPosition = (float) animation.getAnimatedValue();
                invalidate();
            }
        });
        animator.start();
    }

    private float clampPosition(float value) {
        if (lines.isEmpty()) return 0f;
        return Math.max(0f, Math.min(lines.size() - 1, value));
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (tracker != null) {
            tracker.recycle();
            tracker = null;
        }
        super.onDetachedFromWindow();
    }

    /** Linear RGB interpolation, so the accent colour arrives gradually instead of switching. */
    private static int blendColor(int from, int to, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int r = Math.round(((from >> 16) & 0xFF)
                + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * k);
        int g = Math.round(((from >> 8) & 0xFF)
                + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * k);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * k);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }
}
