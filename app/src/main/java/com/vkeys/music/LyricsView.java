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

    // 全屏歌词换行布局：超长行自动折成多行居中显示（不再用省略号截断），时间轴与高亮逻辑不变。
    private float wrapWidth = -1f;
    private List<List<String>> wrapRows;
    private List<List<Integer>> wrapStarts;
    private List<List<String>> wrapTrans;
    private float[] blockUnits = new float[0];
    private float[] centerPos = new float[0];
    /**
     * User-selected lyric face (null = the platform sans-serif). Applied live: the picker calls
     * this on both lyric views the moment a face is chosen, so the change is visible while the
     * page is open instead of on the next cold start.
     */
    private Typeface baseTypeface = null;

    /** Applies the user's lyric font. {@code null} restores the system sans-serif. */
    public void setLyricTypeface(Typeface typeface) {
        this.baseTypeface = typeface;
        wrapRows = null;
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
        wrapRows = null;
        requestLayout();
        invalidate();
    }

    /** 当前歌词列表（供歌词海报选句使用，只读引用）。 */
    List<LrcLine> getLines() {
        return lines;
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
        wrapRows = null;
        invalidate();
    }

    /** 异步译文到达后调用：清掉折行缓存并重绘（时间轴与高亮逻辑不受影响）。 */
    public void refreshTranslations() {
        wrapRows = null;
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
        positionMs = Math.max(0, positionMs + UserPrefs.lyricOffsetMs(getContext()));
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
            paint.setShader(null);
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
        int window = compact ? 1 : 3;
        int start = Math.max(0, (int) Math.floor(position) - window);
        int end = Math.min(lines.size() - 1, (int) Math.ceil(position) + window + 1);
        float maxWidth = width - dp(compact ? 24 : 48);
        float topGuard = dp(8);
        float bottomGuard = height - dp(8);

        if (compact) {
            drawCompact(canvas, width, centerY, position, start, end, maxWidth, topGuard, bottomGuard);
            return;
        }

        ensureWrap(maxWidth);
        // 以「行块中心」为单位做平滑锚点：动画过程中换行块与单行块的相对位移都连续。
        float clamped = Math.max(0f, Math.min(lines.size() - 1, position));
        int a = (int) Math.floor(clamped);
        int b = Math.min(lines.size() - 1, a + 1);
        float frac = clamped - a;
        float anchor = centerPos[a] + (centerPos[b] - centerPos[a]) * frac;
        float contStep = lineHeight * 0.72f;

        for (int i = start; i <= end; i++) {
            LrcLine line = lines.get(i);
            if (line.text == null || line.text.trim().isEmpty()) continue;
            boolean active = !manualScroll && i == currentIndex;
            float distance = Math.abs(i - position);
            float focus = Math.max(0f, 1f - Math.min(1f, distance));
            float eased = focus * focus * (3f - 2f * focus);

            int alpha;
            if (manualScroll) {
                alpha = 205;
            } else {
                int floor = compact ? 150 : 105;
                alpha = Math.round(floor + (255 - floor) * eased);
            }
            if (compact && !active) alpha = Math.min(alpha, 185);

            applyLinePaint(line, active, eased, alpha, manualScroll, width, maxWidth);

            float u = blockUnits[i];
            float blockTop = centerY + (centerPos[i] - anchor) * lineHeight - u * lineHeight / 2f;
            float blockBottom = blockTop + u * lineHeight;
            if (blockBottom < topGuard || blockTop > bottomGuard) continue;

            canvas.save();
            canvas.clipRect(0f, topGuard, width, bottomGuard);

            List<String> rows = wrapRows.get(i);
            List<Integer> starts = wrapStarts.get(i);
            boolean karaoke = active && line.chars != null && !manualScroll;
            Paint.FontMetrics fm = paint.getFontMetrics();
            for (int r = 0; r < rows.size(); r++) {
                String rowText = rows.get(r);
                if (rowText.isEmpty()) continue;
                float rowCenterY = blockTop + lineHeight / 2f + r * contStep;
                float baseline = rowCenterY - (fm.ascent + fm.descent) / 2f;
                if (karaoke) {
                    drawKaraokeLine(canvas, line, rowText, starts.get(r), baseline,
                            width / 2f, alpha, eased);
                } else {
                    canvas.drawText(rowText, width / 2f, baseline, paint);
                }
            }
            paint.setShader(null);

            // 译文跟着折行，画在歌词块下方，不用省略号截断。
            if (active && !manualScroll) {
                List<String> tr = wrapTrans.get(i);
                if (!tr.isEmpty()) {
                    float savedSize = paint.getTextSize();
                    int savedAlpha = paint.getAlpha();
                    int savedColor = paint.getColor();
                    paint.setTextSize(sp(12f));
                    paint.setTypeface(typefaceFor(false));
                    paint.setColor(blendColor(0xFFA5A5A5, 0xFFFFFFFF, eased * 0.7f));
                    paint.setAlpha(Math.round(190 * eased) + 40);
                    float ty = blockTop + lineHeight / 2f
                            + (rows.size() - 1) * contStep + sp(18f);
                    for (int t = 0; t < tr.size(); t++) {
                        canvas.drawText(tr.get(t), width / 2f, ty + t * sp(16f), paint);
                    }
                    paint.setTextSize(savedSize);
                    paint.setAlpha(savedAlpha);
                    paint.setColor(savedColor);
                }
            }
            canvas.restore();
        }
    }

    /** 当前行/邻近行的字号、字重、颜色与流光渐变（与换行前保持同一套视觉）。 */
    private void applyLinePaint(LrcLine line, boolean active, float eased, int alpha,
                                boolean manual, int width, float maxWidth) {
        paint.setShader(null);
        paint.setTypeface(typefaceFor(!manual && eased > 0.62f));
        paint.setTextSize(sp((12.5f + 3.5f * eased) * (UserPrefs.lyricFontPercent(getContext()) / 100f)));
        // 全屏模式按设计稿 15.5→24sp；这里统一以下方基准计算（与旧版一致）。
        paint.setTextSize(sp((15.5f + 8.5f * eased) * (UserPrefs.lyricFontPercent(getContext()) / 100f)));
        if (manual) {
            paint.setColor(0xFFB4BCCE);
        } else {
            int inactive = 0xFFCDD4E4;
            int themeAccent = ThemeColors.accent(getContext());
            int themeAccent2 = blendColor(themeAccent, 0xFF7C5CFF, 0.70f);
            int focused = blendColor(0xFFFFFFFF, themeAccent, 0.14f);
            paint.setColor(blendColor(inactive, focused, eased));
            if (eased > 0.55f) {
                float half = maxWidth / 2f;
                float cx = width / 2f;
                paint.setShader(new LinearGradient(cx - half, 0,
                        cx + half, 0,
                        new int[]{blendColor(focused, themeAccent, eased * 0.85f),
                                blendColor(focused, themeAccent2, eased * 0.55f)},
                        null, Shader.TileMode.CLAMP));
            }
        }
        paint.setAlpha(alpha);
    }

    /** 播放页内联预览（紧凑模式）：维持单行省略的原样式。 */
    private void drawCompact(Canvas canvas, int width, float centerY, float position,
                             int start, int end, float maxWidth, float topGuard,
                             float bottomGuard) {
        for (int i = start; i <= end; i++) {
            LrcLine line = lines.get(i);
            if (line.text == null || line.text.trim().isEmpty()) continue;
            boolean active = !manualScroll && i == currentIndex;
            float distance = Math.abs(i - position);
            float focus = Math.max(0f, 1f - Math.min(1f, distance));
            float eased = focus * focus * (3f - 2f * focus);
            int alpha;
            if (manualScroll) {
                alpha = 205;
            } else {
                alpha = Math.round(150 + (255 - 150) * eased);
            }
            if (!active) alpha = Math.min(alpha, 185);
            paint.setShader(null);
            paint.setTypeface(typefaceFor(!manualScroll && eased > 0.62f));
            paint.setTextSize(sp((12.5f + 3.5f * eased) * (UserPrefs.lyricFontPercent(getContext()) / 100f)));
            if (manualScroll) {
                paint.setColor(0xFFB4BCCE);
            } else {
                int inactive = 0xFFC6CEDF;
                int themeAccent = ThemeColors.accent(getContext());
                int focused = blendColor(0xFFFFFFFF, themeAccent, 0.14f);
                paint.setColor(blendColor(inactive, focused, eased));
            }
            paint.setAlpha(alpha);
            CharSequence text = TextUtils.ellipsize(line.text, paint, maxWidth,
                    TextUtils.TruncateAt.END);
            float y = centerY + (i - position) * lineHeight;
            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = y - (fm.ascent + fm.descent) / 2f;
            float glyphTop = baseline + fm.ascent;
            float glyphBottom = baseline + fm.descent;
            if (glyphBottom < topGuard || glyphTop > bottomGuard) continue;
            canvas.save();
            canvas.clipRect(0f, topGuard, width, bottomGuard);
            canvas.drawText(text.toString(), width / 2f, baseline, paint);
            paint.setShader(null);
            if (active && line.translation != null && !line.translation.isEmpty()
                    && !manualScroll) {
                float savedSize = paint.getTextSize();
                int savedAlpha = paint.getAlpha();
                int savedColor = paint.getColor();
                paint.setTextSize(sp(10f));
                paint.setColor(blendColor(0xFFA5A5A5, 0xFFFFFFFF, eased * 0.7f));
                paint.setAlpha(Math.round(190 * eased) + 40);
                String translated = TextUtils.ellipsize(line.translation, paint, maxWidth,
                        TextUtils.TruncateAt.END).toString();
                canvas.drawText(translated, width / 2f, baseline + sp(15f), paint);
                paint.setTextSize(savedSize);
                paint.setAlpha(savedAlpha);
                paint.setColor(savedColor);
            }
            canvas.restore();
        }
    }

    /** 按最大字号（当前行 24sp）预先折行，保证字号变化时行块位置稳定、不抖动。 */
    private void ensureWrap(float maxWidth) {
        if (wrapRows != null && Math.abs(wrapWidth - maxWidth) < 0.6f) return;
        wrapWidth = maxWidth;
        wrapRows = new ArrayList<>();
        wrapStarts = new ArrayList<>();
        wrapTrans = new ArrayList<>();
        TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setTypeface(typefaceFor(true));
        titlePaint.setTextSize(sp(24f));
        TextPaint transPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        transPaint.setTypeface(typefaceFor(false));
        transPaint.setTextSize(sp(12f));
        float transStep = sp(16f);
        int n = lines.size();
        blockUnits = new float[n];
        centerPos = new float[n];
        float acc = 0f;
        for (int i = 0; i < n; i++) {
            LrcLine line = lines.get(i);
            List<String> rows = new ArrayList<>();
            List<Integer> starts = new ArrayList<>();
            wrapText(line.text == null ? "" : line.text.trim(), titlePaint, maxWidth, rows, starts);
            List<String> trRows = new ArrayList<>();
            List<Integer> trStarts = new ArrayList<>();
            if (line.translation != null && !line.translation.trim().isEmpty()) {
                wrapText(line.translation.trim(), transPaint, maxWidth, trRows, trStarts);
            }
            wrapRows.add(rows);
            wrapStarts.add(starts);
            wrapTrans.add(trRows);
            float u = 1f + Math.max(0, rows.size() - 1) * 0.72f;
            if (!trRows.isEmpty()) u += 0.18f + trRows.size() * (transStep * 1.05f / lineHeight);
            blockUnits[i] = u;
            centerPos[i] = acc + u / 2f;
            acc += u;
        }
    }

    /** 贪心折行：尽量在空格处断开英文单词，中文按字折行，居中显示；不产生省略号。 */
    private static void wrapText(String text, Paint p, float maxWidth,
                                 List<String> outRows, List<Integer> outStarts) {
        if (text == null) text = "";
        if (text.isEmpty()) {
            outRows.add("");
            outStarts.add(0);
            return;
        }
        int len = text.length();
        int start = 0;
        int guard = 0;
        while (start < len && guard++ < 80) {
            int s = start;
            while (s < len && (text.charAt(s) == ' ' || text.charAt(s) == '\u3000')) s++;
            if (s >= len) break;
            int end = s;
            int lastSpace = -1;
            while (end < len) {
                char c = text.charAt(end);
                if (c == ' ') lastSpace = end;
                float w = p.measureText(text, s, end + 1);
                if (w > maxWidth && end > s) break;
                end++;
            }
            if (end <= s) end = Math.min(len, s + 1);
            if (end < len && lastSpace > s
                    && isAsciiWord(text.charAt(end - 1)) && isAsciiWord(text.charAt(end))) {
                end = lastSpace;
            }
            String row = text.substring(s, end).trim();
            if (row.isEmpty()) {
                start = Math.max(end, s + 1);
                continue;
            }
            outRows.add(row);
            outStarts.add(s);
            start = end;
        }
        if (outRows.isEmpty()) {
            outRows.add(text.trim());
            outStarts.add(0);
        }
    }

    private static boolean isAsciiWord(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                || (c >= '0' && c <= '9') || c == '\'';
    }

    /**
     * 逐字高亮：已唱到的字用主题强调色，未唱的字保持冷白。
     * 按字符逐个绘制，起点由每字的中点累加得出，保证整行仍然居中。
     * charStart 是该折行首字在原歌词里的下标，用于沿用同一时间轴判断已唱位置。
     */
    private void drawKaraokeLine(Canvas canvas, LrcLine line, String text, int charStart,
                                 float baseline, float centerX, int alpha, float eased) {
        if (text.isEmpty()) return;
        paint.setShader(null);
        // 逐字宽度：Paint 是居中绘制，所以每个字画在「该字中心」上。
        float[] widths = new float[text.length()];
        float total = 0f;
        for (int i = 0; i < text.length(); i++) {
            widths[i] = paint.measureText(text, i, i + 1);
            total += widths[i];
        }
        if (total <= 0f) return;
        int accent = ThemeColors.accent(getContext());
        int accent2 = blendColor(accent, 0xFF7C5CFF, 0.70f);
        float x = centerX - total / 2f;
        for (int i = 0; i < text.length(); i++) {
            int gi = charStart + i;
            boolean sung = false;
            if (line.chars != null && gi < line.chars.size()) {
                sung = currentPositionMs >= line.charEnd(gi);
            }
            paint.setColor(sung
                    ? blendColor(accent, accent2, (float) i / Math.max(1, text.length() - 1))
                    : blendColor(0xFFD0D7E6, 0xFFFFFFFF, eased));
            paint.setAlpha(sung ? alpha : Math.max(160, alpha - 40));
            canvas.drawText(text, i, i + 1, x + widths[i] / 2f, baseline, paint);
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
