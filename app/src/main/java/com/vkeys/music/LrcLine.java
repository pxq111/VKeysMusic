package com.vkeys.music;

import java.util.ArrayList;
import java.util.List;

public class LrcLine {
    public final int timeMs;
    public final String text;
    /**
     * 逐字歌词：每个字的 [起始, 时长]（毫秒），与 {@link #text} 的字符一一对应。
     * 普通 LRC 为 null，LyricsView 退回整行高亮。
     */
    public final List<int[]> chars;
    /** 该行译文（QQ trans 字段），无翻译时为 null。 */
    public String translation;

    public LrcLine(int timeMs, String text) {
        this(timeMs, text, null);
    }

    public LrcLine(int timeMs, String text, List<int[]> chars) {
        this.timeMs = Math.max(0, timeMs);
        this.text = text == null ? "" : text;
        this.chars = chars == null || chars.isEmpty() ? null : chars;
    }

    /** 逐字歌词中某个字符的开始时间；无逐字数据时返回该行起始时间。 */
    public int charStart(int index) {
        if (chars != null && index >= 0 && index < chars.size()) return chars.get(index)[0];
        return timeMs;
    }

    /** 逐字歌词中某个字符的结束时间；无逐字数据时返回下一字符起点或行尾。 */
    public int charEnd(int index) {
        if (chars != null && index >= 0 && index < chars.size()) {
            int[] c = chars.get(index);
            return c[0] + c[1];
        }
        return timeMs + 1000;
    }

    /** 构造一份只有字与时间戳的列表（便于测试/复用）。 */
    public static List<int[]> times(int... pairs) {
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            out.add(new int[]{pairs[i], pairs[i + 1]});
        }
        return out;
    }
}
