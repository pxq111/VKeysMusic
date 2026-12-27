package com.vkeys.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 音乐档案元数据接口：
 *  - 专辑匹配：网易云 cloudsearch/pc（歌名/歌手/原专辑名打分）→ /api/v1/album/{id}?limit=100（未被 -462 风控的 v1 接口）。
 *  - 创作背景：百度百科公开卡片接口（国内直连秒回，带音乐词条过滤，避免同名词条歧义）。
 *  - 并发请求合并（所有等待回调统一收到结果），失败/空结果绝不写永久缓存，下次自动重试。
 */
final class MusicDossierApi {
    private static final String PREFS = "music_dossier_cache";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);

    interface Callback {
        void onAlbum(AlbumInfo info); // info 为 null 表示本次拉取失败，可重试
    }

    static final class AlbumInfo {
        String albumId = "";
        String albumName = "";
        String artistName = "";
        String coverUrl = "";
        String publishDate = "";
        String company = "";
        String tags = "";
        String description = "";
        String wikiText = ""; // 国内可达的百科创作背景摘要（百度百科）
        List<Song> tracks = new ArrayList<>();
    }

    private static final Map<String, List<Callback>> WAITERS = new HashMap<>();
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    private MusicDossierApi() {
    }

    static void fetchAsync(Context context, final Song song, final Callback cb) {
        submit(context, song, cb, false);
    }

    /** 后台预热：只拉数据写缓存，不回调界面。 */
    static void warmUpAsync(Context context, final Song song) {
        submit(context, song, null, true);
    }

    private static void submit(Context context, final Song song, final Callback cb, boolean warm) {
        if (context == null || song == null) return;
        final Context app = context.getApplicationContext();
        final String key = cacheKey(song);
        AlbumInfo cached = readCached(app, key);
        if (cached != null) {
            if (cb != null) MAIN.post(() -> cb.onAlbum(cached));
            return;
        }
        boolean startJob = false;
        synchronized (WAITERS) {
            List<Callback> list = WAITERS.get(key);
            if (list == null) { list = new ArrayList<>(); WAITERS.put(key, list); }
            if (cb != null) list.add(cb);
            if (!IN_FLIGHT.contains(key)) {
                IN_FLIGHT.add(key);
                startJob = true;
            }
        }
        if (!startJob) return; // 已在拉取中，本回调已挂入等待队列，完成时会收到通知

        POOL.execute(() -> {
            AlbumInfo info = null;
            try {
                info = fetchNeteaseAlbum(app, song);
                if (info == null) info = new AlbumInfo();
                // 创作背景：百度百科（优先纯歌名，过滤非音乐词条；必要时带“歌曲”后缀重试）
                String baike = fetchBaikeSummary(app, song);
                if (!baike.isEmpty()) info.wikiText = baike;
                // 只有拿到实质内容才写缓存（空壳绝不写缓存，下次自动重试）
                boolean hasSubstance = info.description.length() > 20
                        || info.wikiText.length() > 20
                        || !info.tracks.isEmpty();
                if (!hasSubstance) info = null;
                else writeCached(app, key, info);
            } catch (Exception ignored) {
            }
            IN_FLIGHT.remove(key);
            List<Callback> callbacks;
            synchronized (WAITERS) {
                callbacks = WAITERS.remove(key);
            }
            final AlbumInfo result = info;
            if (callbacks != null) {
                for (Callback c : callbacks) {
                    MAIN.post(() -> c.onAlbum(result));
                }
            }
        });
    }

    private static String cacheKey(Song song) {
        return "v2_" + Integer.toHexString((safe(song.title) + "|" + safe(song.artist)).hashCode());
    }

    /** 清洗搜索词：去掉【】前缀、Live/remix 后缀与 feat. 标注，避免脏关键词导致搜索无结果。 */
    static String cleanTitle(String raw) {
        if (raw == null) return "";
        String t = raw.replaceAll("【.*?】|\\[.*?\\]", " ")
                .replaceAll("(?i)\\((live|remix|cover|inst)[^)]*\\)", " ")
                .replaceAll("（(现场|翻唱|伴奏|纯音乐)[^）]*）", " ")
                .replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? raw.trim() : t;
    }

    private static String cleanArtist(String raw) {
        if (raw == null) return "";
        String a = raw.replaceAll("(?i)\\s+(feat\\.?|ft\\.?).*$", "")
                .replaceAll("[;；/].*$", " ").trim();
        return a;
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.US).replaceAll("[\\s·・,，。'\"“”\\-—_()（）\\[\\]【】!！?？~～]", "");
    }

    private static AlbumInfo fetchNeteaseAlbum(Context app, Song song) {
        try {
            String title = cleanTitle(song.title);
            String artist = cleanArtist(song.artist);
            String keyword = title + (artist.isEmpty() ? "" : " " + artist);
            String cookie = CookieStore.cookie(app, CookieStore.NETEASE);

            String body = searchSongs(keyword, cookie);
            JSONObject root = new JSONObject(body);
            if (root.optInt("code", 200) != 200 && root.optJSONObject("result") == null) return null;
            JSONArray arr = root.optJSONObject("result") != null
                    ? root.optJSONObject("result").optJSONArray("songs") : null;

            String albumId = "";
            String matchedTrackArtist = "";
            int bestScore = 0;
            String normWantTitle = norm(title);
            String normWantArtist = norm(artist);
            String normWantAlbum = norm(song.album);

            if (arr != null) {
                for (int i = 0; i < Math.min(arr.length(), 12); i++) {
                    JSONObject s = arr.optJSONObject(i);
                    if (s == null) continue;
                    JSONObject al = s.optJSONObject("al");
                    if (al == null) al = s.optJSONObject("album");
                    if (al == null) continue;
                    String aid = al.optString("id", "");
                    if (aid.isEmpty() || "0".equals(aid)) continue;

                    String tName = s.optString("name", "");
                    String nT = norm(tName);
                    int score = 0;
                    if (!normWantTitle.isEmpty() && nT.equals(normWantTitle)) score += 120;
                    else if (!normWantTitle.isEmpty() && nT.contains(normWantTitle)) score += 55;

                    JSONArray ar = s.optJSONArray("ar");
                    if (ar == null) ar = s.optJSONArray("artists");
                    String tArtist = ar != null ? joinArtists(ar) : "";
                    String nAr = norm(tArtist);
                    if (!normWantArtist.isEmpty() && !nAr.isEmpty()
                            && (nAr.contains(normWantArtist) || normWantArtist.contains(nAr))) {
                        score += 65;
                    }
                    String alName = al.optString("name", "");
                    if (!normWantAlbum.isEmpty() && norm(alName).equals(normWantAlbum)) score += 90;
                    // 惩罚明显同名歌曲翻唱合集（曲名与专辑名完全同名的单曲碟在专辑匹配合理，但优先原专辑）
                    if (score > bestScore) {
                        bestScore = score;
                        albumId = aid;
                        matchedTrackArtist = tArtist;
                    }
                }
            }

            // 次兜底：用 Song 自带的 album 字段直接搜专辑名（type=10）
            if (albumId.isEmpty() && song.album != null && !song.album.trim().isEmpty()) {
                String ab = Http.getJson("https://music.163.com/api/cloudsearch/pc?s="
                        + Http.encode(song.album.trim()) + "&type=10&limit=5",
                        "https://music.163.com/", cookie, 4500, 6500);
                JSONArray albums = new JSONObject(ab).optJSONObject("result") != null
                        ? new JSONObject(ab).optJSONObject("result").optJSONArray("albums") : null;
                if (albums != null) {
                    for (int i = 0; i < albums.length(); i++) {
                        JSONObject a = albums.optJSONObject(i);
                        if (a != null && norm(a.optString("name")).equals(normWantAlbum)) {
                            albumId = a.optString("id", "");
                            break;
                        }
                    }
                    if (albumId.isEmpty() && albums.length() > 0) {
                        albumId = albums.optJSONObject(0).optString("id", "");
                    }
                }
            }

            if (albumId.isEmpty()) return null;

            // v1 专辑详情接口（实测无 -462 风控、含完整 description 与 tracks）
            JSONObject aRoot;
            try {
                String aj = Http.getJson("https://music.163.com/api/v1/album/" + albumId + "?limit=100",
                        "https://music.163.com/", cookie, 5000, 8000);
                aRoot = new JSONObject(aj);
            } catch (Exception e) {
                String aj = Http.getJson("https://interface.music.163.com/api/album/" + albumId,
                        "https://music.163.com/", cookie, 5000, 8000);
                aRoot = new JSONObject(aj);
            }
            JSONObject album = aRoot.optJSONObject("album");
            if (album == null) return null;
            // v1 接口曲目在顶层 songs，interface 旧接口在 album.songs
            JSONArray songsArr = aRoot.optJSONArray("songs");
            if (songsArr == null || songsArr.length() == 0) songsArr = album.optJSONArray("songs");

            AlbumInfo out = new AlbumInfo();
            out.albumId = albumId;
            out.albumName = album.optString("name", "").trim();
            out.coverUrl = album.optString("picUrl", "");
            long pub = album.optLong("publishTime", 0L);
            if (pub > 0) {
                out.publishDate = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(new Date(pub));
            }
            out.company = album.optString("company", "").trim();
            out.description = cleanText(album.optString("description", ""));
            if (out.description.isEmpty()) out.description = cleanText(album.optString("briefDesc", ""));
            if (out.description.length() > 2400) out.description = out.description.substring(0, 2400) + "…";
            out.tags = joinTags(album.optJSONArray("tags"));

            JSONArray artists = album.optJSONArray("artists");
            if (artists == null || artists.length() == 0) artists = album.optJSONArray("ar");
            out.artistName = artists != null && artists.length() > 0 ? joinArtists(artists)
                    : (!matchedTrackArtist.isEmpty() ? matchedTrackArtist
                    : (album.optJSONObject("artist") != null ? album.optJSONObject("artist").optString("name", "") : artist));

            if (songsArr != null) {
                for (int i = 0; i < Math.min(songsArr.length(), 80); i++) {
                    JSONObject tr = songsArr.optJSONObject(i);
                    if (tr == null) continue;
                    String tName = tr.optString("name", "").trim();
                    if (tName.isEmpty()) continue;
                    String tArtist = joinArtists(tr.optJSONArray("ar"));
                    if (tArtist.isEmpty()) tArtist = joinArtists(tr.optJSONArray("artists"));
                    if (tArtist.isEmpty()) tArtist = out.artistName;
                    JSONObject alObj = tr.optJSONObject("al");
                    if (alObj == null) alObj = tr.optJSONObject("album");
                    String tCover = alObj != null ? alObj.optString("picUrl", "") : out.coverUrl;
                    int durMs = tr.optInt("dt", tr.optInt("duration", 0));
                    if (durMs < 0) durMs = 0;
                    int dur = durMs > 10000 ? durMs / 1000 : durMs;
                    out.tracks.add(new Song("", "", tName, tArtist, out.albumName, "", tCover, "", dur));
                }
            }
            if (out.albumName.isEmpty() && out.tracks.isEmpty()) return null;
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static String searchSongs(String keyword, String cookie) throws Exception {
        String path = "/api/cloudsearch/pc?s=" + Http.encode(keyword) + "&type=1&limit=10";
        try {
            return Http.getJson("https://interface.music.163.com" + path,
                    "https://music.163.com/", cookie, 4500, 6500);
        } catch (Exception e) {
            return Http.getJson("https://music.163.com" + path,
                    "https://music.163.com/", cookie, 4500, 6500);
        }
    }

    /** 百度百科公开 LemmaCard 接口：国内直连秒回，过滤非音乐词条防止同名歧义（如“青花瓷”瓷器释义）。 */
    private static String fetchBaikeSummary(Context app, Song song) {
        String title = cleanTitle(song.title);
        if (title.length() < 2) return "";
        String artist = cleanArtist(song.artist);
        String[] queries = {title, title + " 歌曲"};
        for (String q : queries) {
            try {
                String url = "https://baike.baidu.com/api/openapi/BaikeLemmaCardApi?scope=103&format=json"
                        + "&appid=379020&bk_length=520&bk_key=" + Http.encode(q);
                String body = Http.getJson(url, "https://baike.baidu.com/", "", 3000, 4500);
                JSONObject o = new JSONObject(body.trim());
                String abs = o.optString("abstract", "").trim();
                if (abs.isEmpty()) continue;
                boolean musicLike = abs.contains("歌曲") || abs.contains("演唱") || abs.contains("专辑")
                        || abs.contains("作词") || abs.contains("作曲");
                if (!musicLike && !artist.isEmpty() && abs.contains(artist)) musicLike = true;
                if (musicLike) return cleanText(abs);
            } catch (Exception ignored) {
            }
        }
        return "";
    }

    private static String safe(String s) { return s == null ? "" : s; }

    private static String cleanText(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("<[^>]+>", "")
                .replaceAll("\\r\\n?", "\n").replaceAll("[ \\t]{2,}", " ").trim();
    }

    private static String joinTags(JSONArray arr) {
        if (arr == null || arr.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            Object item = arr.opt(i);
            String s = item instanceof JSONObject ? ((JSONObject) item).optString("name", "") : String.valueOf(item);
            if (s == null || s.trim().isEmpty() || "null".equals(s)) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(s.trim());
        }
        return sb.toString();
    }

    private static String joinArtists(JSONArray arr) {
        if (arr == null || arr.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String n = o.optString("name", "").trim();
            if (n.isEmpty()) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(n);
        }
        return sb.toString();
    }

    private static void writeCached(Context app, String key, AlbumInfo info) {
        try {
            JSONObject o = new JSONObject();
            o.put("albumId", info.albumId);
            o.put("albumName", info.albumName);
            o.put("artistName", info.artistName);
            o.put("coverUrl", info.coverUrl);
            o.put("publishDate", info.publishDate);
            o.put("company", info.company);
            o.put("tags", info.tags);
            o.put("description", info.description);
            o.put("wikiText", info.wikiText);
            JSONArray tr = new JSONArray();
            for (Song s : info.tracks) {
                JSONObject t = new JSONObject();
                t.put("title", s.title);
                t.put("artist", s.artist);
                t.put("album", s.album);
                t.put("cover", s.cover);
                t.put("durationSec", s.durationSec);
                tr.put(t);
            }
            o.put("tracks", tr);
            app.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(key, o.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static AlbumInfo readCached(Context app, String key) {
        try {
            String raw = app.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(key, "");
            if (raw.isEmpty()) return null;
            JSONObject o = new JSONObject(raw);
            AlbumInfo info = new AlbumInfo();
            info.albumId = o.optString("albumId", "");
            info.albumName = o.optString("albumName", "");
            info.artistName = o.optString("artistName", "");
            info.coverUrl = o.optString("coverUrl", "");
            info.publishDate = o.optString("publishDate", "");
            info.company = o.optString("company", "");
            info.tags = o.optString("tags", "");
            info.description = o.optString("description", "");
            info.wikiText = o.optString("wikiText", "");
            JSONArray tr = o.optJSONArray("tracks");
            if (tr != null) {
                for (int i = 0; i < tr.length(); i++) {
                    JSONObject t = tr.optJSONObject(i);
                    if (t == null) continue;
                    info.tracks.add(new Song("", "", t.optString("title"), t.optString("artist"),
                            t.optString("album"), "", t.optString("cover"), "", t.optInt("durationSec", 0)));
                }
            }
            return info;
        } catch (Exception e) {
            return null;
        }
    }
}
