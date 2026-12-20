package com.vkeys.music;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 当日 AI 专属推荐的自动触发：当天还没生成过推荐、且已登录豆包时，App 打开后自动后台跑一次。
 *
 * <p>设计约束：</p>
 * <ul>
 *   <li>只在首页 MainActivity 触发；使用它的 Activity context 建隐藏 WebView（豆包需要）。</li>
 *   <li>若 {@link DoubaoBackground#isBusy()}（用户正在 AI 页手动请求）则跳过，绝不打断。</li>
 *   <li>每天最多一次，以 {@link AiRecommender#generatedToday} 为准；失败不标记，允许当天重试。</li>
 *   <li>结果落库到 {@link AiLibraryStore}，与手动点击走的是同一份数据，首页 AI 卡片刷新即可见。</li>
 * </ul>
 */
final class AiAutoPusher {
    private static final String TAG = "VKeysAiAuto";
    private static final long START_DELAY_MS = 4000L;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    /** 进程内只自动推一次，避免 Activity 重建重复触发。 */
    private static boolean attemptedThisProcess = false;

    private AiAutoPusher() {
    }

    static void maybePush(final Activity activity) {
        if (activity == null || attemptedThisProcess) return;
        UI.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (!DoubaoBackground.get().hasSession()) {
                Log.i(TAG, "skip: not logged in");
                return;
            }
            if (DoubaoBackground.get().isBusy()) {
                Log.i(TAG, "skip: a run is already active");
                return;
            }
            if (AiRecommender.generatedToday(activity)) {
                Log.i(TAG, "skip: generated today already");
                return;
            }
            attemptedThisProcess = true;
            String prompt = new StringBuilder(AiRecommender.buildPrompt(
                    AiRecommender.taste(activity)))
                    .append('\n').append(DoubaoPrompt.OUTPUT_CONTRACT).toString();
            Log.i(TAG, "auto AI recommendation starting");
            DoubaoBackground.get().ask(activity, prompt, new DoubaoBackground.Callback() {
                @Override
                public void onStage(String stage) {
                    // 后台静默进行，不打搅用户。
                }

                @Override
                public void onResult(DoubaoBackground.Outcome outcome) {
                    if (!outcome.ok || outcome.songs.isEmpty()) {
                        Log.i(TAG, "auto AI failed: " + outcome.message);
                        return; // 失败不标记，下次冷启动可重试
                    }
                    List<Song> filtered = new ArrayList<>();
                    for (Song song : outcome.songs) {
                        if (isPlaceholder(song)) continue;
                        filtered.add(song);
                    }
                    if (filtered.isEmpty()) {
                        Log.i(TAG, "auto AI returned only placeholders");
                        return;
                    }
                    AiRecommender.Result result = new AiRecommender.Result(
                            filtered, AiRecommender.SOURCE_AI,
                            "AI 助手为你挑了 " + filtered.size() + " 首（每日自动推荐）");
                    AiRecommender.save(activity, result);
                    // 通知首页刷新 AI 卡片（用户可能正停在首页）。
                    try {
                        activity.sendBroadcast(new android.content.Intent(
                                MainActivity.ACTION_AI_RECOMMENDATION_READY)
                                .setPackage(activity.getPackageName()));
                    } catch (Exception ignored) {
                    }
                    Log.i(TAG, "auto AI saved " + filtered.size() + " songs");
                }
            });
        }, START_DELAY_MS);
    }

    /** Same guard as AiActivity: never persist the schema template as a real song. */
    private static boolean isPlaceholder(Song song) {
        if (song == null) return true;
        String title = song.title == null ? "" : song.title.trim();
        String artist = song.artist == null ? "" : song.artist.trim();
        return "歌名".equals(title) || "歌曲".equals(title) || "歌手".equals(artist)
                || "title".equalsIgnoreCase(title) || "artist".equalsIgnoreCase(artist);
    }
}
