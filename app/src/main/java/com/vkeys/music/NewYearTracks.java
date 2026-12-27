package com.vkeys.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 「元旦限定 · 2027」写死的 40 首固定曲目（歌名 + 指定歌手）与自动补全。
 *
 * <p>选曲方向：春晚常驻歌手与春晚舞台代表作、央妈晚会常客，加上华语乐坛天王天后经典与欧美乐坛巨星金曲。
 * 曲目顺序与歌名写死；mid / 封面 / 专辑 / 时长通过后台自动补全（开屏预热与打开歌单页时触发），
 * 补全结果持久化在独立 SharedPreferences，下次直接秒出封面和时长，不写入 {@link PlaylistStore}。</p>
 */
final class NewYearTracks {

    static final String PLAYLIST_ID = "newyear_2027";
    static final String PLAYLIST_NAME = "元旦限定 · 2027";

    private static final String PREFS = "newyear_playlist_cache";
    private static final String KEY_LIST = "resolved_tracks_v1";

    private static final String[][] TRACKS = {
            {"恭喜发财", "刘德华"},
            {"好运来", "祖海"},
            {"欢乐中国年", "孙悦"},
            {"恭喜恭喜", "卓依婷"},
            {"财神到", "许冠杰"},
            {"常回家看看", "陈红"},
            {"最炫民族风", "凤凰传奇"},
            {"冬天里的一把火", "费翔"},
            {"一剪梅", "费玉清"},
            {"套马杆", "乌兰图雅"},
            {"天路", "韩红"},
            {"如愿", "王菲"},
            {"大鱼", "周深"},
            {"青花瓷", "周杰伦"},
            {"少年中国说", "张杰"},
            {"春暖花开", "那英"},
            {"孤勇者", "陈奕迅"},
            {"红日", "李克勤"},
            {"精忠报国", "屠洪刚"},
            {"大约在冬季", "齐秦"},
            {"明天会更好", "群星"},
            {"海阔天空", "BEYOND"},
            {"朋友", "周华健"},
            {"我相信", "杨培安"},
            {"我的未来不是梦", "张雨生"},
            {"爱拼才会赢", "叶启田"},
            {"光阴的故事", "罗大佑"},
            {"平凡之路", "朴树"},
            {"勇气", "梁静茹"},
            {"夜空中最亮的星", "逃跑计划"},
            {"一路生花", "温奕心"},
            {"逆光", "孙燕姿"},
            {"月亮代表我的心", "邓丽君"},
            {"难忘今宵", "李谷一"},
            {"My Heart Will Go On", "Céline Dion"},
            {"My Love", "Westlife"},
            {"Viva La Vida", "Coldplay"},
            {"Believer", "Imagine Dragons"},
            {"Counting Stars", "OneRepublic"},
            {"Heal the World", "Michael Jackson"},
    };

    interface Listener {
        /** 主线程回调：songs 为当前快照，done 为已有曲库 mid 的曲目数，total 为总数。 */
        void onTracksUpdated(List<Song> songs, int done, int total);
    }

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Set<Integer> IN_FLIGHT = Collections.synchronizedSet(new HashSet<Integer>());
    private static final List<Listener> LISTENERS = new ArrayList<>();

    private NewYearTracks() {
    }

    private static Song baseAt(int i) {
        return new Song("newyear_" + (i + 1), "", TRACKS[i][0], TRACKS[i][1], "", "", "", 0);
    }

    /** 返回当前已补全程度合并后的完整 40 首列表（与写死顺序一致，缺 mid 的留待补全）。 */
    static List<Song> cachedSongs(Context context) {
        List<Song> merged = new ArrayList<>();
        for (int i = 0; i < TRACKS.length; i++) merged.add(baseAt(i));
        if (context == null) return merged;
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<Song> saved = Song.decodeList(sp.getString(KEY_LIST, ""));
        boolean[] used = new boolean[saved.size()];
        for (int i = 0; i < TRACKS.length; i++) {
            String wanted = TRACKS[i][0];
            for (int j = 0; j < saved.size(); j++) {
                Song s = saved.get(j);
                if (!used[j] && s.hasMid() && wanted.equals(s.title)) {
                    merged.set(i, s);
                    used[j] = true;
                    break;
                }
            }
        }
        return merged;
    }

    static int resolvedCount(List<Song> songs) {
        int n = 0;
        if (songs != null) {
            for (Song s : songs) if (s != null && s.hasMid()) n++;
        }
        return n;
    }

    static void addListener(Listener listener) {
        synchronized (LISTENERS) {
            if (!LISTENERS.contains(listener)) LISTENERS.add(listener);
        }
    }

    static void removeListener(Listener listener) {
        synchronized (LISTENERS) {
            LISTENERS.remove(listener);
        }
    }

    /**
     * 后台自动补全缺少 mid 的曲目（4 线程并发），结果写缓存并在主线程通知所有监听页面。
     * 已补全过的曲目直接跳过，反复调用无副作用。
     */
    static void warmUpAsync(final Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        SongResolver.attach(app);
        final List<Song> snapshot = cachedSongs(app);
        final List<Integer> todo = new ArrayList<>();
        synchronized (LOCK) {
            for (int i = 0; i < TRACKS.length; i++) {
                if (!snapshot.get(i).hasMid() && !IN_FLIGHT.contains(i)) {
                    IN_FLIGHT.add(i);
                    todo.add(i);
                }
            }
        }
        if (todo.isEmpty()) return;
        for (final Integer indexObj : todo) {
            final int index = indexObj;
            POOL.execute(() -> {
                Song resolved;
                try {
                    resolved = SongResolver.resolve(baseAt(index));
                } catch (Throwable t) {
                    resolved = baseAt(index);
                }
                if (resolved == null) resolved = baseAt(index);
                List<Song> copy;
                int done;
                synchronized (LOCK) {
                    List<Song> cur = cachedSongs(app);
                    // 优先保留已经补全到的条目，再写入本线程补全的结果
                    cur.set(index, resolved.hasMid() ? resolved : baseAt(index));
                    try {
                        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                .putString(KEY_LIST, Song.encodeList(cur)).apply();
                    } catch (Throwable ignored) {
                    }
                    done = resolvedCount(cur);
                    copy = new ArrayList<>(cur);
                }
                IN_FLIGHT.remove(index);
                notifyListeners(copy, done, TRACKS.length);
            });
        }
    }

    private static void notifyListeners(final List<Song> songs, final int done, final int total) {
        MAIN.post(() -> {
            List<Listener> snapshot;
            synchronized (LISTENERS) {
                snapshot = new ArrayList<>(LISTENERS);
            }
            for (Listener l : snapshot) {
                try {
                    l.onTracksUpdated(new ArrayList<>(songs), done, total);
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
