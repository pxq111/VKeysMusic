package com.vkeys.music;

import android.app.Application;

/**
 * Process-wide initialisation.
 *
 * <p>{@link ImageLoader} keeps its decoded covers in a static memory cache plus a disk cache, and
 * the disk half needs an application context to know where to write. That context used to be
 * attached only by {@code DiscoverActivity}, so every other screen (home, player, search, mine)
 * silently ran without the disk layer and lost its covers on the next restart. Doing it here means
 * it is always set, for every entry point, including a service-only start.</p>
 */
public class VKeysApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // 主题模式是应用级状态：首次启动默认进入夜间液态玻璃色板（API 31+ 生效）。
        if (PrivacyPolicy.isAgreed(this)) DiagLog.init(this);
        Appearance.applyThemeMode(this);
        ImageLoader.attachContext(this);
        Foreground.register(this);
        // 主题色全局生效：每个页面回到前台时把写死默认蓝的控件改成用户选的主题色。
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) { }
            @Override public void onActivityStarted(android.app.Activity a) { }
            @Override public void onActivityResumed(android.app.Activity a) {
                AccentSkin.apply(a);
                Updater.onActivityResumed(a);
            }
            @Override public void onActivityPaused(android.app.Activity a) {
                Updater.onActivityPaused(a);
            }
            @Override public void onActivityStopped(android.app.Activity a) { }
            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) { }
            @Override public void onActivityDestroyed(android.app.Activity a) { }
        });
    }
}
