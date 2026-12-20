package com.vkeys.music;

import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 栖弦 Dev1.1.2 蛊（橘子版）音源的 Java 适配。
 *
 * <p>原脚本（Gitee: wandaoyouyan/lx-music）是洛雪/MusicFree 的 JS 自定义源，只提供 musicUrl
 * 一个 action：把歌曲 ID 换成播放直链，本身不提供搜索。这与 VKeys 的 {@link MusicSource}
 * 契约一致，所以这里静态复刻它实际调用的接口，而不是在 App 里执行任意 JS（项目纪律禁止）。</p>
 *
 * <p>脚本内置了几十个子源，2026-12-20 从本机实测：只有「迟言 cyapi」仍返回真实 QQ 音乐
 * 直链（stream.qqmusic.qq.com），其余 ikun（410）、海棠（签名校验）、西瓜糖（超时）、
 * 明明（401）、云汐（已关闭）都已失效。因此这里只接入仍可用的迟言子源；它失效后
 * 竞速的其他音源照常工作，不会把整首歌卡死。</p>
 */
public class QixianSource extends MusicSource {
    private static final String TAG = "VKeysQixian";
    /** 原脚本里的 CHIYAN_KEY —— 迟言接口的公开 key。 */
    private static final String API_KEY =
            "199c87dfb00e56ff8fd604c8adadafcece8f08d490a327ba78067bc1a3736663";
    private static final String ENDPOINT = "https://cyapi.top/API/qq_music.php";
    private static final int CONNECT_MS = 2000;
    private static final int READ_MS = 4500;

    public QixianSource() {
        super("qixian", "栖弦·迟言",
                "栖弦 Dev1.1.2 蛊（橘子版）· 迟言子源，QQ mid 换真实直链", false, false);
    }

    @Override
    public boolean isStrictDuration() {
        // 与原音源一致：必须是同 mid 的完整正片，试听/错版由时长校验拦下。
        return true;
    }

    @Override
    public String playbackLabel() {
        return "栖弦·迟言";
    }

    @Override
    public long firstAttemptTimeoutMs() {
        return 5000L;
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException(name + " 无可用直链");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song == null || song.mid == null || song.mid.trim().isEmpty()
                || song.mid.startsWith("bili:")) {
            throw new IOException("缺少 QQ mid");
        }
        // 原脚本 320k 子源：quality=320k（实测 flac/m4a 参数返回的仍是同一条 320k mp3）。
        String url = ENDPOINT + "?apikey=" + API_KEY + "&type=json&mid="
                + Http.encode(song.mid.trim()) + "&quality=320k";
        String body = Http.getJson(url, "", null, CONNECT_MS, READ_MS);
        JSONObject root = new JSONObject(body);
        String direct = Song.str(root, "url");
        if (!isQqDirect(direct)) {
            Log.i(TAG, "栖弦未返回有效直链 mid=" + song.mid);
            throw new IOException("栖弦未返回有效直链");
        }
        return Collections.singletonList(direct);
    }

    /** 与原脚本的 hostOk('tx') 白名单一致：假链接/跳转页一律不算可取。 */
    private static boolean isQqDirect(String url) {
        if (url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        return lower.contains("stream.qqmusic.qq.com") || lower.contains("qqmusic.qq.com")
                || lower.contains("bdycdn.cn") || lower.contains("bdycdn.com")
                || lower.contains("tc.qq.com") || lower.contains("ws.stream.qqmusic.qq.com");
    }
}
