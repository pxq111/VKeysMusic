package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Random;

/**
 * 冷启动开屏：从内置的 12 张图里随机挑一张铺满屏幕，底部配一句随机诗句，停留约 1 秒后淡入首页。
 * 停留期间在后台做启动预加载（本地流代理、B 站指纹、热歌榜数据），让首页首屏更快。
 */
public class SplashActivity extends Activity {

    private static final long HOLD_MS = 1050L;

    private static final int[] IMAGES = {
            R.drawable.splash_01, R.drawable.splash_02, R.drawable.splash_03,
            R.drawable.splash_04, R.drawable.splash_05, R.drawable.splash_06,
            R.drawable.splash_07, R.drawable.splash_08, R.drawable.splash_09,
            R.drawable.splash_10, R.drawable.splash_11, R.drawable.splash_12
    };

    private static final String[] POEMS = {
            "夜色温柔，晚风替我把歌单翻到下一页。",
            "耳机一戴，人间值得。",
            "愿你在旋律里，遇见另一个自己。",
            "山有木兮木有枝，心悦君兮君不知。",
            "人生若只如初见，何事秋风悲画扇。",
            "海上月是天上月，眼前人是心上人。",
            "晚来天欲雪，能饮一杯无。",
            "春风十里，不如你。",
            "今夜偏知春气暖，虫声新透绿窗纱。",
            "愿你遍历山河，仍觉人间值得。",
            "凡是过往，皆为序章。",
            "万物皆有裂痕，那是光照进来的地方。",
            "愿有岁月可回首，且以深情共白头。",
            "落霞与孤鹜齐飞，秋水共长天一色。",
            "长夜漫漫，幸好有歌。",
            "此曲只应天上有，人间能得几回闻。"
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean navigated = false;

    private final Runnable goHome = this::openHome;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);

        Random random = new Random();
        ImageView image = findViewById(R.id.splashImage);
        image.setImageResource(IMAGES[random.nextInt(IMAGES.length)]);
        TextView poem = findViewById(R.id.splashPoem);
        poem.setText(POEMS[random.nextInt(POEMS.length)]);
        TextView brand = findViewById(R.id.splashBrand);

        // 图片轻微推近 + 淡入，诗句自下浮出，整体约 1 秒。
        float density = getResources().getDisplayMetrics().density;
        image.setAlpha(0f);
        image.setScaleX(1.08f);
        image.setScaleY(1.08f);
        image.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(900L).setInterpolator(new DecelerateInterpolator(1.6f)).start();

        poem.setAlpha(0f);
        poem.setTranslationY(12f * density);
        poem.animate().alpha(1f).translationY(0f).setStartDelay(180L)
                .setDuration(420L).setInterpolator(new DecelerateInterpolator()).start();

        brand.setAlpha(0f);
        brand.animate().alpha(1f).setStartDelay(320L).setDuration(360L).start();

        preload();
        handler.postDelayed(goHome, HOLD_MS);
    }

    /** 开屏期间顺手预热：本地流代理、B 站指纹、热歌榜缓存。失败静默。 */
    private void preload() {
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            try {
                LocalStreamProxy.get().start();
            } catch (Throwable ignored) {
            }
            try {
                BiliCookieStore.cookieHeader(app);
            } catch (Throwable ignored) {
            }
            try {
                ChartService.hotSongs();
            } catch (Throwable ignored) {
            }
        }, "vkeys-splash-preload").start();
    }

    private void openHome() {
        if (navigated || isFinishing() || isDestroyed()) return;
        navigated = true;
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override
    public void onBackPressed() {
        // 开屏不响应返回，避免停在空白页。
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(goHome);
        super.onDestroy();
    }
}
