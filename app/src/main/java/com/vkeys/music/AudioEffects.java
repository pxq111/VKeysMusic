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
    private static final String KEY_CUSTOM_GAINS = "eq_custom_gains";
    private static final String KEY_BT_MEMORY = "eq_bt_memory";
    private static final String KEY_DEVICE_PROFILES = "eq_device_profiles";
    /** 0 = 关闭（默认，不创建效果器，零副作用）。 */
    static final int PRESET_OFF = 0;
    /** 自动模式：按每首歌的声学画像选预设（见 LoudnessMeter.autoEqPreset）。 */
    static final int PRESET_AUTO = 8;
    /** 手动自定义多段 EQ（5 段 dB 值存 SharedPreferences）。 */
    static final int PRESET_CUSTOM = 9;
    static final String[] CUSTOM_LABELS = {"60Hz", "250Hz", "1kHz", "4kHz", "12kHz"};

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
    /** 自定义 5 段 dB 增益（在 mapGains 里统一乘 100 转成毫贝）。 */
    private short[] customFive = {0, 0, 0, 0, 0};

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
        if (p == PRESET_CUSTOM) return PRESET_CUSTOM;
        return (p >= 0 && p < PRESET_NAMES.length) ? p : PRESET_OFF;
    }

    static void savePreset(Context context, int preset) {
        if (context == null) return;
        if (preset < 0 || (preset >= PRESET_NAMES.length && preset != PRESET_CUSTOM)) preset = PRESET_OFF;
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

    /** 应用预设；关闭时释放效果器，完全不占用音频处理。注意 setBandLevel 单位是毫贝（dB*100）。 */
    void applyPreset(int which) {
        if (which < 0 || (which >= PRESET_NAMES.length && which != PRESET_CUSTOM)) which = PRESET_OFF;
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
            short[] five = (which == PRESET_CUSTOM) ? customFive : PRESET_GAINS[which];
            short[] gains = mapGains(equalizer, five);
            for (short band = 0; band < gains.length; band++) {
                equalizer.setBandLevel(band, gains[band]);
            }
            Log.i(TAG, "EQ preset=" + (which == PRESET_CUSTOM ? "自定义" : PRESET_NAMES[which])
                    + " bands=" + gains.length + " firstMb=" + gains[0]);
        } catch (Throwable t) {
            Log.w(TAG, "Equalizer apply failed: " + t);
            releaseEqualizer();
        }
    }

    /** 实时设置自定义 5 段 dB 增益；当前正用自定义模式时立即生效。 */
    void setCustomGains(int[] dbs) {
        short[] arr = new short[5];
        for (int i = 0; i < 5; i++) {
            int v = (dbs != null && i < dbs.length) ? dbs[i] : 0;
            arr[i] = (short) Math.max(-12, Math.min(12, v));
        }
        customFive = arr;
        if (preset == PRESET_CUSTOM) applyPreset(PRESET_CUSTOM);
    }

    static int[] loadCustomGains(Context context) {
        String raw = context == null ? "" : context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CUSTOM_GAINS, "0,0,0,0,0");
        int[] out = new int[5];
        try {
            String[] parts = raw.split(",");
            for (int i = 0; i < 5 && i < parts.length; i++) {
                out[i] = Math.max(-12, Math.min(12, Integer.parseInt(parts[i].trim())));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static void saveCustomGains(Context context, int[] dbs) {
        if (context == null || dbs == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            if (i > 0) sb.append(',');
            sb.append(i < dbs.length ? Math.max(-12, Math.min(12, dbs[i])) : 0);
        }
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_CUSTOM_GAINS, sb.toString()).apply();
    }

    int currentPreset() {
        return preset;
    }

    /** 把 5 段预设映射到设备实际频段数：少则取前 N，多则后段补最接近的值。 */
    private static short[] mapGains(Equalizer eq, short[] five) {
        int n = eq.getNumberOfBands() > 0 ? eq.getNumberOfBands() : 5;
        short[] out = new short[n];
        int minMb = 0, maxMb = 1500;
        try {
            short[] range = eq.getBandLevelRange();
            if (range != null && range.length >= 2) { minMb = range[0]; maxMb = range[1]; }
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < n; i++) {
            int src = n <= 1 ? 2 : (int) Math.round(i * 4.0 / (n - 1));
            if (src < 0) src = 0;
            if (src > 4) src = 4;
            int mb = five[src] * 100; // dB -> 毫贝
            mb = Math.max(minMb, Math.min(maxMb, mb));
            out[i] = (short) mb;
        }
        return out;
    }

    // ---------------- 按输出设备（蓝牙/有线耳机/扬声器）记忆音效 ----------------

    static boolean isDeviceMemoryEnabled(Context context) {
        if (context == null) return false;
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BT_MEMORY, false);
    }

    static void setDeviceMemoryEnabled(Context context, boolean on) {
        if (context == null) return;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_BT_MEMORY, on).apply();
    }

    static String currentOutputDeviceName(Context context) {
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return "扬声器";
            for (android.media.AudioDeviceInfo info : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                int t = info.getType();
                if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) {
                    return String.valueOf(info.getProductName());
                }
            }
        } catch (Exception ignored) {
        }
        return "扬声器";
    }

    private static String deviceKey(Context context) {
        String name = currentOutputDeviceName(context);
        boolean external = !"扬声器".equals(name);
        return (external ? "ext:" : "spk:") + name;
    }

    /** 若开启了设备记忆且当前输出设备有保存记录，套用并把偏好同步回全局（界面摘要保持一致）。 */
    static boolean applySavedDeviceProfile(Context context, AudioEffects fx) {
        if (context == null || fx == null || !isDeviceMemoryEnabled(context)) return false;
        try {
            String all = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_DEVICE_PROFILES, "{}");
            org.json.JSONObject obj = new org.json.JSONObject(all).optJSONObject(deviceKey(context));
            if (obj == null) return false;
            boolean auto = obj.optBoolean("auto", false);
            int preset = obj.optInt("preset", PRESET_OFF);
            setAuto(context, auto);
            savePreset(context, preset);
            if (obj.has("gains")) {
                String[] parts = obj.optString("gains").split(",");
                int[] g = new int[5];
                for (int i = 0; i < 5 && i < parts.length; i++) g[i] = Integer.parseInt(parts[i].trim());
                saveCustomGains(context, g);
                fx.setCustomGains(g);
            }
            fx.applyPreset(preset);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 用户手动改音效后调用：若开启了设备记忆，把当前音效记到当前输出设备名下。 */
    static void saveDeviceProfile(Context context) {
        if (context == null || !isDeviceMemoryEnabled(context)) return;
        try {
            String all = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_DEVICE_PROFILES, "{}");
            org.json.JSONObject root = new org.json.JSONObject(all);
            org.json.JSONObject item = new org.json.JSONObject();
            item.put("auto", isAuto(context));
            item.put("preset", loadPreset(context));
            StringBuilder gs = new StringBuilder();
            int[] g = loadCustomGains(context);
            for (int i = 0; i < 5; i++) { if (i > 0) gs.append(','); gs.append(g[i]); }
            item.put("gains", gs.toString());
            root.put(deviceKey(context), item);
            context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DEVICE_PROFILES, root.toString()).apply();
        } catch (Exception ignored) {
        }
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
