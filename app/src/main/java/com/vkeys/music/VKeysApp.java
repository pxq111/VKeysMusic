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
        Appearance.applyThemeMode(this);
        ImageLoader.attachContext(this);
        Foreground.register(this);
    }
}
