package com.vkeys.music;

import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Desktop lyric floating window.
 *
 * <p>Two interaction modes:</p>
 * <ul>
 *   <li><b>Interactive</b> (default): the whole card is draggable and a tap returns to the
 *       player.</li>
 *   <li><b>Locked</b>: the window becomes {@code FLAG_NOT_TOUCHABLE}, so every touch passes
 *       through to whatever is underneath — the intended behaviour when you want lyrics visible
 *       while using Bilibili or the launcher. Drag it again only after unlocking.</li>
 * </ul>
 *
 * <p>Why taps were occasionally "falling through" before:</p>
 * <ol>
 *   <li>The drag threshold compared {@code getRawX/Y}, which are screen coordinates in physical
 *       pixels, against a dp threshold; on high-density Honor panels a real drag was easily
 *       mistaken for a tap or vice versa.</li>
 *   <li>{@code ACTION_OUTSIDE} was never handled, so a gesture that started on the card but left
 *       it kept the window in a half-pressed state and the next tap looked "dead".</li>
 *   <li>Positions were saved only on drag end, so a failed touch lost the position.</li>
 * </ol>
 * <p>This implementation uses {@link ViewConfiguration#getScaledTouchSlop()} against local
 * coordinates, handles ACTION_OUTSIDE by cancelling cleanly, and persists the position after every
 * move.</p>
 */
public class LyricsOverlay {
    private static final String PREFS = "overlay";
    private static final String KEY_X = "x";
    private static final String KEY_Y = "y";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_LOCKED = "locked";

    private static final int HEIGHT_DP = 82;
    private static final int LOCK_SIZE_DP = 22;

    private final Service service;
    private final WindowManager windowManager;
    private final SharedPreferences prefs;
    private final int screenWidth;
    private final int screenHeight;
    private final int topInsetPx;

    private OverlayView view;
    private WindowManager.LayoutParams params;
    private List<LrcLine> lines = Collections.emptyList();
    private int positionMs = 0;

    /**
     * While the player owns the foreground, a tap on the card is simply left to the activity
     * underneath. Jumping to the player there is a no-op visually but made the tap look lost.
     */
    private boolean playerForeground() {
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) service.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            java.util.List<android.app.ActivityManager.RunningAppProcessInfo> running =
                    am.getRunningAppProcesses();
            if (running == null) return false;
            for (android.app.ActivityManager.RunningAppProcessInfo info : running) {
                if (info.processName.equals(service.getPackageName())) {
                    return info.importance
                            <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public LyricsOverlay(Service service) {
        this.service = service;
        this.windowManager = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = service.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        DisplayMetricsHolder metrics = measure(service);
        this.screenWidth = metrics.width;
        this.screenHeight = metrics.height;
        this.topInsetPx = metrics.topInset;
    }

    public boolean isShowing() {
        return view != null;
    }

    public boolean isEnabledInPrefs() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    public boolean isLocked() {
        return prefs.getBoolean(KEY_LOCKED, false);
    }

    public void setLocked(boolean locked) {
        prefs.edit().putBoolean(KEY_LOCKED, locked).commit();
        if (view != null && params != null) {
            applyFlags();
            try {
                windowManager.updateViewLayout(view, params);
            } catch (Exception ignored) {
            }
            view.invalidate();
        }
    }

    public void toggleLocked() {
        setLocked(!isLocked());
    }

    public void rememberEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public boolean show() {
        if (view != null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(service)) {
            return false;
        }
        // Always start interactive. A lock persisted from a previous session would otherwise
        // leave the overlay silently non-touchable, which looks exactly like "taps fall through".
        setLocked(false);
        int width = Math.max(dp(220), screenWidth - dp(24));
        int height = dp(HEIGHT_DP);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(width, height, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        // Opacity is expressed purely as a translucent card colour. A view-level alpha on a
        // non-translucent window does not blend in the window compositor, which produced a
        // "hole" where the lyrics punched through to the desktop.
        params.alpha = 1f;
        params.gravity = Gravity.TOP | Gravity.START;
        params.windowAnimations = android.R.style.Animation_Toast;
        applyFlags();

        // Layout first, then position: the usable area depends on how the current flags make the
        // system place the window (see usableTop()/usableHeight()).
        int[] area = usableArea();
        int maxX = Math.max(0, screenWidth - width);
        int maxY = Math.max(0, area[1] - height);
        int x = clamp(prefs.getInt(KEY_X, dp(12)), 0, maxX);
        int y = clamp(prefs.getInt(KEY_Y, dp(110)), 0, maxY);
        params.x = x;
        params.y = y;

        view = new OverlayView(service);
        view.update(lines, positionMs);
        try {
            windowManager.addView(view, params);
            rememberEnabled(true);
            android.util.Log.i("VKeysOverlay", "shown interactive=" + !isLocked()
                    + " flags=" + params.flags + " alpha=" + params.alpha
                    + " xy=" + params.x + "," + params.y
                    + " screen=" + screenWidth + "x" + screenHeight
                    + " topInset=" + topInsetPx + " usableTop=" + area[0] + " usableH=" + area[1]);
            return true;
        } catch (Exception e) {
            android.util.Log.w("VKeysOverlay", "addView failed", e);
            view = null;
            params = null;
            return false;
        }
    }

    // A non-focusable, non-modal window receives touches inside its bounds and the single
    // ACTION_OUTSIDE event for everything else; it never steals focus from the app underneath.
    // When locked we additionally set FLAG_NOT_TOUCHABLE so nothing is consumed at all.
    //
    // Note: FLAG_LAYOUT_NO_LIMITS is deliberately NOT set. On Honor (MagicOS) ROMs that flag
    // makes the overlay layer hostile to the launcher's own overlay handling, which removed
    // this window as soon as HOME was pressed.
    private void applyFlags() {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (!isLocked()) {
            flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        } else {
            // Deliberately touch-through: the window must never consume the desktop's input.
            flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        params.flags = flags;
    }

    /**
     * {@code true} when window coordinates start under the status bar instead of at the physical
     * top of the screen, i.e. the system shifts the overlay layer down by the status-bar inset.
     *
     * <p>This is the whole "touch offset" story: the visual card and the hit region are placed by
     * the same layer, so a mis-aligned tap is always a symptom of assuming the wrong origin. Without
     * {@code FLAG_LAYOUT_NO_LIMITS}, the overlay layer on MagicOS is inset by the status bar
     * (y = 0 is the first pixel below it); on AOSP builds it is not. {@link #show()} adds the inset
     * on the first run so the saved default, which is expressed in <em>physical</em> screen pixels,
     * lands where the user expects it.</p>
     */
    private boolean layerInsetByStatusBar() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && topInsetPx > 0;
    }

    /** {@code {top, height}} of the area the overlay can actually occupy, in window coordinates. */
    private int[] usableArea() {
        int top = layerInsetByStatusBar() ? 0 : topInsetPx;
        int bottom = screenHeight - (layerInsetByStatusBar() ? 0 : topInsetPx);
        int height = Math.max(dp(HEIGHT_DP), bottom - top);
        return new int[]{top, height};
    }

    public void hide() {
        if (view != null && params != null) {
            try {
                windowManager.removeView(view);
            } catch (Exception ignored) {
                // The window may already have been removed by the system.
            }
        }
        view = null;
        params = null;
        rememberEnabled(false);
    }

    public void setLyrics(List<LrcLine> newLines) {
        lines = newLines == null ? Collections.<LrcLine>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(newLines));
        if (view != null) {
            view.update(lines, positionMs);
            view.invalidate();
        }
    }

    public void setPosition(int ms) {
        positionMs = Math.max(0, ms);
        if (view != null) view.update(lines, positionMs);
    }

    private void openPlayer() {
        Intent intent = new Intent(service, PlayerActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pending = PendingIntent.getActivity(service, 41, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            pending.send();
        } catch (Exception ignored) {
            try {
                service.startActivity(intent);
            } catch (Exception ignoredAgain) {
                // No activity can be launched from this state.
            }
        }
    }

    private void updateWindowPosition(int x, int y) {
        if (params == null || view == null) return;
        params.x = x;
        params.y = y;
        try {
            windowManager.updateViewLayout(view, params);
        } catch (Exception ignored) {
        }
        prefs.edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply();
    }

    private int clamp(int value, int min, int max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, value));
    }

    private int dp(float value) {
        return Math.round(value * service.getResources().getDisplayMetrics().density);
    }

    private static DisplayMetricsHolder measure(Service service) {
        WindowManager wm = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
        int width = service.getResources().getDisplayMetrics().widthPixels;
        int height = service.getResources().getDisplayMetrics().heightPixels;
        int topInset = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            WindowMetricsApi metrics = new WindowMetricsApi();
            int[] bounds = metrics.bounds(wm, service);
            if (bounds != null) {
                width = bounds[0];
                height = bounds[1];
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            topInset = statusBarInset(service);
        }
        return new DisplayMetricsHolder(width, height, topInset);
    }

    private static int statusBarInset(Service service) {
        int id = service.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? service.getResources().getDimensionPixelSize(id) : 0;
    }

    /** Isolates the API-30+ WindowMetrics call so older devices never touch it. */
    private static final class WindowMetricsApi {
        int[] bounds(WindowManager windowManager, Service service) {
            try {
                android.graphics.Rect rect = windowManager.getMaximumWindowMetrics().getBounds();
                return new int[]{rect.width(), rect.height()};
            } catch (Exception e) {
                return null;
            }
        }
    }

    private static final class DisplayMetricsHolder {
        final int width;
        final int height;
        final int topInset;

        DisplayMetricsHolder(int width, int height, int topInset) {
            this.width = width;
            this.height = height;
            this.topInset = topInset;
        }
    }

    private class OverlayView extends View {
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint strokePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint nextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint nextStrokePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lockPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private final int touchSlop;

        private List<LrcLine> localLines = Collections.emptyList();
        private int localIndex = -1;
        private float downX;
        private float downY;
        /** Absolute press point; every drag delta is measured against it. */
        private float rawDownX;
        private float rawDownY;
        private int startX;
        private int startY;
        private boolean dragged;
        private boolean tracking;

        OverlayView(Context context) {
            super(context);
            density = context.getResources().getDisplayMetrics().density;
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            setClickable(true);
            setFocusable(false);

            // Fully transparent: the desktop wallpaper shows straight through. No card, no
            // scrim, no rounded rectangle - readability comes from the text stroke below.
            setBackgroundColor(Color.TRANSPARENT);
            setPadding(dp(16), 0, dp(16), 0);

            // Same face as the in-app lyrics when the user picked 霞鹜文楷. This view's context is
            // the playback service, so the preference is read straight from there; a missing asset
            // degrades to the system font instead of breaking the overlay.
            Typeface base = FontManager.lyricTypeface(getContext());
            if (base == null) base = Typeface.SANS_SERIF;
            Typeface bold = Typeface.create(base, Typeface.BOLD);
            Typeface normal = Typeface.create(base, Typeface.NORMAL);
            // Main lyric: white text with a dark outline, readable on any wallpaper.
            textPaint.setTypeface(bold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(0xFFFFFFFF);
            textPaint.setTextSize(sp(17));
            textPaint.setShadowLayer(dp(4), 0, dp(1), 0xCC000000);

            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(3.6f));
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setTextAlign(Paint.Align.CENTER);
            strokePaint.setTypeface(bold);
            strokePaint.setTextSize(sp(17));
            strokePaint.setColor(0xB3000000);

            // Next line: dimmer, but the same outline treatment.
            nextPaint.setTypeface(normal);
            nextPaint.setTextAlign(Paint.Align.CENTER);
            nextPaint.setColor(0xDDE8E8EA);
            nextPaint.setTextSize(sp(12));
            nextPaint.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);

            nextStrokePaint.setStyle(Paint.Style.STROKE);
            nextStrokePaint.setStrokeWidth(dp(2.6f));
            nextStrokePaint.setStrokeJoin(Paint.Join.ROUND);
            nextStrokePaint.setTextAlign(Paint.Align.CENTER);
            nextStrokePaint.setTypeface(normal);
            nextStrokePaint.setTextSize(sp(12));
            nextStrokePaint.setColor(0xA6000000);

            lockPaint.setStyle(Paint.Style.STROKE);
            lockPaint.setStrokeWidth(dp(1.6f));
            lockPaint.setStrokeCap(Paint.Cap.ROUND);
            lockPaint.setColor(0xFF6B6B70);

            badgePaint.setColor(0xFFFF6B35);
        }

        void update(List<LrcLine> newLines, int ms) {
            localLines = newLines;
            localIndex = LrcParser.indexAt(newLines, ms);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) return;
            float maxWidth = width - dp(46);

            String current;
            String next = null;
            if (localLines.isEmpty()) {
                current = "桌面歌词 · 等待播放";
            } else if (localIndex < 0) {
                current = localLines.get(0).text;
                if (localLines.size() > 1) next = localLines.get(1).text;
            } else {
                current = localLines.get(localIndex).text;
                if (localIndex + 1 < localLines.size()) next = localLines.get(localIndex + 1).text;
            }
            if (current == null || current.trim().isEmpty()) current = "♪";

            CharSequence currentText = TextUtils.ellipsize(current, textPaint, maxWidth,
                    TextUtils.TruncateAt.END);
            float centerX = width / 2f;
            float currentY = next == null ? height / 2f : height * 0.39f;
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = currentY - (fm.ascent + fm.descent) / 2f;

            canvas.drawText(currentText.toString(), centerX, baseline, strokePaint);
            canvas.drawText(currentText.toString(), centerX, baseline, textPaint);

            if (next != null && !next.trim().isEmpty()) {
                CharSequence nextText = TextUtils.ellipsize(next, nextPaint, maxWidth - dp(12),
                        TextUtils.TruncateAt.END);
                Paint.FontMetrics nfm = nextPaint.getFontMetrics();
                float nextBaseline = height * 0.76f - (nfm.ascent + nfm.descent) / 2f;
                canvas.drawText(nextText.toString(), centerX, nextBaseline, nextStrokePaint);
                canvas.drawText(nextText.toString(), centerX, nextBaseline, nextPaint);
            }

            canvas.drawRoundRect(new RectF(dp(10), height / 2f - dp(10), dp(13),
                    height / 2f + dp(10)), dp(2), dp(2), badgePaint);

            drawLock(canvas, width, height);
        }

        /** Small padlock in the bottom-right corner: locked = filled accent bar. */
        private void drawLock(Canvas canvas, int width, int height) {
            float cx = width - dp(LOCK_SIZE_DP) / 2f - dp(6);
            float cy = height - dp(LOCK_SIZE_DP) / 2f - dp(6);
            float radius = dp(12);
            if (isLocked()) {
                canvas.drawCircle(cx, cy, radius, badgePaint);
                lockPaint.setColor(Color.WHITE);
            } else {
                lockPaint.setColor(0xFF9A9A9F);
            }
            float bodyW = dp(9);
            float bodyH = dp(7);
            RectF body = new RectF(cx - bodyW / 2f, cy - bodyH / 2f + dp(2), cx + bodyW / 2f,
                    cy + bodyH / 2f + dp(2));
            canvas.drawRoundRect(body, dp(1.5f), dp(1.5f), lockPaint);
            RectF shackle = new RectF(cx - dp(3), cy - dp(4), cx + dp(3), cy + dp(2));
            canvas.drawArc(shackle, 180f, 180f, false, lockPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (params == null || isLocked()) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    rawDownX = event.getRawX();
                    rawDownY = event.getRawY();
                    startX = params.x;
                    startY = params.y;
                    dragged = false;
                    tracking = true;
                    try {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    } catch (Exception ignored) {
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (!tracking) return false;
                    // Follow the finger exactly: move the window by the same delta the pointer
                    // travelled since ACTION_DOWN, measured in absolute screen pixels. Local
                    // deltas from getX() are identical in size but drift by a fraction of a pixel
                    // per event once the window itself has moved, and the old code mixed the two
                    // bases - that mix is what made the card "grab here, land there".
                    float dx = event.getRawX() - rawDownX;
                    float dy = event.getRawY() - rawDownY;
                    if (!dragged && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                        dragged = true;
                    }
                    if (dragged) {
                        // Clamp against the real usable area, recomputed live: when a lock screen
                        // appears the overlay can be re-added to a differently-inset layer, so a
                        // bound captured once in show() would be wrong afterwards.
                        int[] area = usableArea();
                        int maxX = Math.max(0, screenWidth - params.width);
                        int maxY = Math.max(0, area[1] - params.height);
                        updateWindowPosition(
                                clamp(startX + Math.round(dx), 0, maxX),
                                clamp(startY + Math.round(dy), 0, maxY));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (tracking && !dragged && !playerForeground()) {
                        performClick();
                        openPlayer();
                    }
                    tracking = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_OUTSIDE:
                    // The system stole the gesture (or it wandered off the card). Forget the
                    // press so the next touch starts cleanly instead of looking unresponsive.
                    tracking = false;
                    dragged = false;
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

        private int dp(float value) {
            return Math.round(value * density);
        }

        private float sp(float value) {
            return value * getResources().getDisplayMetrics().scaledDensity;
        }
    }
}
