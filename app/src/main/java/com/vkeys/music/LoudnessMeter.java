package com.vkeys.music;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 离线音频分析：对已缓存的本地文件抽样估算响度增益，并找出有效首尾（去掉片头/片尾静音）。
 *
 * <p>这是"预制元数据"式的响度归一化——只在缓存落盘后算一次，播放时套一次乘法增益，
 * 绝不做在线 AGC（后者每首前几秒还在爬升，是反面教材）。分析跑在缓存线程池，
 * 只看前 20 秒 + 尾部 20 秒的抽样 PCM，代价很小；任何失败都回退到中性值，
 * 绝不抛到调用方。有效结尾用于把 crossfade 的触发点从"文件结尾"提前到"声音结束"，
 * 消除很多歌曲尾部长静音造成的过渡空档。</p>
 */
final class LoudnessMeter {
    private static final String TAG = "VKeysLoudness";
    private static final int TIMEOUT_US = 10000;
    /** 单次分析最多扫描的时长（微秒）：头 20s + 尾 20s。 */
    private static final long WINDOW_US = 20L * 1000L * 1000L;
    /** 判定"有声"的 RMS 阈值（16bit 满幅比例），低于它的视为静音。 */
    private static final double SILENCE_RMS = 0.02;
    /** 目标 RMS（16bit 满幅比例），约 -16 LUFS 的量级。 */
    private static final double TARGET_RMS = 0.18;
    /** 增益范围，保守，避免小音量歌突然爆音。 */
    private static final float MIN_GAIN = 0.75f;
    private static final float MAX_GAIN = 1.30f;
    /** 硬超时，坏解码器不能卡住缓存线程。 */
    private static final long MAX_WORK_MS = 40L * 1000L;

    private LoudnessMeter() {
    }

    static final class Analysis {
        final float gain;
        /** 有效起点（毫秒）；无静音头时为 0，分析失败为 -1。 */
        final int headMs;
        /** 有效终点（毫秒）；无静音尾时为 duration，分析失败为 -1。 */
        final int tailMs;
        /** 自动 EQ 预设号（对应 AudioEffects.PRESET_*），-1 表示无画像、用手动预设。 */
        final int autoEq;

        Analysis(float gain, int headMs, int tailMs, int autoEq) {
            this.gain = gain;
            this.headMs = headMs;
            this.tailMs = tailMs;
            this.autoEq = autoEq;
        }

        static Analysis neutral() {
            return new Analysis(1f, -1, -1, -1);
        }
    }

    /**
     * 轻量声学画像：用一个单极点低通把 PCM 拆成"低频分量"和"高频残差"，
     * 两者能量比反映低频/高频占比，据此近似判断曲风明暗。O(n) 无 FFT，代价可忽略。
     * 返回值是可直接用的 AudioEffects 预设号。
     */
    private static int autoEqPreset(double lowEnergy, double highEnergy, double totalEnergy) {
        if (totalEnergy <= 0) return -1;
        double bass = lowEnergy / totalEnergy;   // 低频占比：越大越"重低音"
        double bright = highEnergy / totalEnergy; // 高频残差：越大越"亮"
        // 阈值偏保守：只有特征明显时才自动切 preset，否则返回 -1（保持中性/手动）。
        if (bass > 0.55 && bright < 0.18) return 7;   // 低音增强（电子/嘻哈/重摇滚）
        if (bright > 0.30 && bass < 0.40) return 5;   // 人声/古典——中高频清晰
        if (bright > 0.24) return 4;                   // 古典——偏亮
        if (bass > 0.48) return 2;                     // 摇滚——低频较重
        return -1;                                     // 均衡，交给手动/默认
    }

    static Analysis analyze(File file) {
        if (file == null || !file.isFile() || file.length() <= 0) return Analysis.neutral();
        MediaExtractor extractor = null;
        MediaCodec decoder = null;
        try {
            extractor = new MediaExtractor();
            extractor.setDataSource(file.getAbsolutePath());
            int track = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    format = f;
                    break;
                }
            }
            if (track < 0 || format == null) return Analysis.neutral();
            extractor.selectTrack(track);
            String mime = format.getString(MediaFormat.KEY_MIME);
            int sampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            if (sampleRate <= 0) sampleRate = 44100;
            if (channels <= 0 || channels > 2) return Analysis.neutral();

            long durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0L;

