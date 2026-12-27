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
import android.widget.FrameLayout;
import android.widget.LinearLayout;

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
    /** Karaoke wipe on/off, and the two font sizes, all edited from 外观 → 个性化. */
    static final String KEY_KARAOKE = "karaoke";
    static final String KEY_ACTIVE_SP = "active_sp";
    static final String KEY_NEXT_SP = "next_sp";

    private static final int HEIGHT_DP = 82;
    /** Extra window height while the tap panel is open (colour, two sizes, lock and close). */
    private static final int PANEL_HEIGHT_DP = 176;

    private final Service service;
    private final WindowManager windowManager;
    private final SharedPreferences prefs;
    private final int screenWidth;
    private final int screenHeight;
    private final int topInsetPx;

    private OverlayView view;
    private OverlayPanel panel;
    private WindowManager.LayoutParams params;
    private List<LrcLine> lines = Collections.emptyList();
    private int positionMs = 0;
    /** 当前歌词只有纯音乐占位文本：桌面歌词不展示任何文字。 */
    private boolean placeholderOnly = false;

    /** Grows/shrinks the overlay window so the control panel fits under the lyric. */
    private void togglePanel() {
        if (panel == null) return;
        panel.toggle();
        if (view != null) {
            view.setPanelVisible(panel.isShowing());
        }
        applyPanelSize();
    }

    private void closePanel() {
        if (panel == null || !panel.isShowing()) return;
        panel.hide();
        if (view != null) {
            view.setPanelVisible(false);
        }
        applyPanelSize();
    }

    private void applyPanelSize() {
        if (params == null || view == null) return;
        int height = dp(HEIGHT_DP) + (panel != null && panel.isShowing() ? dp(PANEL_HEIGHT_DP) : 0);
        if (params.height == height) return;
        params.height = height;
        int[] area = usableArea();
        params.y = clamp(params.y, 0, Math.max(0, area[1] - height));
        try {
            windowManager.updateViewLayout(view, params);
        } catch (Exception ignored) {
        }
    }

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
        android.util.Log.i("VKeysOverlay", "locked=" + locked
                + " flags=" + (params == null ? "n/a" : String.valueOf(params.flags)));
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
        // The lock is honoured across a hide/show cycle on purpose: locking is how the person
        // stops touching the lyric by accident, so re-showing it must not silently undo that.
        // getSharedPreferences state survives, and the panel/notification are the ways back.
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
        view.setSuppressEmptyHint(placeholderOnly);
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
        hideTransient();
        rememberEnabled(false);
    }

    /**
     * Removes the floating window but keeps the user's on/off preference untouched.
     * Used when the app comes to the foreground: the overlay is suppressed while the user is
     * inside the app and shown again when the app goes to the background.
     */
    public void hideTransient() {
        if (view != null && params != null) {
            try {
                windowManager.removeView(view);
            } catch (Exception ignored) {
                // The window may already have been removed by the system.
            }
        }
        view = null;
        params = null;
    }

    public void setLyrics(List<LrcLine> newLines) {
        List<LrcLine> filtered = filterInstrumentalPlaceholder(newLines);
        // 纯音乐占位歌词（“此歌曲为没有填词的纯音乐，请您欣赏”）在桌面歌词没有任何意义：
        // 过滤后为空时同时隐藏“等待播放”占位文案，避免桌面上只剩一句废话。
        placeholderOnly = newLines != null && !newLines.isEmpty() && filtered.isEmpty();
        lines = Collections.unmodifiableList(filtered);
        if (view != null) {
            view.setSuppressEmptyHint(placeholderOnly);
            view.update(lines, positionMs);
            view.invalidate();
        }
    }

    /** 去掉纯音乐占位歌词；只保留真正的歌词行。 */
    static List<LrcLine> filterInstrumentalPlaceholder(List<LrcLine> source) {
        List<LrcLine> out = new ArrayList<>();
        if (source == null) return out;
        for (LrcLine line : source) {
            if (line == null) continue;
            if (isInstrumentalPlaceholderText(line.text)) continue;
            out.add(line);
        }
        return out;
    }

    private static boolean isInstrumentalPlaceholderText(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.isEmpty()) return false;
        return t.contains("没有填词的纯音乐")
                || (t.contains("没有填词") && t.contains("纯音乐"))
                || t.contains("纯音乐，请欣赏")
                || t.contains("纯音乐，请您欣赏")
                || t.contains("纯音乐请欣赏")
                || (t.contains("纯音乐") && t.contains("请欣赏"))
                || t.contains("此歌曲为没有填词");
    }

    public void setPosition(int ms) {
        positionMs = Math.max(0, ms + UserPrefs.lyricOffsetMs(service));
        if (view != null) {
            // update() recomputes the active line; without invalidate() the surface would keep
            // painting the old line until the window was recreated, which is exactly the "stuck
            // lyric that only refreshes when the overlay is toggled off and on" symptom.
            view.update(lines, positionMs);
            view.invalidate();
        }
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

    // -----------------------------------------------------------------------------------
    // Appearance knobs, read from the Appearance store the 个性化 screen writes
    // -----------------------------------------------------------------------------------

    private float overlayActiveSp() {
        return Appearance.activeSp(service);
    }

    private float overlayNextSp() {
        return Appearance.nextSp(service);
    }

    /** Re-reads appearance settings; called when the settings page changed them. */
    public void refreshAppearance() {
        if (view == null) return;
        view.applyAppearance();
        view.invalidate();
    }

    /**
     * Host for the overlay window: the lyric surface plus, when tapped, its control panel.
     *
     * <p>A FrameLayout rather than a bare custom View, because the panel is a real view group
     * (swatches and seek bars) that has to sit under the lyric text inside the same window.</p>
     */
    private class OverlayView extends FrameLayout {
        private final OverlayLyricsView surface;
        private final LinearLayout panelHost;
        private List<LrcLine> localLines = Collections.emptyList();
        private int localIndex = -1;
        private int dragStartX;
        private int dragStartY;

        OverlayView(Context context) {
            super(context);
            setBackgroundColor(Color.TRANSPARENT);
            setClickable(true);
            setFocusable(false);
            surface = new OverlayLyricsView(context);
            addView(surface, new LayoutParams(LayoutParams.MATCH_PARENT, dp(HEIGHT_DP)));

            panel = new OverlayPanel(context, this::onPanelChanged, this::onPanelLockToggle,
                    this::onPanelClose);
            panelHost = new LinearLayout(context);
            panelHost.setOrientation(LinearLayout.VERTICAL);
            FrameLayout.LayoutParams hostLp = new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, dp(PANEL_HEIGHT_DP));
            hostLp.gravity = Gravity.BOTTOM;
            panelHost.setLayoutParams(hostLp);
            panelHost.setPadding(dp(4), dp(2), dp(4), dp(2));
            panelHost.addView(panel.view());
            panelHost.setVisibility(View.GONE);
            addView(panelHost);

            applyAppearance();
            surface.setOnLockToggleListener(this::onPanelLockToggle);
            surface.setDragListener(new OverlayLyricsView.DragListener() {
                @Override
                public void onDrag(float dx, float dy) {
                    int[] area = usableArea();
                    int maxX = Math.max(0, screenWidth - params.width);
                    int maxY = Math.max(0, area[1] - params.height);
                    updateWindowPosition(
                            clamp(dragStartX + Math.round(dx), 0, maxX),
                            clamp(dragStartY + Math.round(dy), 0, maxY));
                }

                @Override
                public void onDragEnd() {
                    if (params != null) {
                        dragStartX = params.x;
                        dragStartY = params.y;
                    }
                }

                @Override
                public void onTap() {
                    // Tapping the unlocked lyric opens its own control panel instead of jumping to
                    // the player: the point of touching the overlay is to adjust the overlay.
                    togglePanel();
                }
            });
            if (params != null) {
                dragStartX = params.x;
                dragStartY = params.y;
            }
        }

        void applyAppearance() {
            surface.setLocked(isLocked());
            surface.setKaraoke(Appearance.karaoke(service));
            surface.setShowNext(Appearance.overlayNextLine(service));
            surface.setShowRail(Appearance.overlayRail(service));
            surface.setFadeControls(Appearance.overlayFade(service));
            surface.setFontSizes(overlayActiveSp(), overlayNextSp());
            surface.applyLyricColor();
        }

        void setSuppressEmptyHint(boolean suppress) {
            surface.setSuppressEmptyHint(suppress);
        }

        void update(List<LrcLine> newLines, int ms) {
            localLines = newLines == null ? Collections.<LrcLine>emptyList() : newLines;
            localIndex = LrcParser.indexAt(localLines, ms);
            String current = "";
            String next = "";
            if (!localLines.isEmpty()) {
                int index = localIndex < 0 ? 0 : localIndex;
                LrcLine line = localLines.get(index);
                current = line.text == null ? "" : line.text;
                if (index + 1 < localLines.size()) {
                    LrcLine following = localLines.get(index + 1);
                    next = following.text == null ? "" : following.text;
                }
            }
            surface.setLyrics(current, next);
            surface.setLineProgress(lineProgressFor(localLines, localIndex, ms));
        }

        /** The panel changed a setting: repaint with the new colour / metrics immediately. */
        void onPanelChanged() {
            applyAppearance();
            // The accent drives the lyric text itself, so re-read it before repainting.
            surface.refreshLyricColor();
            surface.invalidate();
            panel.setLocked(isLocked());
        }

        /**
         * Lock switch inside the panel.
         *
         * <p>Locking from here is the only way back in: a locked overlay is not touchable, so the
         * panel could never be reopened to unlock it. The notification carries the same switch.</p>
         */
        void onPanelLockToggle() {
            boolean next = !isLocked();
            setLocked(next);
            panel.setLocked(next);
            if (next) {
                // Locking hides the panel, since it can no longer be dismissed by touch.
                closePanel();
            }
            surface.invalidate();
        }

        /**
         * "关闭桌面歌词" in the panel. Routed through the service (rather than calling hide()
         * directly) so the player's toggle and every other listener see the same state change.
         */
        void onPanelClose() {
            PlaybackLauncher.sendAction(service, PlaybackService.ACTION_HIDE_OVERLAY);
        }

        void setPanelVisible(boolean visible) {
            panelHost.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /** Position inside the current line, 0..1, used for the karaoke wipe. */
    private static float lineProgressFor(List<LrcLine> lines, int index, int ms) {
        if (lines == null || index < 0 || index >= lines.size()) return 0f;
        long start = lines.get(index).timeMs;
        long end = index + 1 < lines.size() ? lines.get(index + 1).timeMs : start + 4000L;
        long span = end - start;
        if (span <= 0) return 1f;
        return Math.max(0f, Math.min(1f, (ms - start) / (float) span));
    }
}
