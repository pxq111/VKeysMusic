package com.vkeys.music;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 纯本地音轨特征分析器（零外部库、零上传）：解码一段窗口音频为 16kHz 单声道 PCM 后离线计算：
 * BPM 节拍速度、12 平均律大小调调性、人声/旋律基频音域与音高轨迹、能量起伏曲线、响度/动态与音色标签。
 *
 * <p>分析结果写入应用私有目录 JSON 持久缓存，同一首歌只计算一次；已有 AudioCache 本地缓存文件时优先本地解码，零额外流量。</p>
 */
final class AudioFeatureAnalyzer {
    private static final String TAG = "AudioFeatures";
    private static final int SR = 16000;
    private static final int FFT_N = 4096;
    private static final String[] NOTE_NAMES = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
    private static final double[] MAJ_PROFILE = {6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88};
    private static final double[] MIN_PROFILE = {6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17};

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    /** 下一首预热专用低优先级单线程，避免与正在播放的歌抢 CPU。 */
    private static final ExecutorService WARM_POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "audio-feature-warm");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    /** 同一首歌并发请求合并：所有等待回调挂入列表，算完统一通知，绝不丢弃后到的回调。 */
    private static final Map<String, List<Callback>> WAITERS = new HashMap<>();

    interface Callback {
        void onFeatures(Features features);
    }

    static final class Features {
        String songTitle = "", songArtist = "", songMid = "";
        float bpm = 0f;
        String keyName = "—";
        int keyConf = 0;
        String rangeText = "—";
        String octaveSpanText = "—";
        String loudnessDb = "—";
        String dynamicText = "—";
        String timbreMain = "均衡耐听";
        String timbreSub = "频段分布均衡";
        int startSec = 0;
        int windowSec = 60;
        float[] energy = new float[0];   // 每 0.5s 归一化能量 (0..1)
        float[] pitchMidi = new float[0]; // 每 0.5s 中位 MIDI 音高，0 表示无有效基频
    }

    private AudioFeatureAnalyzer() {
    }

    static void analyzeAsync(final Context context, final Song song, final Callback cb) {
        submit(context, song, cb, false);
    }

    /** 后台预热指定歌曲（如下一首）的音轨参数，写本地缓存供打开音乐档案页秒开。 */
    static void warmUpAsync(final Context context, final Song song) {
        submit(context, song, null, true);
    }

    private static void submit(final Context context, final Song song, final Callback cb, boolean warm) {
        if (context == null || song == null) return;
        final Context app = context.getApplicationContext();
        final String songKey = RouteCache.keyOf(song);
        final String hash = Integer.toHexString((songKey == null || songKey.isEmpty()
                ? song.title + "|" + song.artist : songKey).hashCode());

        Features cached = loadCached(app, hash);
        if (cached != null) {
            if (cb != null) MAIN.post(() -> cb.onFeatures(cached));
            return;
        }
        boolean startJob = false;
        synchronized (WAITERS) {
            List<Callback> list = WAITERS.get(hash);
            if (list == null) { list = new ArrayList<>(); WAITERS.put(hash, list); }
            if (cb != null) list.add(cb);
            if (!IN_FLIGHT.contains(hash)) {
                IN_FLIGHT.add(hash);
                startJob = true;
            }
        }
        if (!startJob) return;

        ExecutorService pool = warm ? WARM_POOL : POOL;
        pool.execute(() -> {
            Features result = null;
            try {
                result = compute(app, song, hash);
                if (result != null) saveCached(app, hash, result);
            } catch (Exception e) {
                Log.w(TAG, "analyze failed: " + e.getMessage());
            } finally {
                IN_FLIGHT.remove(hash);
            }
            List<Callback> callbacks;
            synchronized (WAITERS) {
                callbacks = WAITERS.remove(hash);
            }
            final Features f = result;
            if (callbacks != null) {
                for (Callback c : callbacks) MAIN.post(() -> c.onFeatures(f));
            }
        });
    }

    private static Features compute(Context app, Song song, String hash) {
        int durSec = song.durationSec > 0 ? song.durationSec : 210;
        int startSec = durSec > 120 ? Math.max(20, Math.min(85, durSec / 3)) : 15;
        int wantSec = durSec > startSec + 30 ? Math.min(75, durSec - startSec - 5) : 60;

        // 1) 已有本地缓存音频：直接读本地文件解码（零流量、本地 seek 最稳）
        String localPath = AudioCache.cachedPathFor(app, song);
        File tempDownload = null;
        short[] pcm = null;
        try {
            if (localPath != null && new File(localPath).isFile()) {
                pcm = decodeWindow(localPath, null, startSec * 1000L, wantSec * 1000L);
            }
            // 2) 本地无缓存时：拿到可靠远程直链，先完整下载到临时文件，再本地 seek 解码
            //    （避免 MediaExtractor 直接拉 CDN 远程流不支持 Range seek 导致卡死/失败）
            if (pcm == null || pcm.length < SR * 5) {
                Map<String, String> resolved = resolveRemote(app, song);
                if (resolved == null) return null;
                String remoteUrl = resolved.get("__url");
                tempDownload = new File(app.getCacheDir(), "feat_" + hash + ".audio");
                if (tempDownload.exists()) tempDownload.delete();
                long written = downloadToFile(remoteUrl, resolved, tempDownload);
                if (written < 32 * 1024) {
                    tempDownload.delete();
                    return null;
                }
                String localTmp = tempDownload.getAbsolutePath();
                pcm = decodeWindow(localTmp, null, startSec * 1000L, wantSec * 1000L);
                if (pcm == null || pcm.length < SR * 10) {
                    startSec = 0;
                    pcm = decodeWindow(localTmp, null, 0L, 50_000L);
                    if (pcm == null || pcm.length < SR * 5) return null;
                    wantSec = Math.max(5, pcm.length / SR);
                } else {
                    wantSec = pcm.length / SR;
                }
            } else {
                wantSec = pcm.length / SR;
            }
        } finally {
            if (tempDownload != null) tempDownload.delete();
        }

        Features f = new Features();
        f.songTitle = song.title;
        f.songArtist = song.artist;
        f.songMid = song.mid;
        f.startSec = startSec;
        f.windowSec = Math.max(1, wantSec);

        computeEnergy(pcm, f);
        f.bpm = estimateBpm(pcm);
        computeKeyAndTimbre(pcm, f);
        computePitchFromPcm(pcm, f);

        float sumSq = 0f;
        for (short v : pcm) { float x = v / 32768f; sumSq += x * x; }
        double rms = Math.sqrt(sumSq / pcm.length);
        f.loudnessDb = String.format(java.util.Locale.US, "%.1f dB", 20 * Math.log10(Math.max(1e-6, rms)));
        return f;
    }

    /** 解析出可下载的直链与请求头：当前播放流 → PreloadCache 预解析直链 → SourceRepository 重新解析。 */
    private static Map<String, String> resolveRemote(Context app, Song song) {
        try {
            PlaybackService.NowPlaying stream = PlaybackService.currentStream();
            if (stream != null && stream.url != null && stream.url.startsWith("http")
                    && stream.song != null && song.title.equals(stream.song.title)
                    && !stream.url.contains("127.0.0.1") && !stream.url.contains("localhost")) {
                Map<String, String> h = new HashMap<>();
                if (stream.headers != null) h.putAll(stream.headers);
                h.put("__url", stream.url);
                return h;
            }
        } catch (Exception ignored) {
        }
        try {
            PreloadCache.Link link = PreloadCache.get().lookup(song);
            if (link != null && link.fresh() && link.url != null && link.url.startsWith("http")
                    && !link.url.contains("127.0.0.1") && !link.url.contains("localhost")) {
                Map<String, String> h = baseHeaders(link.url);
                h.put("__url", link.url);
                return h;
            }
        } catch (Exception ignored) {
        }
        try {
            Song cur = song;
            if (!cur.hasMid() && !cur.isLocalFile()) {
                try { cur = SongResolver.resolve(cur); } catch (Exception ignored) {}
            }
            SourceRepository repo = new SourceRepository(app);
            for (MusicSource source : repo.playbackSources()) {
                if (source == null) continue;
                try {
                    List<String> urls = source.candidates(cur);
                    if (urls == null) continue;
                    for (String url : urls) {
                        if (url == null || url.trim().isEmpty()) continue;
                        if (source.isPlaceholder(url) || KuwoParser.isUnplayableFormat(url)) continue;
                        Map<String, String> h = baseHeaders(url);
                        h.put("__url", url);
                        return h;
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            Log.w(TAG, "resolveRemote error: " + e.getMessage());
        }
        return null;
    }

    private static Map<String, String> baseHeaders(String url) {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", Http.UA);
        String lower = url.toLowerCase(java.util.Locale.US);
        if (lower.contains("bilivideo") || lower.contains("bilibili") || lower.contains("hdslb")) {
            h.put("Referer", "https://www.bilibili.com/");
        } else if (lower.contains("qq.com") || lower.contains("qcloud")) {
            h.put("Referer", "https://y.qq.com/");
        }
        return h;
    }

    private static long downloadToFile(String url, Map<String, String> headers, File out) {
        java.net.HttpURLConnection conn = null;
        try {
            conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setInstanceFollowRedirects(true);
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (!e.getKey().startsWith("__") && e.getValue() != null) {
                        conn.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
            } else {
                conn.setRequestProperty("User-Agent", Http.UA);
            }
            conn.connect();
            int code = conn.getResponseCode();
            if (code < 200 || code >= 400) return -1L;
            long maxBytes = 32L * 1024L * 1024L;
            long total = 0L;
            long deadline = System.currentTimeMillis() + 35_000L;
            InputStream in = conn.getInputStream();
            FileOutputStream fos = new FileOutputStream(out);
            byte[] buf = new byte[64 * 1024];
            int n;
            while (total < maxBytes && System.currentTimeMillis() < deadline && (n = in.read(buf)) != -1) {
                fos.write(buf, 0, n);
                total += n;
            }
            fos.flush();
            fos.close();
            in.close();
            return total;
        } catch (Exception e) {
            Log.w(TAG, "downloadToFile failed: " + e.getMessage());
            return -1L;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------------- PCM 解码（支持起始偏移 seek 与时长截断） ----------------

    static short[] decodeWindow(String path, Map<String, String> headers,
                                        long startMs, long durMs) {
        MediaExtractor extractor = null;
        MediaCodec decoder = null;
        try {
            extractor = new MediaExtractor();
            if (path.startsWith("/") || path.startsWith("file://")) {
                extractor.setDataSource(path.replace("file://", ""));
            } else if (headers != null && !headers.isEmpty()) {
                extractor.setDataSource(path, headers);
            } else {
                extractor.setDataSource(path);
            }
            int track = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat c = extractor.getTrackFormat(i);
                String mime = c.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; format = c; break; }
            }
            if (track < 0 || format == null) return new short[0];
            extractor.selectTrack(track);

            int srcRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : SR;
            int ch = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long endUs = (startMs + durMs) * 1000L;
            extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);

            decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            decoder.configure(format, null, null, 0);
            decoder.start();

            int capSamples = SR * ((int) (durMs / 1000L) + 8) + 8192;
            short[] raw = new short[capSamples * Math.max(1, ch) + 8192];
            int rawCount = 0;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            long deadline = System.currentTimeMillis() + 25_000L;
            int silentRounds = 0;

            while (!outputDone && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int inIdx = decoder.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        java.nio.ByteBuffer buf = decoder.getInputBuffer(inIdx);
                        int size = buf == null ? -1 : extractor.readSampleData(buf, 0);
                        if (size < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int outIdx = decoder.dequeueOutputBuffer(info, 8000);
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        java.nio.ByteBuffer out = decoder.getOutputBuffer(outIdx);
                        if (out != null) {
                            out.position(info.offset);
                            out.limit(info.offset + info.size);
                            java.nio.ShortBuffer sb = out.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                            int count = sb.remaining();
                            if (rawCount + count > raw.length) count = Math.max(0, raw.length - rawCount);
                            if (count > 0) { sb.get(raw, rawCount, count); rawCount += count; }
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            || (info.presentationTimeUs >= endUs && info.presentationTimeUs > 0)) {
                        outputDone = true;
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    silentRounds++;
                    if (inputDone && silentRounds > 200) break;
                }
            }
            if (rawCount == 0) return new short[0];
            return toMono16k(raw, rawCount, ch, srcRate);
        } catch (Exception e) {
            Log.w(TAG, "decodeWindow error: " + e.getMessage());
            return new short[0];
        } finally {
            if (decoder != null) {
                try { decoder.stop(); } catch (Exception ignored) {}
                try { decoder.release(); } catch (Exception ignored) {}
            }
            if (extractor != null) {
                try { extractor.release(); } catch (Exception ignored) {}
            }
        }
    }

    private static short[] toMono16k(short[] raw, int rawCount, int ch, int srcRate) {
        int frames = rawCount / Math.max(1, ch);
        short[] mono = new short[frames];
        for (int i = 0; i < frames; i++) {
            int sum = 0;
            for (int c = 0; c < ch; c++) sum += raw[i * ch + c];
            mono[i] = (short) (sum / ch);
        }
        if (srcRate <= 0 || srcRate == SR) return mono;
        int outLen = (int) ((long) frames * SR / srcRate);
        short[] out = new short[outLen];
        double step = (double) srcRate / SR;
        for (int i = 0; i < outLen; i++) {
            double pos = i * step;
            int i0 = (int) pos;
            if (i0 >= frames - 1) { out[i] = mono[frames - 1]; continue; }
            double f = pos - i0;
            out[i] = (short) (mono[i0] * (1 - f) + mono[i0 + 1] * f);
        }
        return out;
    }

    // ---------------- 能量曲线与动态范围 ----------------

    private static void computeEnergy(short[] pcm, Features f) {
        int hop = SR / 2; // 0.5s
        int n = Math.max(1, pcm.length / hop);
        float[] rawE = new float[n];
        float maxE = 1e-6f;
        for (int i = 0; i < n; i++) {
            int base = i * hop;
            double ss = 0;
            for (int j = 0; j < hop && base + j < pcm.length; j++) {
                float x = pcm[base + j] / 32768f;
                ss += x * x;
            }
            rawE[i] = (float) Math.sqrt(ss / hop);
            if (rawE[i] > maxE) maxE = rawE[i];
        }
        f.energy = new float[n];
        for (int i = 0; i < n; i++) f.energy[i] = Math.min(1f, rawE[i] / maxE);

        // 动态范围：每秒能量 dB 的 P90 与 P10 差
        float[] db = new float[n];
        for (int i = 0; i < n; i++) db[i] = (float) (20 * Math.log10(Math.max(1e-5, rawE[i])));
        java.util.Arrays.sort(db);
        float p90 = db[Math.min(n - 1, (int) (n * 0.9f))];
        float p10 = db[Math.max(0, (int) (n * 0.1f))];
        f.dynamicText = String.format(java.util.Locale.US, "%.1f dB", Math.max(1f, p90 - p10));
    }

    // ---------------- BPM 估计：低频包络 onset 自相关 ----------------

    private static float estimateBpm(short[] pcm) {
        int hop = 512; // 32ms @16k
        int n = pcm.length / hop;
        if (n < 100) return 0f;
        float[] env = new float[n];
        float lp = 0f;
        for (int i = 0; i < n; i++) {
            double e = 0;
            for (int j = 0; j < hop; j++) {
                int idx = i * hop + j;
                lp = lp * 0.985f + (pcm[idx] / 32768f) * 0.015f; // 突出低频鼓点包络
                float x = pcm[idx] / 32768f;
                e += x * x * 0.6f + lp * lp * 40f;
            }
            env[i] = (float) Math.sqrt(e / hop);
        }
        float mean = 0f;
        for (float v : env) mean += v;
        mean /= n;
        float[] flux = new float[n];
        for (int i = 2; i < n; i++) flux[i] = Math.max(0f, env[i] - Math.max(env[i - 1], env[i - 2]) * 0.98f);

        int minLag = Math.round(SR * 60f / (182f * hop)); // 最快 182 BPM
        int maxLag = Math.round(SR * 60f / (62f * hop));  // 最慢 62 BPM
        double bestScore = -1;
        int bestLag = Math.round(SR * 60f / (100f * hop));
        for (int lag = minLag; lag <= maxLag; lag++) {
            double s = 0;
            for (int i = lag; i < n; i++) s += flux[i] * flux[i - lag];
            // 轻微偏好 85–135 BPM 流行歌曲常见区间
            float bpm = 60f * SR / (hop * lag);
            float weight = (bpm >= 85 && bpm <= 132) ? 1.12f : 1.0f;
            s *= weight;
            if (s > bestScore) { bestScore = s; bestLag = lag; }
        }
        float bpm = 60f * SR / (hop * bestLag);
        if (bpm < 75) bpm *= 2f;
        else if (bpm > 165) bpm *= 0.5f;
        return Math.round(bpm * 2f) / 2f;
    }

    // ---------------- 调性（Chroma 模板匹配）与音色（FFT 频带） ----------------

    private static void computeKeyAndTimbre(short[] pcm, Features f) {
        double[] chroma = new double[12];
        float[] win = new float[FFT_N];
        for (int i = 0; i < FFT_N; i++) win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FFT_N - 1)));
        float[] re = new float[FFT_N], im = new float[FFT_N];
        double centroidSum = 0, lowE = 0, midE = 0, highE = 0;
        int frames = 0;

        int span = pcm.length - FFT_N;
        int step = Math.max(1, span / 140);
        for (int pos = 0; pos <= span; pos += step) {
            if (frames >= 150) break;
            for (int i = 0; i < FFT_N; i++) { re[i] = (pcm[pos + i] / 32768f) * win[i]; im[i] = 0f; }
            fft(re, im);
            double magSum = 0, wSum = 0;
            for (int k = 4; k < FFT_N / 2; k++) {
                double freq = k * (double) SR / FFT_N;
                if (freq > 5000) break;
                double mag = Math.sqrt(re[k] * re[k] + im[k] * im[k]);
                if (freq < 300) lowE += mag; else if (freq < 2500) midE += mag; else highE += mag;
                magSum += mag * freq;
                wSum += mag;
                if (freq >= 65 && mag > 0) {
                    double midi = 69 + 12 * (Math.log(freq / 440.0) / Math.log(2));
                    int pc = (int) ((Math.round(midi) % 12 + 12) % 12);
                    chroma[pc] += mag;
                }
            }
            if (wSum > 1e-6) centroidSum += magSum / wSum;
            frames++;
        }
        if (frames == 0) return;
        double cent = centroidSum / frames;
        double totE = Math.max(1e-6, lowE + midE + highE);

        String bright = cent > 1900 ? "明亮清亮" : (cent < 1150 ? "温暖醇厚" : "均衡通透");
        f.timbreSub = bright;
        if (lowE / totE > 0.48) f.timbreMain = "低频饱满";
        else if (midE / totE > 0.55) f.timbreMain = "人声突出";
        else if (highE / totE > 0.22) f.timbreMain = "高频清亮";
        else f.timbreMain = "均衡耐听";

        double bestSim = -1e9, secondSim = -1e9;
        int bestRoot = 0;
        boolean bestMinor = false;
        double minSim = 1e9;
        for (int mode = 0; mode < 2; mode++) {
            double[] profile = mode == 0 ? MAJ_PROFILE : MIN_PROFILE;
            for (int root = 0; root < 12; root++) {
                double[] vec = new double[12];
                for (int i = 0; i < 12; i++) vec[i] = profile[(i - root + 12) % 12];
                double sim = cosine(chroma, vec);
                if (sim < minSim) minSim = sim;
                if (sim > bestSim) { secondSim = bestSim; bestSim = sim; bestRoot = root; bestMinor = mode == 1; }
                else if (sim > secondSim) secondSim = sim;
            }
        }
        f.keyName = NOTE_NAMES[bestRoot] + (bestMinor ? " 小调" : " 大调");
        double spread = Math.max(0.02, bestSim - minSim);
        f.keyConf = Math.max(45, Math.min(96, (int) Math.round((bestSim - secondSim) / spread * 300 + 55)));
    }

    private static double cosine(double[] a, double[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return dot / (Math.sqrt(na) * Math.sqrt(nb) + 1e-9);
    }

    /** 迭代 radix-2 FFT，原地计算。 */
    private static void fft(float[] re, float[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { float t = re[i]; re[i] = re[j]; re[j] = t; float ti = im[i]; im[i] = im[j]; im[j] = ti; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            float wlR = (float) Math.cos(ang), wlI = (float) Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                float wr = 1f, wi = 0f;
                for (int j = 0; j < len / 2; j++) {
                    float uR = re[i + j], uI = im[i + j];
                    float vR = re[i + j + len / 2] * wr - im[i + j + len / 2] * wi;
                    float vI = re[i + j + len / 2] * wi + im[i + j + len / 2] * wr;
                    re[i + j] = uR + vR; im[i + j] = uI + vI;
                    re[i + j + len / 2] = uR - vR; im[i + j + len / 2] = uI - vI;
                    float nextWr = wr * wlR - wi * wlI;
                    wi = wr * wlI + wi * wlR;
                    wr = nextWr;
                }
            }
        }
    }

    // ---------------- 基频音域与旋律音高轨迹（自相关基频提取） ----------------

    private static void computePitchFromPcm(short[] pcm, Features f) {
        int win = 1024, hop = 1280; // 80ms hop，约 0.08s 精度
        List<Float> midis = new ArrayList<>();
        int bins = Math.max(1, f.windowSec * 2);
        float[] binSum = new float[bins];
        int[] binCnt = new int[bins];
        int timeOffsetSamples = 0;

        for (int pos = 0; pos + win <= pcm.length; pos += hop) {
            double rms = 0;
            for (int i = 0; i < win; i++) { float x = pcm[pos + i] / 32768f; rms += x * x; }
            rms = Math.sqrt(rms / win);
            double f0 = 0;
            if (rms > 0.010) {
                f0 = autocorrPitch(pcm, pos, win);
            }
            double binPos = (double) pos / SR / 0.5; // 每 0.5s 一格
            if (f0 > 0) {
                float midi = (float) (69 + 12 * (Math.log(f0 / 440.0) / Math.log(2)));
                midis.add(midi);
                int b = (int) binPos;
                if (b >= 0 && b < bins) { binSum[b] += midi; binCnt[b]++; }
            }
        }
        f.pitchMidi = new float[bins];
        for (int i = 0; i < bins; i++) f.pitchMidi[i] = binCnt[i] > 0 ? binSum[i] / binCnt[i] : 0f;
        // 短空洞插值（换气、弱唱 ≤3 秒的小空隙线性补齐），让旋律线连贯不断线
        int lastNonZero = -1;
        for (int i = 0; i < bins; i++) {
            if (f.pitchMidi[i] > 0) {
                if (lastNonZero >= 0 && i - lastNonZero > 1 && i - lastNonZero <= 6) {
                    float v0 = f.pitchMidi[lastNonZero], v1 = f.pitchMidi[i];
                    for (int k = lastNonZero + 1; k < i; k++) {
                        f.pitchMidi[k] = v0 + (v1 - v0) * (k - lastNonZero) / (float) (i - lastNonZero);
                    }
                }
                lastNonZero = i;
            }
        }

        if (midis.size() >= 12) {
            Float[] arr = midis.toArray(new Float[0]);
            java.util.Arrays.sort(arr);
            int loIdx = (int) (arr.length * 0.10f);
            int hiIdx = Math.min(arr.length - 1, (int) (arr.length * 0.90f));
            int loMidi = Math.round(arr[loIdx]);
            int hiMidi = Math.round(arr[hiIdx]);
            if (hiMidi - loMidi >= 4) {
                f.rangeText = midiName(loMidi) + " – " + midiName(hiMidi);
                f.octaveSpanText = String.format(java.util.Locale.US, "约 %.1f 个八度", (hiMidi - loMidi) / 12f);
            } else {
                f.rangeText = midiName(loMidi);
                f.octaveSpanText = "旋律音高集中";
            }
        } else {
            f.rangeText = "伴奏为主 / 未检出";
            f.octaveSpanText = "纯音乐或无清晰主旋律";
        }
    }

    private static double autocorrPitch(short[] pcm, int pos, int win) {
        int minLag = SR / 1000; // 1000 Hz
        int maxLag = SR / 80;   // 80 Hz
        double r0 = 0;
        for (int i = 0; i < win - maxLag; i++) { float x = pcm[pos + i] / 32768f; r0 += x * x; }
        if (r0 <= 1e-6) return 0;
        double[] norms = new double[maxLag + 1];
        double best = 0;
        for (int lag = minLag; lag <= maxLag; lag++) {
            double r = 0;
            for (int i = 0; i < win - maxLag; i++) { r += (pcm[pos + i] / 32768f) * (pcm[pos + i + lag] / 32768f); }
            double norm = r / r0;
            norms[lag] = norm;
            if (norm > best) best = norm;
        }
        if (best < 0.60) return 0;
        // 防低八度误判：在 >= 峰值 90% 且 >=0.68 的候选中优先取最短周期（最高基频）
        int chosenLag = 0;
        double threshold = Math.max(0.60, best * 0.88);
        for (int lag = minLag; lag <= maxLag; lag++) {
            if (norms[lag] >= threshold) { chosenLag = lag; break; }
        }
        return chosenLag > 0 ? (double) SR / chosenLag : 0;
    }

    static String midiName(int midi) {
        int pc = ((midi % 12) + 12) % 12;
        int oct = midi / 12 - 1;
        return NOTE_NAMES[pc] + oct;
    }

    // ---------------- 本地 JSON 磁盘缓存与相近 BPM 检索 ----------------

    private static File cacheFile(Context app, String hash) {
        File dir = new File(app.getFilesDir(), "audio_features");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, hash + ".json");
    }

    private static void saveCached(Context app, String hash, Features f) {
        try {
            JSONObject o = new JSONObject();
            o.put("title", f.songTitle);
            o.put("artist", f.songArtist);
            o.put("mid", f.songMid);
            o.put("bpm", (double) f.bpm);
            o.put("keyName", f.keyName);
            o.put("keyConf", f.keyConf);
            o.put("range", f.rangeText);
            o.put("span", f.octaveSpanText);
            o.put("loudness", f.loudnessDb);
            o.put("dynamic", f.dynamicText);
            o.put("timbreMain", f.timbreMain);
            o.put("timbreSub", f.timbreSub);
            o.put("startSec", f.startSec);
            o.put("windowSec", f.windowSec);
            o.put("energy", floatsToJson(f.energy));
            o.put("pitch", floatsToJson(f.pitchMidi));
            FileOutputStream fos = new FileOutputStream(cacheFile(app, hash));
            fos.write(o.toString().getBytes("UTF-8"));
            fos.close();
        } catch (Exception e) {
            Log.w(TAG, "save cache failed: " + e.getMessage());
        }
    }

    private static JSONArray floatsToJson(float[] arr) throws org.json.JSONException {
        JSONArray a = new JSONArray();
        if (arr != null) for (float v : arr) a.put(Math.round(v * 100f) / 100.0);
        return a;
    }

    private static float[] jsonToFloats(JSONArray a) {
        if (a == null) return new float[0];
        float[] out = new float[a.length()];
        for (int i = 0; i < a.length(); i++) out[i] = (float) a.optDouble(i, 0);
        return out;
    }

    private static Features fromJson(JSONObject o) {
        Features f = new Features();
        f.songTitle = o.optString("title", "");
        f.songArtist = o.optString("artist", "");
        f.songMid = o.optString("mid", "");
        f.bpm = (float) o.optDouble("bpm", 0);
        f.keyName = o.optString("keyName", "—");
        f.keyConf = o.optInt("keyConf", 0);
        f.rangeText = o.optString("range", "—");
        f.octaveSpanText = o.optString("span", "—");
        f.loudnessDb = o.optString("loudness", "—");
        f.dynamicText = o.optString("dynamic", "—");
        f.timbreMain = o.optString("timbreMain", "均衡耐听");
        f.timbreSub = o.optString("timbreSub", "频段分布均衡");
        f.startSec = o.optInt("startSec", 0);
        f.windowSec = o.optInt("windowSec", 60);
        f.energy = jsonToFloats(o.optJSONArray("energy"));
        f.pitchMidi = jsonToFloats(o.optJSONArray("pitch"));
        return f;
    }

    private static Features loadCached(Context app, String hash) {
        File f = cacheFile(app, hash);
        if (!f.isFile()) return null;
        try {
            byte[] b = new byte[(int) f.length()];
            InputStream in = new java.io.FileInputStream(f);
            int n = in.read(b); in.close();
            return fromJson(new JSONObject(new String(b, 0, n, "UTF-8")));
        } catch (Exception e) {
            return null;
        }
    }

    /** 本地已分析缓存库里找出与目标 BPM 相差 ±10 以内的歌曲（供“同律动电台”使用）。 */
    /** 同步读取本地已算好的特征缓存（未分析过返回 null，绝不触发下载解码）。 */
    static Features peekCached(Context context, Song song) {
        if (context == null || song == null) return null;
        String songKey = RouteCache.keyOf(song);
        String hash = Integer.toHexString((songKey == null || songKey.isEmpty()
                ? song.title + "|" + song.artist : songKey).hashCode());
        try { return loadCached(context.getApplicationContext(), hash); } catch (Exception e) { return null; }
    }

    /** 读取本地全部已缓存特征，用于曲风雷达与相似音色候选池。 */
    static List<Features> loadAllCached(Context context) {
        List<Features> out = new ArrayList<>();
        if (context == null) return out;
        File dir = new File(context.getApplicationContext().getFilesDir(), "audio_features");
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File file : files) {
            if (file == null || !file.getName().endsWith(".json")) continue;
            try {
                byte[] b = new byte[(int) file.length()];
                java.io.InputStream in = new java.io.FileInputStream(file);
                int off = 0;
                while (off < b.length) {
                    int r = in.read(b, off, b.length - off);
                    if (r < 0) break;
                    off += r;
                }
                in.close();
                Features f = fromJson(new JSONObject(new String(b, 0, off, "UTF-8")));
                if (f != null && f.bpm > 0) out.add(f);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** 供全曲节点/铃声裁剪复用：优先用 AudioCache 已有缓存文件，否则下载到调用方给的临时文件。 */
    static File prepareLocalAudio(Context app, Song song, File scratch) {
        try {
            String cached = AudioCache.cachedPathFor(app, song);
            if (cached != null && new File(cached).isFile()) return new File(cached);
            Map<String, String> resolved = resolveRemote(app, song);
            if (resolved == null) return null;
            String url = resolved.get("__url");
            if (url == null || url.isEmpty()) return null;
            if (scratch.exists()) scratch.delete();
            long written = downloadToFile(url, resolved, scratch);
            if (written < 32 * 1024) {
                scratch.delete();
                return null;
            }
            return scratch;
        } catch (Exception e) {
            return null;
        }
    }

    static List<Song> findSimilarTempoSongs(Context context, float targetBpm, String excludeTitle) {
        List<Song> out = new ArrayList<>();
        if (context == null || targetBpm <= 0) return out;
        File dir = new File(context.getApplicationContext().getFilesDir(), "audio_features");
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File file : files) {
            if (file == null || !file.getName().endsWith(".json")) continue;
            try {
                byte[] b = new byte[(int) file.length()];
                InputStream in = new java.io.FileInputStream(file);
                int n = in.read(b); in.close();
                Features f = fromJson(new JSONObject(new String(b, 0, n, "UTF-8")));
                if (f.bpm > 0 && Math.abs(f.bpm - targetBpm) <= 10f
                        && !f.songTitle.equals(excludeTitle)) {
                    out.add(new Song("", f.songMid, f.songTitle, f.songArtist, "", "", "", 0));
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }
}
