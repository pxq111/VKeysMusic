package com.vkeys.music;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 把高码率音频重编码成小体积 AAC（m4a），只用于"替代缓存"快速起播。
 *
 * <p>高音质流（文件大、码率高）不原样缓存：先解码成 PCM 再以 {@link #DEFAULT_BITRATE}
 * 编码为 AAC-LC，缓存体积约为原来的 1/3；低音质（文件小）直接原样缓存，不再二次压缩。
 * 只用 Android 平台自带的 {@link MediaExtractor}/{@link MediaCodec}/{@link MediaMuxer}，
 * 不引入任何第三方库。</p>
 */
final class AudioCompressor {
    private static final String TAG = "VKeysAudioCompress";
    static final int DEFAULT_BITRATE = 128000;
    private static final int TIMEOUT_US = 10000;
    /** Hard wall-clock guard so a broken codec can never pin the cache worker forever. */
    private static final long MAX_WORK_MS = 3L * 60L * 1000L;

    private AudioCompressor() {
    }

    /**
     * Transcodes the first audio track of {@code input} into an AAC-LC {@code output}.
     *
     * @return true only when a playable output file was produced; on any failure the partial
     *         output is deleted and false is returned (caller keeps the original instead).
     */
    static boolean compress(File input, File output, int bitRate) {
        return compress(input, output, bitRate, MAX_WORK_MS);
    }

    static boolean compress(File input, File output, int bitRate, long maxWorkMs) {
        if (input == null || output == null || !input.isFile() || input.length() <= 0) return false;
        MediaExtractor extractor = null;
        MediaCodec decoder = null;
        MediaCodec encoder = null;
        MediaMuxer muxer = null;
        boolean ok = false;
        try {
            extractor = new MediaExtractor();
            extractor.setDataSource(input.getAbsolutePath());
            int track = -1;
            MediaFormat inFormat = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    inFormat = f;
                    break;
                }
            }
            if (track < 0 || inFormat == null) return false;
            extractor.selectTrack(track);

            String inMime = inFormat.getString(MediaFormat.KEY_MIME);
            int sampleRate = inFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = inFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            if (sampleRate <= 0) sampleRate = 44100;
            if (channels <= 0 || channels > 2) return false;

            MediaFormat decFormat = MediaFormat.createAudioFormat(inMime, sampleRate, channels);
            decoder = MediaCodec.createDecoderByType(inMime);
            decoder.configure(decFormat, null, null, 0);
            decoder.start();

            MediaFormat encFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels);
            encFormat.setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, bitRate > 0 ? bitRate : DEFAULT_BITRATE);
            encFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32 * 1024);
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();

            muxer = new MediaMuxer(output.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            final MuxState st = new MuxState(muxer);

            MediaCodec.BufferInfo dInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo eInfo = new MediaCodec.BufferInfo();
            boolean decInputDone = false;
            boolean decOutputDone = false;
            boolean encInputDone = false;
            boolean encDone = false;
            final long deadline = SystemClock.elapsedRealtime() + (maxWorkMs > 0L ? maxWorkMs : MAX_WORK_MS);

            while (!encDone) {
                if (SystemClock.elapsedRealtime() > deadline) {
                    Log.w(TAG, "transcode timeout: " + input.getName());
                    break;
                }
                if (!decInputDone) {
                    int inIdx = decoder.dequeueInputBuffer(TIMEOUT_US);
                    if (inIdx >= 0) {
                        ByteBuffer buf = decoder.getInputBuffer(inIdx);
                        int size = buf == null ? -1 : extractor.readSampleData(buf, 0);
                        if (size < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            decInputDone = true;
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                if (!decOutputDone) {
                    int outIdx = decoder.dequeueOutputBuffer(dInfo, TIMEOUT_US);
                    if (outIdx >= 0) {
                        if (dInfo.size > 0) {
                            ByteBuffer pcm = decoder.getOutputBuffer(outIdx);
                            if (pcm != null) {
                                pcm.position(dInfo.offset);
                                pcm.limit(dInfo.offset + dInfo.size);
                                feedPcm(encoder, st, pcm, dInfo.presentationTimeUs, eInfo, deadline);
                            }
                        }
                        boolean eos = (dInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        decoder.releaseOutputBuffer(outIdx, false);
                        if (eos) decOutputDone = true;
                    }
                }
                if (decOutputDone && !encInputDone) {
                    while (true) {
                        if (SystemClock.elapsedRealtime() > deadline) break;
                        int inIdx = encoder.dequeueInputBuffer(TIMEOUT_US);
                        if (inIdx >= 0) {
                            encoder.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            encInputDone = true;
                            break;
                        }
                        drainEncoder(encoder, st, eInfo, 0);
                    }
                }
                if (drainEncoder(encoder, st, eInfo, encInputDone ? TIMEOUT_US : 0)) {
                    encDone = true;
                }
            }
            ok = encDone && st.started && output.length() > 0;
        } catch (Throwable t) {
            Log.w(TAG, "compress failed: " + (input == null ? "?" : input.getName())
                    + " " + t);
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
                if (encoder != null) encoder.stop();
            } catch (Exception ignored) {
            }
            try {
                if (encoder != null) encoder.release();
            } catch (Exception ignored) {
            }
            try {
                if (extractor != null) extractor.release();
            } catch (Exception ignored) {
            }
            try {
                if (muxer != null && ok) muxer.stop();
            } catch (Exception ignored) {
            }
            try {
                if (muxer != null) muxer.release();
            } catch (Exception ignored) {
            }
            if (!ok && output != null) {
                //noinspection ResultOfMethodCallIgnored
                output.delete();
            }
        }
        return ok;
    }

    private static final class MuxState {
        final MediaMuxer muxer;
        int track = -1;
        boolean started = false;

        MuxState(MediaMuxer muxer) {
            this.muxer = muxer;
        }
    }

    /** Feeds a decoder PCM buffer into the encoder, draining encoder output when it is full. */
    private static void feedPcm(MediaCodec encoder, MuxState st, ByteBuffer pcm, long pts,
                                MediaCodec.BufferInfo eInfo, long deadline) throws Exception {
        byte[] scratch = null;
        while (pcm.hasRemaining()) {
            if (SystemClock.elapsedRealtime() > deadline) throw new IllegalStateException("timeout");
            int inIdx = encoder.dequeueInputBuffer(TIMEOUT_US);
            if (inIdx >= 0) {
                ByteBuffer dst = encoder.getInputBuffer(inIdx);
                if (dst == null) continue;
                dst.clear();
                int n = Math.min(dst.remaining(), pcm.remaining());
                if (scratch == null || scratch.length < n) scratch = new byte[n];
                pcm.get(scratch, 0, n);
                dst.put(scratch, 0, n);
                encoder.queueInputBuffer(inIdx, 0, n, pts, 0);
            } else {
                drainEncoder(encoder, st, eInfo, 0);
            }
        }
    }

    /** Drains available encoder output; returns true once the EOS buffer has been written. */
    private static boolean drainEncoder(MediaCodec encoder, MuxState st,
                                        MediaCodec.BufferInfo info, int waitUs) {
        boolean eos = false;
        for (int guard = 0; guard < 64; guard++) {
            int outIdx = encoder.dequeueOutputBuffer(info, guard == 0 ? waitUs : 0);
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) break;
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!st.started) {
                    st.track = st.muxer.addTrack(encoder.getOutputFormat());
                    st.muxer.start();
                    st.started = true;
                }
                continue;
            }
            if (outIdx < 0) continue;
            ByteBuffer buf = encoder.getOutputBuffer(outIdx);
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
            if (info.size > 0 && buf != null && st.started) {
                buf.position(info.offset);
                buf.limit(info.offset + info.size);
                st.muxer.writeSampleData(st.track, buf, info);
            }
            boolean isEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            encoder.releaseOutputBuffer(outIdx, false);
            if (isEos) {
                eos = true;
                break;
            }
        }
        return eos;
    }
}
