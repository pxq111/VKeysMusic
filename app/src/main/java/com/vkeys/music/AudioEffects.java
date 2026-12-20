package com.vkeys.music;

import android.content.Context;
import android.media.AudioManager;
import android.media.audiofx.Equalizer;
import android.util.Log;

/**
 * 平台自带的图形均衡器封装（不引入任何第三方库）。
 *
 * <p>关键点：应用内所有 {@link android.media.MediaPlayer} —— 包括正在播放的、缓存替代的、
 * 交叉淡出的、以及预热的 —— 都设置成同一个共享 audio session id。这样只需要一个
 * {@link Equalizer} 实例挂到这个 session，就能对所有播放器生效；切歌/预热重建播放器时
 * EQ 不会丢失，也不用反复创建效果器。</p>
 *
 * <p>预设用 5 个频段的增益（dB），按系统报告的实际频段中心频率落位；设备频段数不足时
 * 按最接近的频段套用。任何平台不支持 / 创建失败都降级为"关闭"，绝不影响播放。</p>
 */
final class AudioEffects {
    private static final String TAG = "VKeysEqualizer";
    private static final String PREFS = "audio_fx";
    private static final String KEY_PRESET = "eq_preset";
    private static final String KEY_AUTO = "eq_auto";
    /** 0 = 关闭（默认，不创建效果器，零副作用）。 */
    static final int PRESET_OFF = 0;
    /** 自动模式：按每首歌的声学画像选预设（见 LoudnessMeter.autoEqPreset）。 */
    static final int PRESET_AUTO = 8;

    /** 预设名，与下面 gain 表一一对应。 */
    static final String[] PRESET_NAMES = {
            "关闭", "流行", "摇滚", "爵士", "古典", "人声", "电子", "低音增强"
    };
    /** 每个预设 5 段增益（dB），从低频到高频。OFF 不用。 */
    private static final short[][] PRESET_GAINS = {
            {0, 0, 0, 0, 0},          // 关闭
            {3, 1, 0, 2, 3},          // 流行：轻抬高低两端
            {5, 2, -1, 2, 5},         // 摇滚：V 形
            {2, 0, 1, 2, 2},          // 爵士：温和
            {3, 1, 0, 1, 2},          // 古典：平直偏暖
            {-1, 1, 4, 2, 0},         // 人声：抬中频
            {4, 1, -2, 3, 5},         // 电子：强高低
            {7, 4, 0, -1, -1}         // 低音增强
    };

    private static volatile AudioEffects INSTANCE;

    private final int sessionId;
    private Equalizer equalizer;
    private int preset = PRESET_OFF;

    private AudioEffects(int sessionId) {
        this.sessionId = sessionId;
    }

    /** 生成一个所有播放器共用的 audio session id（服务 onCreate 调用一次）。 */
    static int newSharedSessionId(Context context) {
        if (context == null) return 0;
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) return am.generateAudioSessionId();
        } catch (Exception e) {
            Log.w(TAG, "generateAudioSessionId failed: " + e.getMessage());
        }
        return 0;
    }

    static int loadPreset(Context context) {
        if (context == null) return PRESET_OFF;
        int p = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_PRESET, PRESET_OFF);
        return (p >= 0 && p < PRESET_NAMES.length) ? p : PRESET_OFF;
    }

    static void savePreset(Context context, int preset) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_PRESET, preset).apply();
    }

    /** 自动 EQ 模式：按每首歌的声学画像差异化处理。默认开。 */
    static boolean isAuto(Context context) {
        if (context == null) return true;
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO, true);
    }

    static void setAuto(Context context, boolean on) {
        if (context == null) return;
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_AUTO, on).apply();
    }

    /** 取得单例；sessionId 为 0（生成失败）时返回 null，EQ 功能静默不可用。 */
    static AudioEffects get(int sessionId) {
        if (sessionId == 0) return null;
        AudioEffects local = INSTANCE;
        if (local == null) {
            synchronized (AudioEffects.class) {
                local = INSTANCE;
                if (local == null) local = new AudioEffects(sessionId);
                INSTANCE = local;
            }
        }
        return local;
    }

    /** 应用预设；关闭时释放效果器，完全不占用音频处理。 */
    void applyPreset(int which) {
        if (which < 0 || which >= PRESET_NAMES.length) which = PRESET_OFF;
        this.preset = which;
        if (which == PRESET_OFF) {
            releaseEqualizer();
            return;
        }
        try {
            if (equalizer == null) {
                equalizer = new Equalizer(0, sessionId);
                equalizer.setEnabled(true);
            }
            short[] gains = mapGains(equalizer.getNumberOfBands(), PRESET_GAINS[which]);
            for (short band = 0; band < gains.length; band++) {
                equalizer.setBandLevel(band, gains[band]);
            }
            Log.i(TAG, "EQ preset=" + PRESET_NAMES[which] + " bands=" + gains.length);
        } catch (Throwable t) {
            Log.w(TAG, "Equalizer apply failed: " + t);
            releaseEqualizer();
        }
    }

    int currentPreset() {
        return preset;
    }

    /** 把 5 段预设映射到设备实际频段数：少则取前 N，多则后段补最接近的值。 */
    private static short[] mapGains(short bands, short[] five) {
        int n = bands > 0 ? bands : 5;
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            int src = (int) Math.round(i * 4.0 / Math.max(1, n - 1));
            if (src < 0) src = 0;
            if (src > 4) src = 4;
            out[i] = five[src];
        }
        return out;
    }

    private void releaseEqualizer() {
        if (equalizer != null) {
            try {
                equalizer.setEnabled(false);
                equalizer.release();
            } catch (Exception ignored) {
            }
            equalizer = null;
        }
    }

    /** 服务销毁时调用。 */
    void release() {
        releaseEqualizer();
        INSTANCE = null;
    }
}
