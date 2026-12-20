package com.vkeys.music;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * AI song recommendation: the taste snapshot, the prompt, and the answer parser.
 *
 * <p>The transport is gone. Recommendations are now produced by 豆包's own web page driven from
 * a hidden WebView ({@link DoubaoBackground}); this class is what both sides agree on -</p>
 * <ul>
 *   <li>what the user likes ({@link #taste}),</li>
 *   <li>how the question is worded ({@link #buildPrompt}),</li>
 *   <li>how a reply becomes songs ({@link #parseSongs}).</li>
 * </ul>
 *
 * <p>Flow:</p>
 * <ol>
 *   <li>{@link #taste(Context)} reads what the user actually listens to - 最近播放 first, then
 *       红心收藏 - and keeps the most frequent artists plus a handful of concrete songs.</li>
 *   <li>{@link #buildPrompt} asks 豆包 for {@link #MAX_RECOMMENDATIONS} similar tracks <b>as
 *       JSON</b>; {@link DoubaoPrompt#OUTPUT_CONTRACT} spells out the exact shape, because a web
 *       chat has no system message to carry it.</li>
 *   <li>The reply is parsed defensively: a fenced code block, a bare array or an object with a
 *       {@code songs} key are all accepted.</li>
 *   <li>An unparseable reply is reported to the page verbatim instead of being swallowed; the
 *       page keeps whatever list it already had.</li>
 * </ol>
 *
 * <p>The list lives in {@link AiLibraryStore} together with the resolved {@code songmid}s, so
 * opening the page again costs nothing.</p>
 */
final class AiRecommender {
    private static final String TAG = "VKeysAi";
    /** Dedicated tag so `adb logcat -s DoubaoParse` shows exactly what was scraped. */
    private static final String TAG_PARSE = "DoubaoParse";
    private static final String PREFS = "ai_recommendations";
    private static final String KEY_RESULT = "result_json";
    private static final String KEY_SOURCE = "source";
    private static final String KEY_SIGNATURE = "signature";
    private static final String KEY_CREATED = "created_at";

    /** How many tracks a recommendation asks for. The prompt, the parser and the fallback agree. */
    static final int MAX_RECOMMENDATIONS = 20;

    /** Where a recommendation list came from; the UI uses it to be honest with the user. */
    static final String SOURCE_AI = "ai";
    static final String SOURCE_FALLBACK = "fallback";

    private AiRecommender() {
    }

    // ---------------------------------------------------------------------------
    // Taste snapshot
    // ---------------------------------------------------------------------------

    /** What the prompt is built from: the user's most-listened artists and a few song titles. */
    static final class Taste {
        final List<String> artists;
        final List<String> songs;
        final List<String> genres;

        Taste(List<String> artists, List<String> songs, List<String> genres) {
            this.artists = artists == null ? new ArrayList<>() : artists;
            this.songs = songs == null ? new ArrayList<>() : songs;
            this.genres = genres == null ? new ArrayList<>() : genres;
        }

        boolean isEmpty() {
            return artists.isEmpty() && songs.isEmpty();
        }

        /** Stable identity of this snapshot, used to decide whether the cache is still valid. */
        String signature() {
            return "a:" + String.join("|", artists) + ";s:" + String.join("|", songs);
        }

        /** Short human summary for the AI page header, e.g. "周杰伦、林俊杰 +12". */
        String summary() {
            if (artists.isEmpty()) {
                return songs.isEmpty() ? "还没有听歌记录" : String.join("、", songs);
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(2, artists.size()); i++) {
                if (sb.length() > 0) sb.append("、");
                sb.append(artists.get(i));
            }
            int rest = artists.size() - Math.min(2, artists.size());
            if (rest > 0) sb.append(" 等 ").append(artists.size()).append(" 位");
            return sb.toString();
        }
    }

    /**
     * Builds the taste snapshot from local history only: no network, no privacy leak beyond the
     * artist and song names the prompt itself needs.
     */
    static Taste taste(Context context) {
        if (context == null) return new Taste(null, null, null);
        LinkedHashSet<String> artists = new LinkedHashSet<>();
        for (RecentStore.Entry entry : RecentStore.list(context)) {
            addArtistNames(artists, entry.artist);
            if (artists.size() >= 8) break;
        }
        LinkedHashSet<String> songs = new LinkedHashSet<>();
        for (Favorites.Entry entry : Favorites.list(context)) {
            if (!entry.title.trim().isEmpty()) songs.add(entry.title.trim());
            if (songs.size() >= 6) break;
        }
        if (songs.size() < 6) {
            for (RecentStore.Entry entry : RecentStore.list(context)) {
                if (!entry.title.trim().isEmpty()) songs.add(entry.title.trim());
                if (songs.size() >= 6) break;
            }
        }
        // The tag preference on the AI page is a soft hint, not a filter.
        List<String> genres = new ArrayList<>();
        String preferred = AiTaste.chip(context);
        if (!preferred.isEmpty()) genres.add(preferred);
        return new Taste(new ArrayList<>(artists), new ArrayList<>(songs), genres);
    }

    /** Splits "A / B" and "A&B" credit strings and drops obvious non-names. */
    private static void addArtistNames(Set<String> out, String credit) {
        if (credit == null) return;
        String[] parts = credit.split("[/&,、]");
        for (String part : parts) {
            String name = part.trim();
            if (name.isEmpty() || name.length() > 24) continue;
            if ("未知歌手".equals(name) || "群星".equals(name)) continue;
            out.add(name);
        }
    }

    // ---------------------------------------------------------------------------
    // Prompt
    // ---------------------------------------------------------------------------

    static String buildPrompt(Taste taste) {
        StringBuilder sb = new StringBuilder();
        sb.append("我是一个喜欢听");
        List<String> subjects = new ArrayList<>();
        for (String artist : taste.artists) subjects.add(artist);
        for (String song : taste.songs) {
            subjects.add("《" + song + "》");
        }
        if (subjects.isEmpty()) {
            sb.append("华语流行音乐");
        } else {
            sb.append("（");
            sb.append(String.join("、", subjects));
            sb.append("）");
        }
        sb.append("的用户，请给我推荐 ").append(MAX_RECOMMENDATIONS)
                .append(" 首风格相似的歌，用 JSON 格式返回歌名和歌手。");
        if (!taste.genres.isEmpty()) {
            sb.append("\n额外偏好：").append(String.join("、", taste.genres));
        }
        sb.append("\n输出要求：严格只输出 JSON，不要解释，格式为 ")
                .append("{\"songs\":[{\"title\":\"歌名\",\"artist\":\"歌手\",\"reason\":\"理由\"}]}，")
                .append("共 ").append(MAX_RECOMMENDATIONS).append(" 首。");
        return sb.toString();
    }

    private static final String SYSTEM_PROMPT =
            "你是专业的音乐推荐助手。请严格只输出一个 JSON 对象，不要输出任何解释、前缀或 Markdown 代码块。\n"
                    + "格式：{\"songs\":[{\"title\":\"歌名\",\"artist\":\"歌手\",\"reason\":\"一句话推荐理由\"}]}\n"
                    + "要求：\n"
                    + "1. 必须返回 20 首真实存在的歌曲，优先中文歌名与中文歌手名；\n"
                    + "2. 不要重复用户已经提到的歌曲，也不要推荐同一首歌的不同版本；\n"
                    + "3. 歌名不要带《》、专辑后缀或括号注释；\n"
                    + "4. reason 不超过 18 个字。";

    // ---------------------------------------------------------------------------
    // Request
    // ---------------------------------------------------------------------------

    /** Outcome of one recommendation attempt. Never null; failures carry the fallback list. */
    static final class Result {
        final List<Song> songs;
        final String source;
        /** One sentence to show under the header; never a raw stack trace. */
        final String message;
        /** The prompt that produced this list, shown collapsed on the page for transparency. */
        String prompt = "";
        /** A transient failure worth one more attempt (429, connection reset, unparsable answer). */
        boolean retryable = false;

        Result(List<Song> songs, String source, String message) {
            this.songs = songs == null ? new ArrayList<>() : songs;
            this.source = source;
            this.message = message == null ? "" : message;
        }

        boolean fromAi() {
            return SOURCE_AI.equals(source);
        }
    }

    /**
     * Kept for the home card: returns whatever list is already stored, without asking anyone.
     *
     * <p>There is deliberately no direct-API path any more; generating a fresh list is
     * {@link DoubaoBackground}'s job. Callers that want new songs call it directly.</p>
     */
    static Result recommend(Context context) {
        Result cached = cached(context);
        if (cached != null) return cached;
        Result empty = new Result(fallbackSongs(), SOURCE_FALLBACK, "还没有推荐，去 AI 页面让助手挑一次");
        empty.prompt = buildPrompt(taste(context));
        return empty;
    }

    // ---------------------------------------------------------------------------
    // Parsing
    // ---------------------------------------------------------------------------

    /**
     * Turns the model's answer into songs.
     *
     * <p>豆包 does not answer with bare JSON. A real reply looks like:</p>
     * <pre>
     * 搜索了 8 个关键词，参考了 30+ 篇资料…
     * 好的，这是为你推荐的歌曲：
     * {
     *   "songs": [
     *     { "title": "说谎", "artist": "林宥嘉", … },
     *     …
     *   ]
     * }
     * </pre>
     * <p>so the JSON has to be cut out of arbitrary prose, possibly pretty-printed across many
     * lines. The pipeline is:</p>
     * <ol>
     *   <li>strip Markdown fences;</li>
     *   <li>find every {@code {"songs"} occurrence and take the balanced object from there -
     *       braces inside string literals are skipped, so lyrics containing {@code }} or {@code ]}
     *       cannot cut the object short;</li>
     *   <li>reject the schema template (the question quotes it) and keep trying candidates;</li>
     *   <li>a truncated object (stream stopped early) still yields the songs that are complete.</li>
     * </ol>
     */
    /** Diagnosis wrapper: same parse, plus a dump of the raw text to the debug file. */
    static List<Song> parseSongs(android.content.Context context, String content) {
        List<Song> songs = parseSongs(content);
        DoubaoDebug.log(context, "parseSongs -> " + songs.size() + " 首，原文 "
                + (content == null ? 0 : content.length()) + " 字");
        if (songs.isEmpty() && content != null) {
            DoubaoDebug.log(context, "解析失败原文: " + content);
        }
        return songs;
    }

    static List<Song> parseSongs(String content) {
        List<Song> songs = new ArrayList<>();
        if (content == null || content.trim().isEmpty()) return songs;
        String text = stripFence(content).trim();
        Log.e(TAG_PARSE, "抓到的原文(" + text.length() + "): " + text);
        List<String> candidates = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int at = text.indexOf("\"songs\"", from);
            if (at < 0) break;
            int brace = text.lastIndexOf('{', at);
            if (brace < 0) brace = at;
            String object = balancedObject(text, brace);
            if (object != null) {
                candidates.add(object);
            } else {
                // Truncated answer: salvage the elements that did complete.
                String partial = salvageArray(text, at);
                if (partial != null) candidates.add(partial);
            }
            from = at + 7;
            if (candidates.size() >= 10) break;
        }
        // Last resort: a bare array somewhere in the prose.
        if (candidates.isEmpty()) {
            int arrayAt = text.indexOf("[[") >= 0 ? -1 : text.indexOf('[');
            if (arrayAt >= 0) {
                String array = salvageArray(text, text.indexOf('['));
                if (array != null) candidates.add(array);
            }
        }

        for (int i = 0; i < candidates.size(); i++) {
            songs = songsFromJson(candidates.get(i));
            if (!songs.isEmpty()) {
                Log.i(TAG_PARSE, "解析成功：第 " + (i + 1) + " 个候选，" + songs.size() + " 首");
                return songs;
            }
        }
        Log.e(TAG_PARSE, "没解析出歌曲，候选数=" + candidates.size());
        return songs;
    }

    /**
     * Balanced extraction of one {@code {...}} starting at {@code start}.
     *
     * <p>Returns {@code null} when the object never closes (truncated answer). Braces inside
     * double-quoted strings are ignored, which is what makes lyrics and titles safe.</p>
     */
    private static String balancedObject(String text, int start) {
        if (start < 0 || start >= text.length()) return null;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return text.substring(start, i + 1);
            }
        }
        return null;
    }

    /**
     * Rewrites a possibly truncated answer into a valid array by closing it at the last complete
     * song object. Used when the stream stopped before the final {@code }]}.
     */
    /**
     * Rewrites a possibly truncated answer into a valid array by closing it at the last complete
     * song object. Used when the stream stopped before the final {@code }]}.
     *
     * <p>The array opens <b>after</b> the {@code "songs"} key, so the search starts there rather
     * than at any {@code [} that came before it.</p>
     */
    private static String salvageArray(String text, int songsAt) {
        int arrayStart = text.indexOf('[', songsAt);
        if (arrayStart < 0) return null;
        int objects = 0;
        int lastClose = -1;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = arrayStart; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    objects++;
                    lastClose = i;
                }
            } else if (c == ']' && depth == 0) {
                return text.substring(arrayStart, i + 1);
            }
        }
        if (lastClose > arrayStart && objects > 0) {
            Log.w(TAG_PARSE, "回答被截断，只抢救到 " + objects + " 首完整歌曲");
            // Hand back a bare array: the caller's unwrapper accepts either shape.
            return text.substring(arrayStart, lastClose + 1) + "]";
        }
        return null;
    }

    /** Removes Markdown fences around the payload, keeping the text between them. */
    private static String stripFence(String content) {
        String text = content;
        int fence = text.indexOf("```");
        if (fence >= 0) {
            int lineEnd = text.indexOf('\n', fence);
            String withoutOpen = lineEnd > 0 ? text.substring(lineEnd + 1) : text;
            int close = withoutOpen.lastIndexOf("```");
            text = close >= 0 ? withoutOpen.substring(0, close) : withoutOpen;
        }
        return text;
    }

    private static List<Song> songsFromJson(String json) {
        String trimmed = json.trim();
        if (trimmed.startsWith("{")) {
            // Unwrap {"songs": [...]} and fall back to other common keys.
            try {
                JSONObject root = new JSONObject(trimmed);
                for (String key : new String[]{"songs", "recommendations", "result", "list",
                        "data"}) {
                    JSONArray array = root.optJSONArray(key);
                    if (array != null) return songsFromArray(array);
                }
                JSONObject single = root.optJSONObject("song");
                if (single != null) {
                    JSONArray array = new JSONArray();
                    array.put(single);
                    return songsFromArray(array);
                }
            } catch (Exception e) {
                Log.w(TAG_PARSE, "对象解析失败: " + e.getMessage());
            }
            return new ArrayList<>();
        }
        try {
            return songsFromArray(new JSONArray(trimmed));
        } catch (Exception e) {
            Log.w(TAG_PARSE, "数组解析失败: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    private static List<Song> songsFromArray(JSONArray array) {
        List<Song> songs = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String title = Song.str(item, "title");
            if (title.isEmpty()) title = Song.str(item, "song");
            if (title.isEmpty()) title = Song.str(item, "name");
            String artist = Song.str(item, "artist");
            if (artist.isEmpty()) artist = Song.str(item, "singer");
            if (artist.isEmpty()) artist = Song.str(item, "artists");
            String reason = Song.str(item, "reason");
            title = cleanTitle(title);
            artist = cleanArtist(artist);
            if (title.isEmpty()) continue;
            if (isTemplateEntry(title, artist)) {
                // The question quoted the template; that is not an answer. Bail out of this
                // candidate entirely so the caller tries the next block (the real answer).
                Log.d(TAG_PARSE, "跳过模板条目: " + title + "/" + artist);
                return new ArrayList<>();
            }
            String dedupe = title + "|" + artist;
            if (!seen.add(dedupe)) continue;
            songs.add(new Song("", "", title, artist, "", "", "", 0));
            if (!reason.isEmpty()) AI_REASONS.put(title + "|" + artist, reason);
            if (songs.size() >= MAX_RECOMMENDATIONS) break;
        }
        return songs;
    }

    /**
     * True when an entry is the schema placeholder rather than a real song. These exact words
     * only ever appear in the instruction text, never in an answer.
     */
    private static boolean isTemplateEntry(String title, String artist) {
        String t = title == null ? "" : title.trim();
        String a = artist == null ? "" : artist.trim();
        return "歌名".equals(t) || "歌手".equals(a) || "歌曲".equals(t)
                || "title".equalsIgnoreCase(t) || "artist".equalsIgnoreCase(a);
    }

    /** Footer artefact some models append to the artist field ("林俊杰 - 修炼爱情"). */
    private static String cleanArtist(String artist) {
        String value = artist == null ? "" : artist.trim();
        int dash = value.indexOf(" - ");
        if (dash > 0) value = value.substring(0, dash).trim();
        return value;
    }

    /**
     * One-sentence reasons keyed by "title|artist". Kept out of {@link Song} on purpose: the song
     * model travels through the playback service and must stay unchanged.
     */
    static final java.util.Map<String, String> AI_REASONS =
            java.util.Collections.synchronizedMap(new java.util.HashMap<String, String>());

    private static String cleanTitle(String title) {
        String value = title == null ? "" : title.trim();
        value = value.replace("《", "").replace("》", "");
        return value.trim();
    }

    /** Extracts the first balanced {@code {...}} block so trailing prose cannot break parsing. */
    private static String firstJsonObject(String text) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) return text.substring(0, i + 1);
            }
        }
        return text;
    }

    // ---------------------------------------------------------------------------
    // Cache
    // ---------------------------------------------------------------------------

    /**
     * Cached recommendation. The AI page reads {@link AiLibraryStore} instead (it also keeps the
     * resolved songmids); this stays as the raw "was there any answer at all" probe used by the
     * home screen card.
     */
    static Result cached(Context context) {
        if (context == null) return null;
        AiLibraryStore.Snapshot stored = AiLibraryStore.load(context);
        if (stored == null) return null;
        return new Result(stored.songs, stored.source, stored.message);
    }

    /** True when the saved list was generated from a different listening history. */
    static boolean isStale(Context context) {
        return AiLibraryStore.isStale(context);
    }

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Keeps the signature in the recommender's own file so staleness has one owner. */
    static void save(Context context, AiRecommender.Result result) {
        if (context == null || result == null) return;
        prefs(context).edit()
                .putString(KEY_SIGNATURE, taste(context).signature())
                .putLong(KEY_CREATED, System.currentTimeMillis())
                .apply();
        AiLibraryStore.save(context, result.songs, result.source, result.message);
    }

    /** The timestamp of the last recommendation, or 0. */
    static long cachedAt(Context context) {
        if (context == null) return 0L;
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_CREATED, 0L);
    }

    /** 手动/自动只要成功生成一次，就记下时间戳，避免当天自动推送重复跑。 */
    static void markGenerated(Context context) {
        if (context == null) return;
        prefs(context).edit()
                .putString(KEY_SIGNATURE, taste(context).signature())
                .putLong(KEY_CREATED, System.currentTimeMillis())
                .apply();
    }

    /** 是否已成功拿到过推荐（不管哪一天）。 */
    static boolean hasAny(Context context) {
        return cachedAt(context) > 0L;
    }

    /**
     * 当天是否已经做过 AI 推荐。用本地日期而非 24 小时，保证"今天"跨重启/跨时区都稳定。
     * 只记录成功生成的日期——失败不算，允许当天重试。
     */
    static boolean generatedToday(Context context) {
        long at = cachedAt(context);
        if (at <= 0L) return false;
        java.util.Calendar saved = java.util.Calendar.getInstance();
        saved.setTimeInMillis(at);
        java.util.Calendar now = java.util.Calendar.getInstance();
        return saved.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR)
                && saved.get(java.util.Calendar.DAY_OF_YEAR)
                == now.get(java.util.Calendar.DAY_OF_YEAR);
    }

    static void clearCache(Context context) {
        if (context == null) return;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().clear().apply();
        AiLibraryStore.clear(context);
        AI_REASONS.clear();
        SongResolver.clearCache();
    }

    // ---------------------------------------------------------------------------
    // Fallback catalogue
    // ---------------------------------------------------------------------------

    /**
     * Twenty well-known songs handed out whenever the AI route is unavailable. They are real
     * catalogue titles so the normal search-and-play pipeline can resolve them, and the list
     * length matches what a live recommendation returns so the page looks the same either way.
     */
    static List<Song> fallbackSongs() {
        String[][] data = {
                {"晴天", "周杰伦", "华语经典"},
                {"起风了", "买辣椒也用券", "温柔治愈"},
                {"光年之外", "G.E.M.邓紫棋", "华语流行"},
                {"平凡之路", "朴树", "公路民谣"},
                {"后来的我们", "五月天", "摇滚抒情"},
                {"夜空中最亮的星", "逃跑计划", "独立摇滚"},
                {"海阔天空", "Beyond", "粤语经典"},
                {"红豆", "王菲", "华语女声"},
                {"大鱼", "周深", "国风空灵"},
                {"体面", "于文文", "都市情歌"},
                {"七里香", "周杰伦", "夏日回忆"},
                {"可惜没如果", "林俊杰", "情歌经典"},
                {"富士山下", "陈奕迅", "粤语叙事"},
                {"演员", "薛之谦", "都市抒情"},
                {"成都", "赵雷", "民谣旅途"},
                {"斑马，斑马", "宋冬野", "民谣深夜"},
                {"默", "那英", "华语深情"},
                {"夜曲", "周杰伦", "古典流行"},
                {"孤勇者", "陈奕迅", "热血燃向"},
                {"说散就散", "袁娅维", "分手时刻"}
        };
        List<Song> songs = new ArrayList<>();
        for (String[] row : data) {
            songs.add(new Song("", "", row[0], row[1], "", "", "", 0));
            AI_REASONS.put(row[0] + "|" + row[1], row[2]);
        }
        return songs;
    }

    /** One honest sentence for a failure the caller has no better text for. */
    static String describeFailure(Exception e) {
        if (e == null) return "推荐失败";
        String message = e.getMessage();
        return message == null || message.trim().isEmpty() ? "推荐失败" : message;
    }
}
