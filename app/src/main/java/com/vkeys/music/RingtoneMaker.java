package com.vkeys.music;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 高潮铃声工坊底层：从源音频按精确时间窗解码原始采样率 PCM → 首尾淡入淡出 → AAC(.m4a) 编码 → 写入系统铃声库。 */
final class RingtoneMaker {
    static final class Result {
        final File file;
        final Uri ringtoneUri;
        Result(File f, Uri u) { this.file = f; this.ringtoneUri = u; }
    }

    private RingtoneMaker() { }

    static Result make(Context context, Song song, float startSec, float durSec) throws Exception {
        final Context app = context.getApplicationContext();
        final long startUs = Math.round(startSec * 1_000_000f);
        final long endUs = startUs + Math.round(durSec * 1_000_000f);
        File scratch = new File(app.getCacheDir(), "ring_src_" + Integer.toHexString(RouteCache.keyOf(song).hashCode()) + ".audio");
        File local = AudioFeatureAnalyzer.prepareLocalAudio(app, song, scratch);
        if (local == null) throw new Exception("暂时拿不到这首歌的音频文件，请先在线播一会儿再试");

        try {
            Decoded dec = decodePcmRange(local.getAbsolutePath(), startUs, endUs);
            if (dec == null || dec.pcm.length < dec.sampleRate * 2) {
                throw new Exception("这段位置解码出的声音太短，换个起点再试");
            }
            applyFades(dec.pcm, dec.sampleRate, dec.channels);

            String safeTitle = song.title.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            if (safeTitle.length() > 28) safeTitle = safeTitle.substring(0, 28);
            String fileName = String.format(Locale.US, "%s_%ds.m4a", safeTitle, Math.round(startSec));

            // 先在私有目录编码成 m4a，再复制进公共 RingTones（MediaStore），保证系统铃声设置能稳定读取
            File dir = new File(app.getFilesDir(), "ringtones");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, System.currentTimeMillis() + "_" + fileName);
            encodeAacM4a(dec.pcm, dec.sampleRate, dec.channels, out);

            Uri ringUri = publishToRingtones(app, out, fileName);
            if (ringUri == null) {
                throw new Exception("铃声文件已生成，但写入系统铃声目录失败：" + out.getAbsolutePath());
            }
            return new Result(out, ringUri);
        } finally {
            if (scratch.exists() && scratch.getAbsolutePath().startsWith(app.getCacheDir().getAbsolutePath())) {
                scratch.delete();
            }
        }
    }

    private static Uri publishToRingtones(Context app, File encoded, String displayName) {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Audio.Media.DISPLAY_NAME, displayName);
                cv.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4");
                cv.put(MediaStore.Audio.Media.RELATIVE_PATH, "RingTones/");
                cv.put(MediaStore.Audio.Media.IS_RINGTONE, 1);
                cv.put(MediaStore.Audio.Media.IS_MUSIC, 0);
                Uri coll = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                Uri uri = app.getContentResolver().insert(coll, cv);
                if (uri == null) return null;
                try (OutputStream os = app.getContentResolver().openOutputStream(uri)) {
                    FileInputStream fis = new FileInputStream(encoded);
                    byte[] b = new byte[32 * 1024];
                    int n;
                    while ((n = fis.read(b)) > 0) os.write(b, 0, n);
                    fis.close();
                }
                return uri;
            } catch (Exception e) {
                return null;
            }
        }
        // Android 9 及以下：写公共 Ringtones 目录并通知媒体库扫描（调用方负责存储权限引导）
        try {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_RINGTONES);
            if (!dir.exists()) dir.mkdirs();
            File target = new File(dir, displayName);
            copyFile(encoded, target);
            Uri uri = Uri.parse("file://" + target.getAbsolutePath());
            MediaScannerConnectCompat.scan(app, target, uri);
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        byte[] b = new byte[32768];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        out.close();
        in.close();
    }

    private static final class Decoded {
        final short[] pcm;
        final int sampleRate;
        final int channels;
        Decoded(short[] p, int sr, int ch) { pcm = p; sampleRate = sr; channels = ch; }
    }

    private static Decoded decodePcmRange(String path, long startUs, long endUs) {
        MediaExtractor ex = null;
        MediaCodec codec = null;
        try {
            ex = new MediaExtractor();
            ex.setDataSource(path);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0 || fmt == null) return null;
            ex.selectTrack(track);
            final int sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            final int ch = Math.max(1, Math.min(2, fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)));

            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);

            int capFrames = (int) ((endUs - startUs) / 1_000_000L * sr) + sr * 3;
            short[] raw = new short[capFrames * ch + sr * ch];
            int count = 0;
            boolean inputDone = false, outputDone = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long deadline = System.currentTimeMillis() + 25_000L;
            int idleRounds = 0;

            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        ByteBuffer b = codec.getInputBuffer(inIdx);
                        int size = b == null ? -1 : ex.readSampleData(b, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 8000);
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        ByteBuffer out = codec.getOutputBuffer(outIdx);
                        if (out != null) {
                            out.position(info.offset);
                            out.limit(info.offset + info.size);
                            ShortBuffer sb = out.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                            int framesInBuf = sb.remaining() / ch;
                            long cStart = info.presentationTimeUs;
                            long cEnd = cStart + framesInBuf * 1_000_000L / sr;
                            long ovS = Math.max(cStart, startUs);
                            long ovE = Math.min(cEnd, endUs);
                            if (ovE > ovS) {
                                int fromF = (int) ((ovS - cStart) * sr / 1_000_000L);
                                int toF = (int) ((ovE - cStart) * sr / 1_000_000L) + 1;
                                fromF = Math.max(0, Math.min(framesInBuf, fromF));
                                toF = Math.max(fromF, Math.min(framesInBuf, toF));
                                sb.position(fromF * ch);
                                int totalShorts = (toF - fromF) * ch;
                                if (count + totalShorts > raw.length) {
                                    totalShorts = Math.max(0, raw.length - count);
                                }
                                short[] tmp = new short[totalShorts];
                                sb.get(tmp, 0, totalShorts);
                                System.arraycopy(tmp, 0, raw, count, totalShorts);
                                count += totalShorts;
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || count >= raw.length - sr * ch) {
                        outputDone = true;
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (++idleRounds > 250 && inputDone) break;
                } else {
                    idleRounds = 0;
                }
            }
            if (count == 0) return null;
            short[] cut = new short[count];
            System.arraycopy(raw, 0, cut, 0, count);
            return new Decoded(cut, sr, ch);
        } catch (Exception e) {
            return null;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Exception ignored) { }
            try { if (ex != null) ex.release(); } catch (Exception ignored) { }
        }
    }

    private static void applyFades(short[] pcm, int sr, int ch) {
        int fadeInFrames = (int) (0.6f * sr);
        int fadeOutFrames = (int) (1.2f * sr);
        int totalFrames = pcm.length / ch;
        for (int f = 0; f < totalFrames; f++) {
            float g = 1f;
            if (f < fadeInFrames) g = Math.min(g, f / (float) Math.max(1, fadeInFrames));
            int rem = totalFrames - 1 - f;
            if (rem < fadeOutFrames) g = Math.min(g, rem / (float) Math.max(1, fadeOutFrames));
            for (int c = 0; c < ch; c++) {
                int idx = f * ch + c;
                pcm[idx] = (short) Math.round(pcm[idx] * g);
            }
        }
    }

    private static void encodeAacM4a(short[] pcm, int sr, int ch, File out) throws Exception {
        MediaFormat fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 160000);
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536);
        MediaCodec enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        MediaMuxer mux = null;
        try {
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            out.getParentFile().mkdirs();
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            byte[] allBytes = new byte[pcm.length * 2];
            ByteBuffer bb = ByteBuffer.wrap(allBytes).order(ByteOrder.LITTLE_ENDIAN);
            for (short s : pcm) bb.putShort(s);
            int bytePos = 0;
            long framesFed = 0;
            boolean inputDone = false, muxStarted = false, outputDone = false;
            int trackIdx = -1;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long deadline = System.currentTimeMillis() + 25_000L;
            int idle = 0;

            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int inIdx = enc.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        ByteBuffer in = enc.getInputBuffer(inIdx);
                        in.clear();
                        int remain = allBytes.length - bytePos;
                        int maxFit = in.remaining() / (2 * ch) * (2 * ch);
                        if (remain > 0) {
                            int n = Math.min(remain, maxFit);
                            in.put(allBytes, bytePos, n);
                            bytePos += n;
                            enc.queueInputBuffer(inIdx, 0, n, framesFed * 1_000_000L / sr, 0);
                            framesFed += n / (2 * ch);
                        } else {
                            enc.queueInputBuffer(inIdx, 0, 0, framesFed * 1_000_000L / sr, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        }
                    }
                }
                int outIdx = enc.dequeueOutputBuffer(info, 8000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxStarted) {
                        trackIdx = mux.addTrack(enc.getOutputFormat());
                        mux.start();
                        muxStarted = true;
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = enc.getOutputBuffer(outIdx);
                    if (info.size > 0 && muxStarted && outBuf != null
                            && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        mux.writeSampleData(trackIdx, outBuf, info);
                    }
                    enc.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                    idle = 0;
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (++idle > 300 && inputDone) break;
                }
            }
            if (!muxStarted) throw new Exception("编码器未输出有效音轨");
        } finally {
            try { enc.stop(); } catch (Exception ignored) { }
            try { enc.release(); } catch (Exception ignored) { }
            if (mux != null) {
                try { mux.stop(); } catch (Exception ignored) { }
                try { mux.release(); } catch (Exception ignored) { }
            }
        }
    }

    /** 极简媒体库扫描兼容（避免反射 MediaScannerConnection 样板类过多）。 */
    private static final class MediaScannerConnectCompat {
        static void scan(Context ctx, File file, Uri oldUri) {
            try {
                android.media.MediaScannerConnection.scanFile(ctx,
                        new String[]{file.getAbsolutePath()}, new String[]{"audio/mp4"}, null);
            } catch (Exception ignored) { }
        }
    }
}
