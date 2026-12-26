package com.vkeys.music;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Compares a Bilibili subtitle track against the QQ Music lyric text.
 *
 * <p>Why: a B站 subtitle belongs to the exact upload whose audio is playing (right timing),
 * but it is frequently AI-generated ASR or a fan translation, so individual characters can be
 * wrong. QQ Music's lyric is the better text but carries a leading credit block (作词/作曲/编曲/
 * 制作人/OP/SP…) that the subtitle never has.</p>
 *
 * <p>So when the two agree closely (low character error rate) the merged result keeps the
 * B站 timestamps and uses QQ's text; the credit block is dropped before comparison so it
 * cannot shift the alignment. When they disagree badly the subtitle is treated as wrong and
 * the QQ lyric is used on its own.</p>
 */
final class LyricAligner {

    /** Subtitles at or below this character error rate are trusted for timing. */
    static final double MAX_ERROR_RATE = 0.30;

    private LyricAligner() {
    }

    static final class Result {
        final String lrc;
        final double errorRate;
        final boolean merged;

        Result(String lrc, double errorRate, boolean merged) {
            this.lrc = lrc;
            this.errorRate = errorRate;
            this.merged = merged;
        }
    }

    /**
     * @param subtitleLrc B站字幕转成的 LRC
     * @param qqLrc       QQ 音乐歌词 LRC
     * @return null when either side has no usable text
     */
    static Result reconcile(String subtitleLrc, String qqLrc) {
        List<LrcLine> bili = LrcParser.parse(subtitleLrc);
        List<LrcLine> qq = stripCredits(LrcParser.parse(qqLrc));
        if (bili.isEmpty() || qq.isEmpty()) return null;

        // ---- QQ chars ----
        StringBuilder qs = new StringBuilder();
        List<Integer> qOwner = new ArrayList<>();
        int[] qStart = new int[qq.size()];
        int[] qLen = new int[qq.size()];
        for (int li = 0; li < qq.size(); li++) {
            qStart[li] = qs.length();
            String norm = normalize(qq.get(li).text);
            qLen[li] = norm.length();
            for (int k = 0; k < norm.length(); k++) {
                qs.append(norm.charAt(k));
                qOwner.add(li);
            }
        }
        // ---- B站 chars ----
        StringBuilder bs = new StringBuilder();
        List<Integer> bOwner = new ArrayList<>();
        for (int li = 0; li < bili.size(); li++) {
            String norm = normalize(bili.get(li).text);
            for (int k = 0; k < norm.length(); k++) {
                bs.append(norm.charAt(k));
                bOwner.add(li);
            }
        }

        int n = qs.length();
        int m = bs.length();
        if (n == 0 || m == 0) return null;
        if ((long) n * m > 6_000_000L) return null;

        // Levenshtein with directional table (1 byte per cell keeps memory small).
        byte[][] dir = new byte[n + 1][m + 1];
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            char qc = qs.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = qc == bs.charAt(j - 1) ? 0 : 1;
                int diag = prev[j - 1] + cost;
                int up = prev[j] + 1;
                int left = cur[j - 1] + 1;
                int best = diag;
                byte d = 0;
                if (up < best) {
                    best = up;
                    d = 1;
                }
                if (left < best) {
                    best = left;
                    d = 2;
                }
                cur[j] = best;
                dir[i][j] = d;
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        int dist = prev[m];
        double errorRate = dist / (double) Math.max(n, m);

        if (errorRate > MAX_ERROR_RATE) {
            return new Result(qqOnlyLrc(qq), errorRate, false);
        }

        // Backtrace: map each QQ char to its aligned B站 char.
        int[] map = new int[n];
        Arrays.fill(map, -1);
        int i = n, j = m;
        while (i > 0 && j > 0) {
            byte d = dir[i][j];
            if (d == 0) {
                map[i - 1] = j - 1;
                i--;
                j--;
            } else if (d == 1) {
                i--;
            } else {
                j--;
            }
        }

        // Each QQ line takes the B站 cue time of its first aligned character.
        StringBuilder out = new StringBuilder();
        int lastTime = -1;
        for (int li = 0; li < qq.size(); li++) {
            if (qLen[li] == 0) continue;
            int time = -1;
            for (int k = qStart[li]; k < qStart[li] + qLen[li]; k++) {
                if (map[k] >= 0) {
                    int bLine = bOwner.get(map[k]);
                    time = bili.get(bLine).timeMs;
                    break;
                }
            }
            if (time < 0) continue; // no counterpart in the subtitle
            if (time <= lastTime) time = lastTime + 1;
            lastTime = time;
            out.append('[').append(stamp(time)).append(']')
                    .append(qq.get(li).text.trim()).append('\n');
        }
        if (out.length() == 0) return new Result(qqOnlyLrc(qq), errorRate, false);
        return new Result(out.toString(), errorRate, true);
    }

