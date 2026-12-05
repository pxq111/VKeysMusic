package com.vkeys.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A forgiving LRC parser. It supports multiple timestamps per line, [offset:x],
 * CRLF input and lines such as [00:12.345]lyric.
 */
public final class LrcParser {
    private static final Pattern TIME_TAG =
            Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET_TAG =
            Pattern.compile("\\[offset\\s*:\\s*([+-]?\\d+)\\]", Pattern.CASE_INSENSITIVE);

    private LrcParser() {
    }

    public static List<LrcLine> parse(String raw) {
        List<LrcLine> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        raw = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');

        int offset = 0;
        Matcher offsetMatcher = OFFSET_TAG.matcher(raw);
        if (offsetMatcher.find()) {
            try {
                offset = Integer.parseInt(offsetMatcher.group(1));
            } catch (NumberFormatException ignored) {
                offset = 0;
            }
        }

        String[] lines = raw.split("\n");
        // A bare "[00:12.34]" line followed by its own text line is a shape some subtitle
        // converters emit. Recognising it here means such input can never silently parse to
        // zero lines again; the Bilibili subtitle writer now puts both on one line.
        List<Integer> pending = new ArrayList<>();
        for (String line : lines) {
            if (line == null) continue;
            Matcher m = TIME_TAG.matcher(line);
            List<Integer> times = new ArrayList<>();
            while (m.find()) {
                try {
                    int minutes = Integer.parseInt(m.group(1));
                    int seconds = Integer.parseInt(m.group(2));
                    String fraction = m.group(3);
                    int millis = 0;
                    if (fraction != null) {
                        if (fraction.length() == 1) {
                            millis = Integer.parseInt(fraction) * 100;
                        } else if (fraction.length() == 2) {
                            millis = Integer.parseInt(fraction) * 10;
                        } else {
                            millis = Integer.parseInt(fraction);
                        }
                    }
                    times.add((minutes * 60 + seconds) * 1000 + millis);
                } catch (NumberFormatException ignored) {
                    // Ignore one malformed tag but keep other valid tags on the line.
                }
            }
            if (times.isEmpty()) {
                String text = line.trim();
                if (!pending.isEmpty() && !text.isEmpty()) {
                    for (int time : pending) {
                        out.add(new LrcLine(Math.max(0, time + offset), text));
                    }
                    pending.clear();
                }
                continue;
            }
            String text = TIME_TAG.matcher(line).replaceAll("").trim();
            if (text.isEmpty()) {
                pending.clear();
                pending.addAll(times);
                continue;
            }
            pending.clear();
            for (int time : times) {
                int adjusted = Math.max(0, time + offset);
                out.add(new LrcLine(adjusted, text));
            }
        }

        Collections.sort(out, new Comparator<LrcLine>() {
            @Override
            public int compare(LrcLine a, LrcLine b) {
                return Integer.compare(a.timeMs, b.timeMs);
            }
        });
        return out;
    }

    /**
     * Returns the index of the latest line whose timestamp is <= positionMs, or -1 before the
     * first line. Binary search keeps this cheap even for long songs.
     */
    public static int indexAt(List<LrcLine> lines, int positionMs) {
        if (lines == null || lines.isEmpty()) return -1;
        int low = 0;
        int high = lines.size() - 1;
        int answer = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (lines.get(mid).timeMs <= positionMs) {
                answer = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return answer;
    }
}