            decoder = MediaCodec.createDecoderByType(mime);
            MediaFormat decFormat = MediaFormat.createAudioFormat(mime, sampleRate, channels);
            decoder.configure(decFormat, null, null, 0);
            decoder.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            final long deadline = SystemClock.elapsedRealtime() + MAX_WORK_MS;
            double sumSquares = 0;
            long samples = 0;
            long firstSoundUs = -1;
            long lastSoundUs = -1;
            // 单极点低通：把信号拆成低频与高频残差，用于粗略曲风画像。
            double lowState = 0;
            double lowEnergy = 0;
            double highEnergy = 0;
            final double LOW_A = 0.05;

            while (!outputDone) {
                if (SystemClock.elapsedRealtime() > deadline) break;
                if (!inputDone) {
                    int inIdx = decoder.dequeueInputBuffer(TIMEOUT_US);
                    if (inIdx >= 0) {
                        ByteBuffer buf = decoder.getInputBuffer(inIdx);
                        int size = buf == null ? -1 : extractor.readSampleData(buf, 0);
                        if (size < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int outIdx = decoder.dequeueOutputBuffer(info, TIMEOUT_US);
                if (outIdx >= 0) {
                    long pts = info.presentationTimeUs;
                    boolean inHead = pts <= WINDOW_US;
                    boolean inTail = durationUs > 0 && pts >= durationUs - WINDOW_US;
                    if (info.size > 0 && (inHead || inTail || durationUs <= 0)) {
                        ByteBuffer pcm = decoder.getOutputBuffer(outIdx);
                        if (pcm != null) {
                            pcm.position(info.offset);
                            pcm.limit(info.offset + info.size);
                            // S16LE: every 2 bytes is a sample; stride 4 to keep it cheap.
                            int pcmSamples = info.size / 2;
                            double localPeak = 0;
                            for (int i = 0; i + 1 < info.size; i += 4) {
                                int s = (short) ((pcm.get(i) & 0xFF) | (pcm.get(i + 1) << 8));
                                double norm = s / 32768.0;
                                sumSquares += norm * norm;
                                samples++;
                                double a = Math.abs(norm);
                                if (a > localPeak) localPeak = a;
                                // 低通分离低频/高频能量（只在头尾窗口内向，代价极低）。
                                lowState += LOW_A * (norm - lowState);
                                double residual = norm - lowState;
                                lowEnergy += lowState * lowState;
                                highEnergy += residual * residual;
                            }
                            // Sample-level onset/offset tracking across the whole stream.
                            if (localPeak > SILENCE_RMS) {
                                if (firstSoundUs < 0) firstSoundUs = pts;
                                lastSoundUs = Math.max(lastSoundUs,
                                        pts + (long) pcmSamples * 1_000_000L / sampleRate / channels);
                            }
                        }
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    decoder.releaseOutputBuffer(outIdx, false);
                    if (eos) outputDone = true;
                }
            }

            float gain = 1f;
            if (samples > 0) {
                double rms = Math.sqrt(sumSquares / samples);
                if (rms > 0.0005) {
                    double g = TARGET_RMS / rms;
                    if (g < MIN_GAIN) g = MIN_GAIN;
                    if (g > MAX_GAIN) g = MAX_GAIN;
                    gain = (float) g;
                }
            }
            int head = firstSoundUs >= 0 ? (int) (firstSoundUs / 1000L) : 0;
            int tail = lastSoundUs >= 0 ? (int) (lastSoundUs / 1000L) : -1;
            if (durationUs > 0 && tail > durationUs / 1000L) tail = (int) (durationUs / 1000L);
            int autoEq = autoEqPreset(lowEnergy, highEnergy, sumSquares);
            Log.i(TAG, "analyzed " + file.getName() + " gain=" + String.format("%.2f", gain)
                    + " head=" + head + "ms tail=" + tail + "ms autoEq=" + autoEq);
            return new Analysis(gain, head, tail, autoEq);
        } catch (Throwable t) {
            Log.w(TAG, "analysis failed for " + file.getName() + ": " + t);
            return Analysis.neutral();
        } finally {
            try {
                if (decoder != null) decoder.stop();
            } catch (Exception ignored) {
            }
            try {
                if (decoder != null) decoder.release();
            } catch (Exception ignored) {
            }
            try {
                if (extractor != null) extractor.release();
            } catch (Exception ignored) {
            }
        }
    }
}
