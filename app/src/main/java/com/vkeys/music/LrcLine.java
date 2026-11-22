package com.vkeys.music;

public class LrcLine {
    public final int timeMs;
    public final String text;

    public LrcLine(int timeMs, String text) {
        this.timeMs = Math.max(0, timeMs);
        this.text = text == null ? "" : text;
    }
}
