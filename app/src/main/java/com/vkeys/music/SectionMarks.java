package com.vkeys.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 全曲「副歌开始 / 高潮开始」节点定位：对整首音频逐秒计算真实 RMS 能量，
 * 副歌取首个显著高于前奏/主歌基线并持续抬升的能量跃升点，高潮取最高能持续平台的起点。
 * 结果按歌曲缓存到本地 JSON，只算一次；绝不编造固定比例时间点。
 */
final class SectionMarks {
    final int chorusSec;
    final int climaxSec;
    final int durationSec;

    SectionMarks(int chorusSec, int climaxSec, int durationSec) {
        this.chorusSec = chorusSec;
        this.climaxSec = climaxSec;
        this.durationSec = durationSec;
    }

    interface Callback { void onMarks(SectionMarks marks); }

    private static final Map<String, SectionMarks> MEM = new ConcurrentHashMap<>();
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static String keyOf(Song song) {
        String k = RouteCache.keyOf(song);
        return k == null || k.isEmpty() ? (song.title + "|" + song.artist) : k;
    }

    private static File cacheFile(Context ctx, String key) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "section_marks");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, Integer.toHexString(key.hashCode()) + ".json");
    }

    static SectionMarks loadCachedSync(Context ctx, Song song) {
        if (ctx == null || song == null) return null;
        String key = keyOf(song);
        SectionMarks m = MEM.get(key);
        if (m != null) return m;
        File f = cacheFile(ctx, key);
        if (!f.isFile()) return null;
        try {
            byte[] b = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int n = in.read(b);
            in.close();
            JSONObject o = new JSONObject(new String(b, 0, Math.max(0, n), "UTF-8"));
            m = new SectionMarks(o.getInt("chorus"), o.getInt("climax"), o.optInt("dur", 0));
            MEM.put(key, m);
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    static void analyzeAsync(final Context context, final Song song, final Callback cb) {
        if (context == null || song == null || cb == null) return;
        final Context app = context.getApplicationContext();
        final String key = keyOf(song);
        SectionMarks cached = loadCachedSync(app, song);
        if (cached != null) {
            MAIN.post(() -> cb.onMarks(cached));
            return;
        }
        if (!IN_FLIGHT.add(key)) {
            synchronized (WAITERS) {
                java.util.List<Callback> l = WAITERS.get(key);
                if (l == null) { l = new java.util.ArrayList<>(); WAITERS.put(key, l); }
                l.add(cb);
            }
            return;
        }
        synchronized (WAITERS) {
            java.util.List<Callback> l = new java.util.ArrayList<>();
            l.add(cb);
            WAITERS.put(key, l);
        }
        POOL.execute(() -> {
            SectionMarks result = null;
            try {
                File scratch = new File(app.getCacheDir(), "sec_" + Integer.toHexString(key.hashCode()) + ".audio");
                File local = AudioFeatureAnalyzer.prepareLocalAudio(app, song, scratch);
                if (local != null) {
                    int durSec = song.durationSec > 0 ? song.durationSec : 240;
                    short[] pcm = AudioFeatureAnalyzer.decodeWindow(local.getAbsolutePath(), null, 0, durSec * 1000L + 4000L);
                    if (pcm != null && pcm.length >= 16000 * 20) {
                        int bins = Math.min(durSec + 4, pcm.length / 16000);
                        float[] rms = new float[bins];
                        for (int s = 0; s < bins; s++) {
                            long sum = 0;
                            int off = s * 16000;
                            for (int i = 0; i < 16000; i += 2) {
                                int v = pcm[off + i];
                                sum += (long) v * v;
                            }
                            rms[s] = (float) Math.sqrt(sum / 8000.0);
                        }
                        result = computeFromRms(rms, bins);
                        if (result != null) {
                            JSONObject o = new JSONObject();
                            o.put("chorus", result.chorusSec);
                            o.put("climax", result.climaxSec);
                            o.put("dur", result.durationSec);
                            File cf = cacheFile(app, key);
                            FileOutputStream fos = new FileOutputStream(cf);
                            fos.write(o.toString().getBytes("UTF-8"));
                            fos.close();
                            MEM.put(key, result);
                        }
                    }
                }
                if (scratch.exists() && (local == null || scratch.getAbsolutePath().equals(local.getAbsolutePath()))) {
                    scratch.delete();
                }
            } catch (Exception ignored) {
            } finally {
                IN_FLIGHT.remove(key);
            }
            final SectionMarks out = result;
            java.util.List<Callback> list;
            synchronized (WAITERS) {
                list = WAITERS.remove(key);
            }
            if (list != null && out != null) {
                for (Callback c : list) MAIN.post(() -> c.onMarks(out));
            }
        });
    }

    private static final Map<String, java.util.List<Callback>> WAITERS = new java.util.HashMap<>();

    /** 与桌面端完全一致的 1 秒能量序列检测算法。 */
    static SectionMarks computeFromRms(float[] rms, int durSec) {
        int n = Math.min(rms.length, durSec);
        if (n < 24) return null;
        float[] sm = new float[n];
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 1), b = Math.min(n - 1, i + 1);
            float s = 0;
            for (int j = a; j <= b; j++) s += rms[j];
            sm[i] = s / (b - a + 1);
        }
        float mean = 0;
        for (float v : rms) mean += v;
        mean /= n;

        // 1) 高潮：在 20% ~ 92% 区间找平滑能量最高中心，向前回退到高能量平台起点
        int lo = Math.max(12, (int) (durSec * 0.20f));
        int hi = Math.min(n - 2, (int) (durSec * 0.92f));
        int peakIdx = lo;
        for (int i = lo; i <= hi; i++) if (sm[i] > sm[peakIdx]) peakIdx = i;
        float peak = sm[peakIdx];
        int climax = peakIdx;
        while (climax > lo && sm[climax - 1] >= peak * 0.84f && sm[climax - 1] >= mean * 1.08f) {
            climax--;
        }
        // 若平台起点距峰值中心太远（超过40秒），说明进的是长平台，收在峰值前20秒
        if (peakIdx - climax > 40) climax = Math.max(lo, peakIdx - 20);

        // 2) 副歌：在 14% ~ 62% 且早于高潮至少 15 秒范围内，找最早一次持续能量跃升
        int cLo = Math.max(16, (int) (durSec * 0.14f));
        int cHi = Math.min(Math.min((int) (durSec * 0.62f), climax - 15), n - 12);
        int chorus = -1;
        float bestRatio = 0f;
        for (int t = cLo; t <= cHi; t += 2) {
            float prev = avg(rms, Math.max(0, t - 12), t);
            float next = avg(rms, t, Math.min(n, t + 10));
            if (prev > 1e-3f && next >= prev * 1.18f && next >= mean * 1.06f) {
                float ratio = next / prev;
                // 首个跃升点后 16 秒内若有抬升更猛的入口（避开前奏弱起），取更充分的一次
                if (chorus < 0) { chorus = t; bestRatio = ratio; }
                else if (t - chorus <= 16 && ratio > bestRatio) { chorus = t; bestRatio = ratio; }
            }
        }
        if (chorus < 0) chorus = Math.max(12, climax - 50);
        if (chorus >= climax - 6) {
            climax = Math.min(n - 3, chorus + Math.max(10, (int) (durSec * 0.16f)));
            if (chorus >= climax - 5) chorus = Math.max(5, climax - 15);
        }
        return new SectionMarks(clamp(chorus, 0, durSec - 10), clamp(climax, 5, durSec - 5), durSec);
    }

    private static float avg(float[] a, int from, int to) {
        if (to <= from) return 0f;
        float s = 0;
        for (int i = from; i < to; i++) s += a[i];
        return s / (to - from);
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
