package com.vkeys.music;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * QQ 音乐逐字歌词（YRC）解析器。
 *
 * <p>格式：{@code [0,2250]晴(0,160)天(160,160) (320,160)-(480,160)周(800,160)…}
 * —— 行首 {@code [起始,行时长]}，其后每个字符/符号带 {@code (相对起始,时长)}（毫秒）。
 * 解析成 {@link LrcLine} 的 chars 数组，LyricsView 就能按字高亮。无逐字数据时返回空列表，
 * 调用方回退到普通 LRC 解析。</p>
 */
public final class YrcParser {
    private static final Pattern LINE_HEAD =
            Pattern.compile("^\\[(\\d+)\\s*,\\s*(\\d+)\\]");
    private static final Pattern CHAR_TIME =
            Pattern.compile("(.)(\\(\\d+\\s*,\\s*\\d+\\))");

    private YrcParser() {
    }

    /** Returns true when the payload looks like a QQ YRC lyric. */
    public static boolean isYrc(String raw) {
        if (raw == null) return false;
        String body = stripMeta(raw);
        return body.contains("(") && LINE_HEAD.matcher(body).find();
    }

    public static List<LrcLine> parse(String raw) {
        List<LrcLine> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        String body = stripMeta(raw.replace("\r\n", "\n").replace('\r', '\n'));
        for (String line : body.split("\n")) {
            if (line == null || line.trim().isEmpty()) continue;
            Matcher head = LINE_HEAD.matcher(line.trim());
            if (!head.find()) continue;
            int lineStart;
            try {
                lineStart = Integer.parseInt(head.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            String payload = line.trim().substring(head.end());
            StringBuilder text = new StringBuilder();
            List<int[]> chars = new ArrayList<>();
            Matcher m = CHAR_TIME.matcher(payload);
            int last = 0;
            while (m.find()) {
                // Text between matches usually means a glyph without a timestamp; append it raw.
                if (m.start() > last) {
                    text.append(payload, last, m.start());
                }
                String glyph = m.group(1);
                String timing = m.group(2);
                int[] ts = parseTiming(timing);
                if (ts == null) continue;
                text.append(glyph);
                chars.add(new int[]{lineStart + ts[0], ts[1]});
                last = m.end();
            }
            if (last < payload.length()) text.append(payload, last, payload.length());
            String clean = text.toString().trim();
            if (clean.isEmpty()) continue;
            out.add(new LrcLine(lineStart, clean, chars));
        }
        out.sort((a, b) -> Integer.compare(a.timeMs, b.timeMs));
        return out;
    }

    private static int[] parseTiming(String timing) {
        // (123,456) -> {123,456}
        try {
            String inner = timing.substring(1, timing.length() - 1);
            int comma = inner.indexOf(',');
            if (comma < 0) return null;
            int start = Integer.parseInt(inner.substring(0, comma).trim());
            int duration = Integer.parseInt(inner.substring(comma + 1).trim());
            return new int[]{start, duration};
        } catch (Exception e) {
            return null;
        }
    }

    /** Drops [ti:...] / [ar:...] / [offset:...] metadata lines. */
    private static String stripMeta(String raw) {
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\n")) {
            if (line == null) continue;
            String t = line.trim();
            if (t.startsWith("[ti:") || t.startsWith("[ar:") || t.startsWith("[al:")
                    || t.startsWith("[by:") || t.startsWith("[offset:")
                    || t.startsWith("[tool:") || t.startsWith("[kana:")) continue;
            sb.append(line).append('\n');
        }
        return sb.toString();
    }
}
