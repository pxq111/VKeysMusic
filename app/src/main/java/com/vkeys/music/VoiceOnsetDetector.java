package com.vkeys.music;

import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Ensemble voice-onset detection for lyric alignment.
 *
 * <p>A non-original stream (video upload, cover, live version) usually starts with an intro,
 * a spoken intro or silence, so the LRC timeline — which is anchored to the studio recording —
 * drifts from the first vocal line onward. This class finds where the first voice actually
 * starts and the service shifts the lyric timestamps by that difference.</p>
 *
 * <p>Three independent detectors run over the same decoded head (mono 16 kHz PCM):</p>
 * <ol>
 *   <li><b>Energy + zero-crossing rate</b>: short-time RMS has to stay above an adaptive noise
 *       floor while the ZCR is in the voiced range, for a sustained onset.</li>
 *   <li><b>Vocal band energy</b>: the 300 Hz-3 kHz band (where the voice fundamentals and
 *       formants live) is isolated with a Goertzel bank and its onset compared with the
 *       full-band level, so a bass beat or a hiss does not count as singing.</li>
 *   <li><b>Pitch / periodicity VAD</b>: a frame is voiced when it shows a strong normalised
 *       autocorrelation peak in the pitch range, i.e. the periodic structure of speech/vocals
 *       rather than broadband music transients.</li>
 * </ol>
 *
 * <p>Voting: any two onsets within {@link #PAIR_MS} are averaged; otherwise the median keeps
 * the majority view and rejects one outlier; when the spread is wider than
 * {@link #GIVE_UP_MS} nothing is aligned and manual adjustment remains.</p>
 */
final class VoiceOnsetDetector {
    private static final String TAG = "VKeysVad";

    /** Analysis window. 30 s is long enough for any intro and short enough to stay cheap. */
    static final int WINDOW_SECONDS = 30;
    private static final int FRAME_MS = 30;
    private static final int FRAME_SIZE = PcmDecoder.TARGET_RATE * FRAME_MS / 1000;
    /** Frames that must pass before a sustained onset is accepted. */
    private static final int MIN_VOICED_FRAMES = 6;
    /** Onset clusters closer than this belong to the same event. */
    private static final long CLUSTER_MS = 400L;
    /** Two detector results closer than this are considered "the same answer". */
    static final long PAIR_MS = 300L;
    /** Results spread wider than this are unreconcilable, so alignment is abandoned. */
    static final long GIVE_UP_MS = 1000L;
    /** Below this the shift is not worth a lyric jump. */
    private static final long MIN_SHIFT_MS = 200L;

    private VoiceOnsetDetector() {
    }

    /** Outcome of the ensemble vote. */
    static final class Result {
        /** Shift to apply to every lyric timestamp, 0 when not aligned. */
        final long shiftMs;
        /** Onsets reported by each detector, in order; -1 when the detector found nothing. */
        final long[] onsets;
        final String reason;

        Result(long shiftMs, long[] onsets, String reason) {
            this.shiftMs = Math.max(0, shiftMs);
            this.onsets = onsets;
            this.reason = reason;
        }

        boolean aligned() {
            return shiftMs > 0;
        }
    }

    /**
     * Analyses a decoded head and returns the shift to apply.
     *
     * @param pcm mono 16 kHz samples
     */
    static Result analyze(short[] pcm) {
        if (pcm == null || pcm.length < FRAME_SIZE * 4) {
            return new Result(0, none(), "音频过短");
        }
        int[] energy = null;
        int[] band = null;
        int[] pitch = null;
        try {
            energy = detectEnergyZcr(pcm);
        } catch (Throwable t) {
            Log.w(TAG, "energy detector failed", t);
        }
        try {
            band = detectVocalBand(pcm);
        } catch (Throwable t) {
            Log.w(TAG, "band detector failed", t);
        }
        try {
            pitch = detectPitchVad(pcm);
        } catch (Throwable t) {
            Log.w(TAG, "pitch detector failed", t);
        }
        long[] onsets = new long[]{firstOf(energy), firstOf(band), firstOf(pitch)};
        Log.i(TAG, "onsets energy=" + onsets[0] + " band=" + onsets[1] + " pitch=" + onsets[2]);
        return vote(onsets);
    }

    private static long[] none() {
        return new long[]{-1, -1, -1};
    }

    private static long firstOf(int[] clusters) {
        return clusters == null || clusters.length == 0 ? -1 : clusters[0];
    }

    // ---------------------------------------------------------------- voting

    static Result vote(long[] onsets) {
        List<Long> found = new ArrayList<>();
        for (long onset : onsets) {
            if (onset >= 0) found.add(onset);
        }
        if (found.size() < 2) {
            return new Result(0, onsets, "可用的检测结果不足两个");
        }
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (long onset : found) {
            min = Math.min(min, onset);
            max = Math.max(max, onset);
        }
        if (max - min > GIVE_UP_MS) {
            return new Result(0, onsets, "三路结果分歧过大(" + min + "~" + max + "ms)");
        }
        // Any agreeing pair wins: it is the strongest evidence available.
        for (int i = 0; i < found.size(); i++) {
            for (int j = i + 1; j < found.size(); j++) {
                long a = found.get(i);
                long b = found.get(j);
                if (Math.abs(a - b) < PAIR_MS) {
                    return new Result((a + b) / 2, onsets, "两路一致");
                }
            }
        }
        if (found.size() == 3) {
            long[] sorted = new long[]{found.get(0), found.get(1), found.get(2)};
            Arrays.sort(sorted);
            return new Result(sorted[1], onsets, "中位数剔除离群值");
        }
        return new Result(0, onsets, "两路结果相差过大");
    }

    /** Rejects shifts too small to matter, so the lyrics do not jitter for nothing. */
    static long shiftFrom(Result result) {
        if (result == null || !result.aligned()) return 0;
        return Math.abs(result.shiftMs) < MIN_SHIFT_MS ? 0 : result.shiftMs;
    }

    // ------------------------------------------------------- detector 1: energy

    private static int[] detectEnergyZcr(short[] pcm) {
        int frames = pcm.length / FRAME_SIZE;
        if (frames == 0) return new int[0];
        double[] rms = new double[frames];
        double[] zcr = new double[frames];
        for (int f = 0; f < frames; f++) {
            int base = f * FRAME_SIZE;
            double sum = 0;
            int crossings = 0;
            short prev = pcm[base];
            for (int i = 0; i < FRAME_SIZE; i++) {
                short s = pcm[base + i];
                sum += (double) s * s;
                if ((s >= 0) != (prev >= 0)) crossings++;
                prev = s;
            }
            rms[f] = Math.sqrt(sum / FRAME_SIZE);
            zcr[f] = (double) crossings / FRAME_SIZE;
        }
        double floor = percentile(rms, 0.15);
        double peak = percentile(rms, 0.95);
        // Adaptive threshold: never sparks on rumble, never misses a quiet vocal.
        double threshold = Math.max(floor * 2.5, peak * 0.25);
        if (threshold <= 0) return new int[0];
        List<Long> onsets = new ArrayList<>();
        int voiced = 0;
        for (int f = 0; f < frames; f++) {
            boolean loud = rms[f] > threshold;
            // Voiced speech sits roughly in 0.02..0.30 zero crossings per sample; a hiss or a
            // pure tone falls outside that band.
            boolean voicedRate = zcr[f] > 0.02 && zcr[f] < 0.30;
            if (loud && voicedRate) {
                voiced++;
                if (voiced == MIN_VOICED_FRAMES) onsets.add((long) (f + 1 - voiced) * FRAME_MS);
            } else {
                voiced = 0;
            }
        }
        return cluster(onsets);
    }

    // -------------------------------------------------- detector 2: vocal band

    private static int[] detectVocalBand(short[] pcm) {
        int frames = pcm.length / FRAME_SIZE;
        if (frames == 0) return new int[0];
        // Goertzel probes spread over the 300-3000 Hz range.
        double[] freqs = new double[12];
        for (int i = 0; i < freqs.length; i++) freqs[i] = 300 + i * (2700.0 / (freqs.length - 1));
        double[] bandEnergy = new double[frames];
        double[] fullEnergy = new double[frames];
        for (int f = 0; f < frames; f++) {
            int base = f * FRAME_SIZE;
            double total = 0;
            for (int i = 0; i < FRAME_SIZE; i++) {
                double s = pcm[base + i];
                total += s * s;
            }
            fullEnergy[f] = total;
            // 30 ms frames at 30 ms hops overlap enough that skipping every other frame still
            // resolves the first vocal line to well under the 300 ms vote window.
            if (f % 2 == 1) {
                bandEnergy[f] = f > 0 ? bandEnergy[f - 1] : 0;
                continue;
            }
            double bandScore = 0;
            for (double freq : freqs) {
                bandScore += goertzel(pcm, base, FRAME_SIZE, freq);
            }
            bandEnergy[f] = bandScore;
        }
        double floor = percentile(bandEnergy, 0.15);
        double peak = percentile(bandEnergy, 0.95);
        double threshold = Math.max(floor * 3.0, peak * 0.3);
        if (threshold <= 0) return new int[0];
        List<Long> onsets = new ArrayList<>();
        int voiced = 0;
        for (int f = 0; f < frames; f++) {
            // The band must carry a meaningful share of the spectrum, which is what separates a
            // voice from a kick drum whose energy sits far below 300 Hz.
            boolean bandRising = bandEnergy[f] > threshold;
            double ratio = fullEnergy[f] > 0 ? bandEnergy[f] / fullEnergy[f] : 0;
            boolean vocalLike = ratio > 0.05;
            if (bandRising && vocalLike) {
                voiced++;
                if (voiced == MIN_VOICED_FRAMES) onsets.add((long) (f + 1 - voiced) * FRAME_MS);
            } else {
                voiced = 0;
            }
        }
        return cluster(onsets);
    }

    /** Normalised power at one frequency over a frame. */
    private static double goertzel(short[] pcm, int offset, int length, double freq) {
        double omega = 2 * Math.PI * freq / PcmDecoder.TARGET_RATE;
        double coeff = 2 * Math.cos(omega);
        double s0 = 0;
        double s1 = 0;
        double s2 = 0;
        for (int i = 0; i < length; i++) {
            s0 = pcm[offset + i] + coeff * s1 - s2;
            s2 = s1;
            s1 = s0;
        }
        double power = s1 * s1 + s2 * s2 - coeff * s1 * s2;
        return power / (double) length / (double) length;
    }

    // ---------------------------------------- detector 3: periodicity VAD

    private static int[] detectPitchVad(short[] pcm) {
        int frames = pcm.length / FRAME_SIZE;
        if (frames == 0) return new int[0];
        // Pitch search range for vocals: 70-400 Hz.
        int minLag = PcmDecoder.TARGET_RATE / 400;
        int maxLag = PcmDecoder.TARGET_RATE / 70;
        List<Long> onsets = new ArrayList<>();
        int voiced = 0;
        for (int f = 0; f < frames; f++) {
            int base = f * FRAME_SIZE;
            boolean voicedFrame = isVoicedFrame(pcm, base, minLag, maxLag);
            if (voicedFrame) {
                voiced++;
                if (voiced == MIN_VOICED_FRAMES) onsets.add((long) (f + 1 - voiced) * FRAME_MS);
            } else {
                voiced = 0;
            }
        }
        return cluster(onsets);
    }

    /**
     * Periodic test: normalised autocorrelation has a clear peak in the pitch range and the
     * frame carries enough energy to be anything but silence.
     */
    private static boolean isVoicedFrame(short[] pcm, int base, int minLag, int maxLag) {
        double energy = 0;
        for (int i = 0; i < FRAME_SIZE; i++) {
            double s = pcm[base + i];
            energy += s * s;
        }
        if (energy < 1e5) return false;
        double best = 0;
        // Decimate the correlation by 2: halves the work and is well within pitch resolution,
        // which only needs to separate "voice-like periodicity" from noise.
        final int step = 2;
        int usable = FRAME_SIZE - maxLag;
        if (usable <= 0) return false;
        for (int lag = minLag; lag <= maxLag; lag++) {
            double corr = 0;
            double norm = 0;
            for (int i = 0; i < usable; i += step) {
                double a = pcm[base + i];
                double b = pcm[base + i + lag];
                corr += a * b;
                norm += a * a + b * b;
            }
            if (norm > 0) {
                double value = 2 * corr / norm;
                if (value > best) best = value;
            }
        }
        // 0.4 is the usual voicing threshold: broadband noise rarely exceeds it.
        return best > 0.4;
    }

    // --------------------------------------------------------------- helpers

    /** Collapses detections that belong to the same onset event. Values are milliseconds. */
    private static int[] cluster(List<Long> candidates) {
        if (candidates.isEmpty()) return new int[0];
        List<Long> clustered = new ArrayList<>();
        long last = Long.MIN_VALUE;
        for (long value : candidates) {
            if (last == Long.MIN_VALUE || value - last > CLUSTER_MS) {
                clustered.add(value);
            }
            last = value;
        }
        int[] out = new int[clustered.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = (int) Math.min(Integer.MAX_VALUE, clustered.get(i));
        }
        return out;
    }

    private static double percentile(double[] values, double p) {
        if (values.length == 0) return 0;
        double[] copy = values.clone();
        Arrays.sort(copy);
        int index = (int) Math.round(p * (copy.length - 1));
        index = Math.max(0, Math.min(copy.length - 1, index));
        return copy[index];
    }
}
