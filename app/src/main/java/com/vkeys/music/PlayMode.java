package com.vkeys.music;

import android.content.Context;

/**
 * Playback order for the queue, in the order the user cycles through them:
 * list loop -> single loop -> shuffle -> sequential ("play the list once, then stop").
 *
 * <p>Single loop is the only mode that answers "same track again?" with yes; the other three
 * all advance, which is why they are told apart by {@link #nextIndex} only at the edges of the
 * queue.</p>
 */
public enum PlayMode {
    /** 列表循环: advance, and wrap from the last track back to the first. */
    LOOP_ALL(0, "列表循环", R.drawable.ic_repeat),
    /** 单曲循环: replay the same track forever. */
    LOOP_ONE(1, "单曲循环", R.drawable.ic_repeat_one),
    /** 随机播放: advance to a random other track. */
    SHUFFLE(2, "随机播放", R.drawable.ic_shuffle),
    /** 顺序播放: advance, and stop after the last track. */
    SEQUENTIAL(3, "顺序播放", R.drawable.ic_skip_next);

    private static final String PREFS = "play_mode";
    private static final String KEY_MODE = "mode";

    public final int id;
    public final String label;
    /**
     * Material vector for the compact indicator used where a text label does not fit (mini
     * player, notification). Deliberately a drawable resource: the emoji glyphs this replaced
     * rendered differently per device and could not be tinted.
     */
    public final int iconRes;

    PlayMode(int id, String label, int iconRes) {
        this.id = id;
        this.label = label;
        this.iconRes = iconRes;
    }

    /** Wraps around: the mode a tap on the mode button should switch to. */
    public PlayMode next() {
        PlayMode[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    public static PlayMode fromId(int id) {
        for (PlayMode mode : values()) {
            if (mode.id == id) return mode;
        }
        return LOOP_ALL;
    }

    /** Persisted so the mode survives a restart and agrees across process/screen boundaries. */
    public static PlayMode load(Context context) {
        int stored = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_MODE, LOOP_ALL.id);
        return fromId(stored);
    }

    public static void save(Context context, PlayMode mode) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_MODE, mode.id)
                .commit();
    }

    /**
     * Index of the track that follows {@code index} in the queue for this mode.
     *
     * @return the next index, or -1 when playback should simply stop (sequential at the end)
     */
    public int nextIndex(int index, int size, java.util.Random random) {
        if (size <= 0) return -1;
        if (size == 1) return 0;
        switch (this) {
            case LOOP_ONE:
                return index;
            case SHUFFLE: {
                // Walk from a random offset to the first different slot: a uniform pick that can
                // never equal the current track regardless of where in the queue we are.
                int offset = random.nextInt(size - 1) + 1;
                return (Math.max(0, index) + offset) % size;
            }
            case SEQUENTIAL:
                return index + 1 < size ? index + 1 : -1;
            case LOOP_ALL:
            default:
                return (Math.max(0, index) + 1) % size;
        }
    }

    /**
     * Index for "previous". Single loop restarts the track; the other modes step back and, at the
     * very first track, wrap (loop all / shuffle) or stay (sequential).
     */
    public int previousIndex(int index, int size, java.util.Random random) {
        if (size <= 0) return -1;
        if (size == 1) return 0;
        switch (this) {
            case LOOP_ONE:
                return index;
            case SHUFFLE:
                return nextIndex(index, size, random);
            case SEQUENTIAL:
                return index > 0 ? index - 1 : 0;
            case LOOP_ALL:
            default:
                return index > 0 ? index - 1 : size - 1;
        }
    }

    /** True when there is somewhere to go for a "next" tap (drives the button's enabled state). */
    public boolean hasNext(int index, int size) {
        if (size <= 0) return false;
        if (this == SEQUENTIAL) return index + 1 < size;
        return true;
    }

    public boolean hasPrevious(int index, int size) {
        if (size <= 0) return false;
        if (this == SEQUENTIAL) return index > 0;
        return true;
    }
}
