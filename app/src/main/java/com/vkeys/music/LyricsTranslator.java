package com.vkeys.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 外文歌词自动中文翻译：只翻「非中文」歌词行，中文行（含中英混排）一律跳过。
 *
 * <p>优先走 Google 免 Cookie 的 translate_a/single 接口（client=gtx），失败时退回必应
 * （edge.microsoft.com/translate/auth 取临时 token → api-edge cognitive translate）。
 * 结果写回 {@link LrcLine#translation}，由 {@link LyricsView} 在当前行下方用中文小字居中显示；
 * 歌词时间轴、逐字高亮与原始文本均不改动。</p>
 */
final class LyricsTranslator {
    private static final String TAG = "VKeysLyricsTrans";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);

    /** 行文本 → 译文 的内存缓存，同一首歌反复打开不重复请求。 */
    private static final Map<String, String> CACHE = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 1200;
        }
    };
    private static volatile String bingToken = "";
    private static volatile long bingTokenAt = 0L;

    private LyricsTranslator() {
    }

    /** 歌词更新后调用：补全缺少译文的外文行，分批完成后回调 onUpdate 刷新界面。 */
    static void translateAsync(Context context, final List<LrcLine> lines,
                               final String songKey, final Runnable onUpdate) {
        if (context == null || lines == null || lines.isEmpty()) return;
        final Context app = context.getApplicationContext();
        final List<Integer> pending = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            LrcLine line = lines.get(i);
            if (line == null || line.text == null) continue;
            String text = line.text.trim();
            if (text.isEmpty()) continue;
            if (line.translation != null && !line.translation.trim().isEmpty()) continue;
            if (!needsChinese(text)) continue;
            String cached = cached(text);
            if (cached != null) {
                line.translation = cached;
                continue;
            }
            pending.add(i);
        }
        // 已有缓存命中的也先刷新一次
        if (pending.isEmpty()) {
            if (onUpdate != null) MAIN.post(onUpdate);
            return;
        }
        POOL.execute(() -> {
            int idx = 0;
            boolean changed = false;
            while (idx < pending.size()) {
                List<Integer> chunk = new ArrayList<>();
                StringBuilder joined = new StringBuilder();
                int totalChars = 0;
                while (idx < pending.size() && chunk.size() < 12) {
                    LrcLine line = lines.get(pending.get(idx));
                    String text = line.text.trim();
                    if (!chunk.isEmpty() && totalChars + text.length() > 420) break;
                    chunk.add(pending.get(idx));
                    if (joined.length() > 0) joined.append('\n');
                    joined.append(text);
                    totalChars += text.length();
                    idx++;
                }
                boolean chunkDone = false;
                try {
                    String out = translateJoined(app, joined.toString());
                    if (out != null) {
                        String[] parts = out.split("\n", -1);
                        if (parts.length == chunk.size()) {
                            for (int k = 0; k < chunk.size(); k++) {
                                String zh = clean(parts[k]);
                                if (!zh.isEmpty()) {
                                    lines.get(chunk.get(k)).translation = zh;
                                    remember(lines.get(chunk.get(k)).text.trim(), zh);
                                    changed = true;
                                }
                            }
                            chunkDone = true;
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "批量翻译失败: " + e.getMessage());
                }
                if (!chunkDone) {
                    // 批量结果行数对不上：逐行翻译兜底
                    for (int lineIndex : chunk) {
                        LrcLine line = lines.get(lineIndex);
                        try {
                            String zh = translateText(app, line.text.trim());
                            if (zh != null && !zh.isEmpty()) {
                                line.translation = zh;
                                remember(line.text.trim(), zh);
                                changed = true;
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "翻译失败: " + e.getMessage());
                        }
                    }
                }
                if (changed && onUpdate != null) MAIN.post(onUpdate);
            }
        });
    }

    /**
     * 该行是否需要中文翻译：日文（假名）/韩文（谚文）/英文及其他字母语言需要；
     * 只要含有汉字且不是日文假名/韩文，就视为中文行（中文歌里夹的英文词）跳过。
     */
    static boolean needsChinese(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.length() < 2) return false;
        // 跳过纯语气词/和声行（La la、Oh、Yeah 等）
        if (t.matches("(?i)[\\s,!.?]*(la|na|oh|ooh|yeah|hey|ah|woah|wo|da|ha|mm|hmm|uh|ya)([\\s,!.?]+(la|na|oh|ooh|yeah|hey|ah|woah|wo|da|ha|mm|hmm|uh|ya))*[\\s,!.?]*")) {
            return false;
        }
        boolean hasHan = false, hasKana = false, hasHangul = false, hasLetter = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= '\u4E00' && c <= '\u9FFF') || (c >= '\u3400' && c <= '\u4DBF')) {
                hasHan = true;
            } else if (c >= '\u3040' && c <= '\u30FF') {
                hasKana = true;
            } else if (c >= '\uAC00' && c <= '\uD7AF' || c >= '\u1100' && c <= '\u11FF') {
                hasHangul = true;
            } else if (Character.isLetter(c)) {
                hasLetter = true;
            }
        }
        if (hasKana || hasHangul) return true;
        if (hasHan) return false;
        return hasLetter;
    }

    private static String translateJoined(Context app, String text) {
        try {
            return mymemory(app, text);
        } catch (Exception e) {
            Log.w(TAG, "MyMemory 翻译失败，尝试 Google: " + e.getMessage());
        }
        try {
            return google(app, text);
        } catch (Exception e) {
            Log.w(TAG, "Google gtx 翻译失败，尝试 clients5: " + e.getMessage());
        }
        try {
            return clients5(app, text);
        } catch (Exception e) {
            Log.w(TAG, "clients5 翻译失败，尝试必应: " + e.getMessage());
        }
        try {
            return bing(app, text);
        } catch (Exception e) {
            Log.w(TAG, "必应翻译失败: " + e.getMessage());
            return null;
        }
    }

    private static String translateText(Context app, String text) {
        String zh = cached(text);
        if (zh != null) return zh;
        try {
            String out = mymemory(app, text);
            if (out != null && !out.trim().isEmpty()) return clean(out);
        } catch (Exception e) {
            Log.w(TAG, "MyMemory 单行翻译失败: " + e.getMessage());
        }
        try {
            String out = google(app, text);
            if (out != null && !out.trim().isEmpty()) return clean(out);
        } catch (Exception e) {
            Log.w(TAG, "Google 单行翻译失败: " + e.getMessage());
        }
        try {
            String out = clients5(app, text);
            if (out != null && !out.trim().isEmpty()) return clean(out);
        } catch (Exception e) {
            Log.w(TAG, "clients5 单行翻译失败: " + e.getMessage());
        }
        try {
            String out = bing(app, text);
            if (out != null && !out.trim().isEmpty()) return clean(out);
        } catch (Exception e) {
            Log.w(TAG, "必应单行翻译失败: " + e.getMessage());
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------
    // MyMemory 免 key 接口（国内可直连，按源语言配对；多行用 \n 拼接时保持逐行对应）
    // ---------------------------------------------------------------------------------------
    private static String mymemory(Context app, String text) throws Exception {
        String src = detectLang(text);
        String url = "https://api.mymemory.translated.net/get?q="
                + URLEncoder.encode(text, "UTF-8")
                + "&langpair=" + src + "%7Czh-CN";
        Http.Response response = Http.request(url, "https://www.mymemory.translated.net/", true,
                5000, 8000, 512 * 1024);
        if (response.code < 200 || response.code >= 300 || response.body == null) {
            throw new java.io.IOException("MyMemory HTTP " + response.code);
        }
        JSONObject root = new JSONObject(response.body.trim());
        int status = root.optInt("responseStatus", 200);
        JSONObject data = root.optJSONObject("responseData");
        String out = data == null ? "" : data.optString("translatedText", "");
        if (status != 200 || out.isEmpty() || out.startsWith("MYMEMORY WARNING")
                || out.startsWith("QUERY LENGTH LIMIT")) {
            throw new java.io.IOException("MyMemory 返回异常（" + status + "）");
        }
        Log.i(TAG, "MyMemory 翻译成功（" + src + " → zh-CN, " + text.length() + " 字符）");
        return out;
    }

    /** 粗判源语言：假名 → 日文，谚文 → 韩文，西里尔 → 俄文，其余按英文处理。 */
    private static String detectLang(String text) {
        boolean kana = false, hangul = false, cyrillic = false, han = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u3040' && c <= '\u30FF') kana = true;
            else if ((c >= '\uAC00' && c <= '\uD7AF') || (c >= '\u1100' && c <= '\u11FF')) hangul = true;
            else if (c >= '\u0400' && c <= '\u04FF') cyrillic = true;
            else if (c >= '\u4E00' && c <= '\u9FFF') han = true;
        }
        if (kana) return "ja";
        if (hangul) return "ko";
        if (cyrillic) return "ru";
        if (han) return "zh-CN";
        return "en";
    }

    // ---------------------------------------------------------------------------------------
    // Google 免 Cookie 接口
    // ---------------------------------------------------------------------------------------
    private static String google(Context app, String text) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single"
                + "?client=gtx&sl=auto&tl=zh-CN&dt=t&q="
                + URLEncoder.encode(text, "UTF-8");
        Http.Response response = Http.request(url, "https://translate.google.com/", true,
                4500, 6000, 512 * 1024);
        if (response.code < 200 || response.code >= 300 || response.body == null) {
            throw new java.io.IOException("Google HTTP " + response.code);
        }
        JSONArray root = new JSONArray(response.body.trim());
        JSONArray segments = root.optJSONArray(0);
        if (segments == null) throw new java.io.IOException("Google 返回格式异常");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < segments.length(); i++) {
            JSONArray seg = segments.optJSONArray(i);
            if (seg == null) continue;
            String piece = seg.optString(0, "");
            out.append(piece);
        }
        return out.toString();
    }

    /** Google clients5 免 Cookie 端点（另一个免 key 入口，返回结构更简单）。 */
    private static String clients5(Context app, String text) throws Exception {
        String url = "https://clients5.google.com/translate_a/t"
                + "?client=dict-chrome-ex&sl=auto&tl=zh-CN&q="
                + URLEncoder.encode(text, "UTF-8");
        Http.Response response = Http.request(url, "https://translate.google.com/", true,
                4500, 6000, 512 * 1024);
        if (response.code < 200 || response.code >= 300 || response.body == null) {
            throw new java.io.IOException("clients5 HTTP " + response.code);
        }
        JSONArray outer = new JSONArray(response.body.trim());
        if (outer.length() == 0) throw new java.io.IOException("clients5 返回为空");
        JSONArray first = outer.optJSONArray(0);
        if (first == null) throw new java.io.IOException("clients5 返回格式异常");
        Object value = first.opt(0);
        if (value instanceof String) return (String) value;
        if (value instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray arr = (JSONArray) value;
            for (int i = 0; i < arr.length(); i++) {
                Object v = arr.opt(i);
                if (v instanceof String) sb.append((String) v);
                else if (v instanceof JSONArray) sb.append(((JSONArray) v).optString(0, ""));
            }
            return sb.toString();
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------
    // 必应免 Cookie（临时 token）备用
    // ---------------------------------------------------------------------------------------
    private static synchronized String token(Context app) throws Exception {
        long now = System.currentTimeMillis();
        if (!bingToken.isEmpty() && now - bingTokenAt < 8L * 60L * 1000L) return bingToken;
        Http.Response r = Http.request("https://edge.microsoft.com/translate/auth",
                "https://www.bing.com/", true, 4500, 5000, 16 * 1024);
        if (r.code < 200 || r.code >= 300 || r.body == null || r.body.trim().isEmpty()) {
            throw new java.io.IOException("必应 token HTTP " + r.code);
        }
        bingToken = r.body.trim();
        bingTokenAt = now;
        return bingToken;
    }

    private static String bing(Context app, String text) throws Exception {
        String tk = token(app);
        URL url = new URL("https://api-edge.cognitive.microsofttranslator.com/translate"
                + "?api-version=3.0&to=zh-Hans");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(6000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + tk);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", Http.UA);
            conn.setRequestProperty("Accept", "application/json");
            JSONArray body = new JSONArray();
            JSONObject item = new JSONObject();
            item.put("Text", text);
            body.put(item);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String raw = readAll(in);
            if (code < 200 || code >= 300) throw new java.io.IOException("必应 HTTP " + code);
            JSONArray arr = new JSONArray(raw);
            if (arr.length() == 0) return null;
            JSONArray translations = arr.getJSONObject(0).optJSONArray("translations");
            if (translations == null || translations.length() == 0) return null;
            return translations.getJSONObject(0).optString("text", "");
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------------------------
    // 缓存与清理
    // ---------------------------------------------------------------------------------------
    private static synchronized String cached(String text) {
        return CACHE.get(text);
    }

    private static synchronized void remember(String source, String zh) {
        if (source == null || zh == null) return;
        CACHE.put(source, zh);
    }

    private static String clean(String s) {
        if (s == null) return "";
        String t = s.replace('\u00A0', ' ')
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replace("&amp;", "&").replace("&nbsp;", " ");
        return t.trim();
    }
}
