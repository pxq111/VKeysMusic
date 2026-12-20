package com.vkeys.music;

import android.media.MediaPlayer;
import android.os.Handler;

/**
 * 音量渐变工具：把 MediaPlayer 的音量在一段时间内按曲线平滑改变。
 *
 * <p>曲线定义成 f(t)∈[0,1] 且 f(0)=0、f(1)=1，实际音量 = from + (to-from)·f(t)。
 * 交叉淡化时用 {@link #EASE_IN} 淡入、{@link #EASE_OUT} 淡出：两路音量分别是
 * sin(t·π/2) 与 cos(t·π/2)，满足 sin²+cos²=1，即等功率过渡——中点不会像线性那样掉 6dB
 * 形成一个听感上的"坑"。</p>
 *
 * <p>纯逻辑、无状态、跑在调用方给的 Handler 上，方便在任何线程复用；不持有播放器引用，
 * 所以切歌后旧的 step 回调最多给一个已 release 的播放器设音量（被 try/catch 吞掉），
 * 不会误伤新播放器。</p>
 */
final class VolumeRamp {
    private VolumeRamp() {
    }

    interface Curve {
        float at(float t);
    }

    /** 淡入曲线：sin(t·π/2)，起点慢、终点快，与 EASE_OUT 配对即等功率。 */
    static final Curve EASE_IN = t -> (float) Math.sin(t * Math.PI / 2.0);
    /** 淡出曲线：1-cos(t·π/2)，与 EASE_IN 配对时实际音量 = cos(t·π/2)。 */
    static final Curve EASE_OUT = t -> (float) (1.0 - Math.cos(t * Math.PI / 2.0));
    /** 线性曲线，用于焦点闪避这类不需要等功率的短渐变。 */
    static final Curve LINEAR = t -> t;

    /** 每帧间隔；16ms≈60fps，足够顺滑又不会把主线程压垮。 */
    private static final long FRAME_MS = 16L;

    /**
     * 在 durationMs 内把 mp 音量从 from 渐变到 to。结束时可选回调（用于 release 淡出播放器）。
     */
    static void ramp(final MediaPlayer mp, final float from, final float to,
                     final int durationMs, final Handler handler, final Curve curve,
                     final Runnable onEnd) {
        if (mp == null) {
            if (onEnd != null) onEnd.run();
            return;
        }
        if (durationMs <= 0 || handler == null) {
            set(mp, to);
            if (onEnd != null) onEnd.run();
            return;
        }
        final Curve c = curve == null ? LINEAR : curve;
        final long start = System.currentTimeMillis();
        handler.post(new Runnable() {
            @Override
            public void run() {
                float t = Math.min(1f, (System.currentTimeMillis() - start) / (float) durationMs);
                float shaped = c.at(t);
                set(mp, from + (to - from) * shaped);
                if (t < 1f) {
                    handler.postDelayed(this, FRAME_MS);
                } else if (onEnd != null) {
                    onEnd.run();
                }
            }
        });
    }

    static void set(MediaPlayer mp, float volume) {
        if (mp == null) return;
        try {
            float v = volume;
            if (v < 0f) v = 0f;
            if (v > 1f) v = 1f;
            mp.setVolume(v, v);
        } catch (Exception ignored) {
            // 播放器可能已被 release；渐变回调迟到时静默忽略即可。
        }
    }
}
