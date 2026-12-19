package com.vkeys.music;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tracks whether any Activity of this app is currently in the foreground.
 *
 * <p>Used by the desktop lyric overlay: while the user is inside the app the floating window
 * must stay hidden (the player page already shows the lyrics); it returns automatically when
 * the app leaves the foreground.</p>
 */
final class Foreground {
    private static int started;
    private static boolean registered;
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    private Foreground() {
    }

    static void register(Application app) {
        if (registered || app == null) return;
        registered = true;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, Bundle b) {
            }

            @Override
            public void onActivityStarted(Activity a) {
                started++;
                if (started == 1) notifyListeners();
            }

            @Override
            public void onActivityResumed(Activity a) {
            }

            @Override
            public void onActivityPaused(Activity a) {
            }

            @Override
            public void onActivityStopped(Activity a) {
                started = Math.max(0, started - 1);
                if (started == 0) notifyListeners();
            }

            @Override
            public void onActivitySaveInstanceState(Activity a, Bundle b) {
            }

            @Override
            public void onActivityDestroyed(Activity a) {
            }
        });
    }

    static boolean isForeground() {
        return started > 0;
    }

    static void addListener(Runnable listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    static void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private static void notifyListeners() {
        for (Runnable r : listeners) {
            try {
                r.run();
            } catch (Exception ignored) {
            }
        }
    }
}
