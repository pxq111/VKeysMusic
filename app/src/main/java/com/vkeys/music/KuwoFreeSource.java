package com.vkeys.music;

import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 酷我「车机版」免 VIP 通道，作为一个额外音源与现有 {@link KuwoParserSource} 并行竞速。
 *
 * <p>与主酷我音源（DES 加密网关）走的是两条完全不同的路。这里用的是从「适配工具箱」脱壳产物里
 * 还原出来、并经真机实测的官方低权限客户端接口：</p>
 *
 * <pre>
 * http://nmobi.kuwo.cn/mobi.s?f=web
 *     &amp;source=kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk   ← 诺威达车机版身份
 *     &amp;type=convert_url_with_sign
 *     &amp;rid=&lt;纯数字rid&gt;
 *     &amp;user=0                                        ← 决定性参数，缺了就只返回 11 秒占位音频
 *     &amp;br=128kmp3
 *     &amp;from=PC
 * </pre>
 *
 * <p>实测：手表版 source（kwwear）或车机版但不带 user=0，对绝大多数 VIP 歌曲只返回同一段
 * 185KB / 11 秒占位音频（md5=86e42315600b）；车机版 + user=0 则对周杰伦 30/30 首全部返回
 * 各自不同的真实音频（3~5MB），且无需登录、无需 VIP、无需客户端算签名（sign 由服务端生成）。</p>
 *
 * <p>占位风险由路由层现有的 duration gate 兜底：占位只有 11 秒，与歌曲真实时长差得远，会被
 * 直接判 mismatch 并尝试下一条候选，所以这里不必为检测占位而下载音频流。</p>
 */
public class KuwoFreeSource extends MusicSource {
    private static final String TAG = "VKeysKuwoFree";
    private static final String CONVERT = "http://nmobi.kuwo.cn/mobi.s?f=web"
            + "&source=kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk"
            + "&type=convert_url_with_sign&rid=%s&user=0&br=128kmp3&from=PC";
    /** 搜索命中与目标的时长差超过它就视为另一个录音版本。 */
    private static final int MAX_DISTANCE_MS = 12000;
    private static final int MAX_CANDIDATES = 3;
    private static final int CONNECT_MS = 3000;
    private static final int READ_MS = 3500;

    public KuwoFreeSource() {
        super("kuwo_free", "酷我 · 车机免VIP",
                "车机版低权限通道（user=0），VIP 歌曲真实直链，无需登录", false, false);
    }

    @Override
    public boolean isStrictDuration() {
        return true;
    }

    @Override
    public String playbackLabel() {
        return "酷我车机";
    }

    @Override
    public Map<String, String> playbackHeaders() {
        // 与酷我主音源共用抓包得到的一组 CDN 头，缺 Icy-MetaData 会被 403。
        return KuwoParser.playbackHeaders();
    }

    @Override
    public String resolve(Song song) throws Exception {
        List<String> urls = candidates(song);
        if (urls.isEmpty()) throw new IOException("酷我车机通道无可用直链");
        return urls.get(0);
    }

    @Override
    public List<String> candidates(Song song) throws Exception {
        if (song == null) throw new IOException("没有歌曲信息");
        String keyword = (song.title + " " + SongMatch.mainArtist(song.artist)).trim();
        if (keyword.isEmpty()) throw new IOException("缺少歌名，无法搜索酷我");

        List<KuwoParser.Track> matches = searchMatches(song, keyword);
        if (matches.isEmpty()) throw new IOException("酷我车机通道无匹配歌曲");

        List<String> result = new ArrayList<>();
        long started = android.os.SystemClock.elapsedRealtime();
        for (KuwoParser.Track track : matches) {
            try {
                String url = resolveById(track.rid);
                if (url != null && !url.isEmpty()) {
                    result.add(url);
                    Log.i(TAG, "hit rid=" + track.rid + " " + track.title + " in "
                            + (android.os.SystemClock.elapsedRealtime() - started) + "ms");
                }
                if (result.size() >= MAX_CANDIDATES) break;
            } catch (IOException e) {
                Log.w(TAG, "resolve rid=" + track.rid + " failed: " + e.getMessage());
            }
        }
        if (result.isEmpty()) throw new IOException("酷我车机通道无可用直链");
        return result;
    }

    /** 搜索并按标题/歌手/专辑/时长打分排序，规则与主酷我音源一致。 */
    private List<KuwoParser.Track> searchMatches(Song song, String keyword) {
        List<KuwoParser.Track> result = new ArrayList<>();
        List<KuwoParser.Track> hits;
        try {
            hits = KuwoParser.search(keyword);
        } catch (Exception e) {
            Log.w(TAG, "search '" + keyword + "' failed: " + e.getMessage());
            return result;
        }
        for (KuwoParser.Track track : hits) {
            int score = SongMatch.score(song, track.title, track.artist, track.album,
                    track.durationMs);
            if (score < SongMatch.THRESHOLD) continue;
            if (track.durationMs > 0
                    && SongMatch.distance(song, track.durationMs) > MAX_DISTANCE_MS) continue;
            result.add(track);
        }
        final Song target = song;
        result.sort((a, b) -> Integer.compare(
                SongMatch.distance(target, a.durationMs),
                SongMatch.distance(target, b.durationMs)));
        return result;
    }

    /** 把一个纯数字 rid 换成带时效签名的真实播放地址。 */
    private static String resolveById(String rid) throws IOException {
        if (rid == null || rid.trim().isEmpty()) throw new IOException("空 rid");
        String clean = rid.trim();
        if (clean.toLowerCase(Locale.US).startsWith("music_")) {
            clean = clean.substring(6);
        }
        String url = String.format(Locale.US, CONVERT, Http.encode(clean));
        String body = Http.getJson(url, "", "", CONNECT_MS, READ_MS);
        try {
            JSONObject root = new JSONObject(KuwoParser.normaliseKuwoJson(body));
            int code = root.optInt("code", -1);
            if (code != 200) {
                throw new IOException("code=" + code + " " + root.optString("msg", ""));
            }
            JSONObject data = root.optJSONObject("data");
            String playUrl = data == null ? "" : data.optString("url", "");
            // org.json 已把 \u0026 解成 &，这里只是再兜底一次历史转义形态。
            playUrl = playUrl.replace("\\u0026", "&").replace("\\/", "/");
            if (playUrl.isEmpty()) throw new IOException("返回中没有 url");
            return playUrl;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("解析失败: " + e.getMessage());
        }
    }
}
