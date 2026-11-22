package com.vkeys.music;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Decodes the first N seconds of a remote audio stream to mono 16 kHz PCM using only the
 * platform codecs ({@link MediaExtractor} + {@link MediaCodec}), so no native library is added
 * to the APK.
 *
 * <p>The stream URL is the same one MediaPlayer is about to play, so the analysis is performed
 * on exactly the audio the listener hears. Decoding stops as soon as the requested window is
 * filled, which keeps the whole operation to a fraction of a second for a 30 s window.</p>
 */
final class PcmDecoder {
    /** Analysis sample rate: enough for the 300–3000 Hz band, cheap to process. */
    static final int TARGET_RATE = 16000;

    private PcmDecoder() {
    }

    /**
     * @return mono samples covering at most {@code maxSeconds} of audio, or an empty array when
     *         the stream cannot be decoded or carries no audio track
     */
    static short[] decodeHead(String url, int maxSeconds) {
        return decodeHead(url, maxSeconds, null);
    }

    /**
     * @param headers the same headers MediaPlayer uses (Bilibili and QQ CDNs reject a request
     *                without the right Referer), applied to the extractor's HTTP source
     */
    static short[] decodeHead(String url, int maxSeconds, java.util.Map<String, String> headers) {
        MediaExtractor extractor = null;
        MediaCodec decoder = null;
        try {
            extractor = new MediaExtractor();
            if (headers == null || headers.isEmpty()) {
                extractor.setDataSource(url);
            } else {
                extractor.setDataSource(url, headers);
            }
            int trackIndex = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i;
                    format = candidate;
                    break;
                }
            }
            if (trackIndex < 0 || format == null) return new short[0];
            extractor.selectTrack(trackIndex);

            int sourceRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : TARGET_RATE;
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;

            String mime = format.getString(MediaFormat.KEY_MIME);
            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(format, null, null, 0);
            decoder.start();

            final int targetSamples = TARGET_RATE * maxSeconds;
            // Reserve a little slack: resampling is done after the fact.
            short[] raw = new short[targetSamples * Math.max(1, channels) + 4096];
            int rawCount = 0;

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            while (!outputDone) {
                if (!inputDone) {
                    int inIndex = decoder.dequeueInputBuffer(10000);
                    if (inIndex >= 0) {
                        ByteBuffer inBuf = decoder.getInputBuffer(inIndex);
                        int size = inBuf == null ? -1 : extractor.readSampleData(inBuf, 0);
                        if (size < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, size,
                                    extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int outIndex = decoder.dequeueOutputBuffer(info, 10000);
                if (outIndex >= 0) {
                    if (info.size > 0) {
                        ByteBuffer outBuf = decoder.getOutputBuffer(outIndex);
                        if (outBuf != null) {
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            ShortBuffer shorts = outBuf.order(ByteOrder.LITTLE_ENDIAN)
                                    .asShortBuffer();
                            int count = shorts.remaining();
                            if (rawCount + count > raw.length) {
                                int keep = raw.length - rawCount;
                                count = Math.max(0, keep);
                            }
                            if (count > 0) {
                                shorts.get(raw, rawCount, count);
                                rawCount += count;
                            }
                        }
                    }
                    decoder.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                    // Enough audio for the whole window: no need to keep decoding.
                    if (rawCount >= targetSamples * Math.max(1, channels)) outputDone = true;
                } else if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (inputDone) break;
                }
            }
            if (rawCount == 0) return new short[0];
            return toMono16k(raw, rawCount, channels, sourceRate, targetSamples);
        } catch (Exception e) {
            android.util.Log.w("VKeysVad", "pcm decode failed: " + e);
            return new short[0];
        } finally {
            if (decoder != null) {
                try {
                    decoder.stop();
                } catch (Exception ignored) {
                }
                try {
                    decoder.release();
                } catch (Exception ignored) {
                }
            }
            if (extractor != null) {
                try {
                    extractor.release();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** Downmixes to mono and linearly resamples to {@link #TARGET_RATE}. */
    private static short[] toMono16k(short[] raw, int rawCount, int channels, int sourceRate,
                                     int targetSamples) {
        int frames = rawCount / Math.max(1, channels);
        if (frames <= 0) return new short[0];
        short[] mono = new short[frames];
        if (channels == 1) {
            System.arraycopy(raw, 0, mono, 0, frames);
        } else {
            for (int f = 0; f < frames; f++) {
                int sum = 0;
                int base = f * channels;
                for (int c = 0; c < channels; c++) sum += raw[base + c];
                mono[f] = (short) (sum / channels);
            }
        }
        if (sourceRate <= 0 || sourceRate == TARGET_RATE) {
            return mono.length > targetSamples
                    ? java.util.Arrays.copyOf(mono, targetSamples) : mono;
        }
        int outLength = Math.min(targetSamples,
                (int) ((long) frames * TARGET_RATE / sourceRate));
        if (outLength <= 0) return new short[0];
        short[] out = new short[outLength];
        double step = (double) sourceRate / TARGET_RATE;
        for (int i = 0; i < outLength; i++) {
            double pos = i * step;
            int i0 = (int) pos;
            int i1 = Math.min(i0 + 1, frames - 1);
            double frac = pos - i0;
            if (i0 >= frames) i0 = frames - 1;
            out[i] = (short) (mono[i0] * (1 - frac) + mono[i1] * frac);
        }
        return out;
    }
}