    /**
     * 两份歌词文本是否实质相同：解析（兼容 YRC 与翻译后缀）→ 去开头署名 → 归一化后
     * 做字符级编辑距离，错误率不超过 15% 视为同一份歌词。供多源歌词竞速比对 QQ 源用。
     */
    static boolean sameLyrics(String lrcA, String lrcB) {
        List<LrcLine> a = stripCredits(parseAny(lrcA));
        List<LrcLine> b = stripCredits(parseAny(lrcB));
        String sa = joinNormalized(a);
        String sb = joinNormalized(b);
        if (sa.isEmpty() || sb.isEmpty()) return false;
        if (sa.equals(sb)) return true;
        int n = sa.length();
        int m = sb.length();
        if ((long) n * m > 4_000_000L) return false;
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            char ca = sa.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == sb.charAt(j - 1) ? 0 : 1;
                int best = prev[j - 1] + cost;
                int up = prev[j] + 1;
                int left = cur[j - 1] + 1;
                if (up < best) best = up;
                if (left < best) best = left;
                cur[j] = best;
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        double errorRate = prev[m] / (double) Math.max(n, m);
        return errorRate <= 0.15;
    }

    private static List<LrcLine> parseAny(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new ArrayList<>();
        String body = raw;
        int marker = body.indexOf("\n<<<VKEYS_TRANS>>>\n");
        if (marker >= 0) body = body.substring(0, marker);
        return YrcParser.isYrc(body) ? YrcParser.parse(body) : LrcParser.parse(body);
    }

    private static String joinNormalized(List<LrcLine> lines) {
        StringBuilder sb = new StringBuilder();
        if (lines == null) return "";
        for (LrcLine line : lines) {
            if (line == null) continue;
            sb.append(normalize(line.text));
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------------------------
    // Credit-header handling
    // ---------------------------------------------------------------------------------

    private static final String[] CREDIT_KEYS = {
            "作词", "作曲", "编曲", "词曲", "填词", "谱曲", "改词", "词", "曲",
            "制作人", "制作", "监制", "出品人", "出品", "发行", "录音", "录音师", "录音棚",
            "混音", "混音师", "母带", "母带工程师", "和声", "和音", "吉他", "贝斯", "鼓",
            "键盘", "钢琴", "弦乐", "人声", "配唱", "演唱", "原唱", "翻唱", "企划", "策划",
            "统筹", "宣传", "文案", "封面", "摄影", "导演", "版权", "整理", "校对", "后期",
            "音乐总监", "制作人助理", "配唱制作人", "人声编辑", "出品方", "版权方", "音乐编辑",
            "op", "sp", "isrc", "lyricist", "composer", "arranger", "producer", "mixing",
            "mastering", "recorded", "vocals", "guitar", "bass", "drums", "strings"
    };

    /**
     * Removes the consecutive credit block QQ puts before the first sung line, e.g.
     * {@code [00:00.00] 作词 : 唐恬}, {@code [00:00.00] 编曲 : 钱雷}. Bilibili subtitles never
     * contain these, so leaving them in would offset the whole alignment.
     */
    static List<LrcLine> stripCredits(List<LrcLine> lines) {
        int i = 0;
        while (i < lines.size() && isCreditLine(lines.get(i).text)) i++;
        return new ArrayList<>(lines.subList(i, lines.size()));
    }

    private static boolean isCreditLine(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.isEmpty()) return false;
        int sep = -1;
        for (int p = 0; p < t.length(); p++) {
            char c = t.charAt(p);
            if (c == ':' || c == '：') {
                sep = p;
                break;
            }
        }
        String head = (sep > 0 ? t.substring(0, sep) : t).trim();
        if (head.isEmpty() || head.length() > 24) return false;
        String key = head.toLowerCase(Locale.ROOT)
                .replace(" ", "").replace("/", "").replace("、", "")
                .replace("&", "").replace(",", "").replace("，", "");
        for (String k : CREDIT_KEYS) {
            if (sep > 0 && (key.equals(k) || (k.length() >= 2 && key.contains(k)))) return true;
            if (sep <= 0 && key.equals(k)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------

    /** QQ lyric with the credit block dropped, keeping QQ's own timestamps. */
    private static String qqOnlyLrc(List<LrcLine> qq) {
        StringBuilder out = new StringBuilder();
        for (LrcLine line : qq) {
            if (normalize(line.text).isEmpty()) continue;
            out.append('[').append(stamp(line.timeMs)).append(']')
                    .append(line.text.trim()).append('\n');
        }
        return out.toString();
    }

    static String normalize(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    private static String stamp(int ms) {
        if (ms < 0) ms = 0;
        int cs = ms / 10;
        return String.format(Locale.ROOT, "%02d:%02d.%02d", cs / 6000, (cs % 6000) / 100, cs % 100);
    }
}
