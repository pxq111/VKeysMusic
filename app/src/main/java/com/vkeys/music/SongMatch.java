package com.vkeys.music;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared title/artist matching used by every cross-platform source.
 *
 * <p>The goal is to never silently play a different song: a candidate must carry the exact
 * normalised title and at least one overlapping artist. Because every source is now
 * duration-strict, the ranking additionally prefers candidates whose own reported duration is
 * close to the original track, which picks the plain studio version over DJ/Live edits.</p>
 */
public final class SongMatch {
    /** Minimum score before a candidate is considered at all. */
    public static final int THRESHOLD = 80;
    /** Hard reject: duration difference beyond this is never "the same recording". */
    private static final int HARD_LIMIT_MS = 30000;

    /** Beyond this a version is a different recording, not the same song with different timing. */
    public static final int IDENTITY_LIMIT_MS = 12000;

    private SongMatch() {
    }

    /**
     * @param candidateDurationMs duration reported by the source, or 0 when unknown
     * @return score, or 0 when the candidate must be discarded
     */
    public static int score(Song target, String title, String artists, String album,
                            int candidateDurationMs) {
        String targetTitle = norm(target.title);
        String candidateTitle = norm(title);
        if (targetTitle.isEmpty() || !targetTitle.equals(candidateTitle)) return 0;

        int score = 55;
        boolean artistHit = false;
        for (String artist : splitArtists(target.artist)) {
            if (artist.isEmpty()) continue;
            if (norm(artists).contains(norm(artist))) {
                artistHit = true;
                break;
            }
        }
        if (artistHit) score += 35;
        if (!target.album.isEmpty() && album != null && !album.isEmpty()
                && norm(target.album).equals(norm(album))) {
            score += 10;
        }

        int expectedMs = target.durationSec * 1000;
        if (expectedMs > 0) {
            if (candidateDurationMs > 0) {
                int delta = Math.abs(candidateDurationMs - expectedMs);
                if (delta > HARD_LIMIT_MS) return 0;
                if (delta <= 2000) {
                    score += 40;
                } else if (delta <= 5000) {
                    score += 20;
                } else if (delta <= 12000) {
                    score -= 10;
                } else {
                    score -= 30;
                }
            }
        }
        return score;
    }

    /** Absolute distance between a candidate duration and the original track, for sorting. */
    public static int distance(Song target, int candidateDurationMs) {
        int expectedMs = target.durationSec * 1000;
        if (expectedMs <= 0 || candidateDurationMs <= 0) return Integer.MAX_VALUE / 4;
        return Math.abs(candidateDurationMs - expectedMs);
    }

    /** JOOX/MV titles often append "(舊版)" style qualifiers that would defeat exact matching. */
    public static String stripQualifiers(String value) {
        if (value == null) return "";
        return value.replaceAll("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]", " ").trim();
    }

    /**
     * Normalises a keyword for platform search that cannot be verified by exact title matching.
     * Drops bracketed qualifiers such as "(Live)", "【无损】" or " - Remastered", which is what
     * drags a broad query towards covers, DJ edits and instrumentals.
     */
    public static String searchKeyword(String title, String artist) {
        String cleaned = title == null ? "" : title
                .replaceAll("[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]", " ")
                .replaceAll("\\s+-\\s+.*$", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.isEmpty()) cleaned = title == null ? "" : title.trim();
        String main = mainArtist(artist);
        return (cleaned + " " + main).trim();
    }

    /**
     * Loose containment gate for platforms whose search results have no reliable artist field
     * (JOOX). Title equality would reject the common "Song - Artist" naming, so we require the
     * normalised song title to be contained in the candidate title instead.
     */
    public static boolean titleContained(String targetTitle, String candidateTitle) {
        String wanted = norm(targetTitle);
        if (wanted.isEmpty() || candidateTitle == null) return false;
        return norm(candidateTitle).contains(wanted);
    }

    public static List<String> splitArtists(String artists) {
        List<String> result = new ArrayList<>();
        if (artists == null) return result;
        String[] pieces = artists.split("[/、,&,]");
        for (String piece : pieces) {
            String value = piece.trim();
            if (!value.isEmpty()) result.add(value);
        }
        return result;
    }

    public static String mainArtist(String artist) {
        if (artist == null) return "";
        List<String> pieces = splitArtists(artist);
        return pieces.isEmpty() ? artist.trim() : pieces.get(0);
    }

    /** Lower-case, strip punctuation/whitespace and fold the traditional chars we see in metadata. */
    public static String norm(String value) {
        if (value == null) return "";
        String text = value.toLowerCase(Locale.ROOT)
                .replace("（", "(").replace("）", ")")
                .replace("《", "").replace("》", "")
                .replace("【", "").replace("】", "")
                .replace("「", "").replace("」", "")
                .replace(" ", "").replace("　", "")
                .replace("-", "").replace("_", "")
                .replace("'", "").replace("\"", "")
                .replace("·", "").replace(".", "");
        text = text.replace("傑", "杰").replace("倫", "伦").replace("張", "张")
                .replace("學", "学").replace("陳", "陈").replace("劉", "刘")
                .replace("楊", "杨").replace("黃", "黄").replace("葉", "叶")
                .replace("蕭", "萧").replace("飛", "飞").replace("愛", "爱")
                .replace("夢", "梦").replace("時", "时").replace("間", "间")
                .replace("關", "关").replace("於", "于").replace("後", "后")
                .replace("裡", "里").replace("說", "说").replace("聽", "听")
                .replace("見", "见").replace("這", "这").replace("麼", "么")
                .replace("雲", "云").replace("風", "风").replace("華", "华")
                .replace("國", "国").replace("語", "语").replace("聲", "声")
                .replace("結", "结").replace("線", "线").replace("憶", "忆")
                .replace("燈", "灯").replace("遠", "远").replace("邊", "边")
                .replace("樣", "样").replace("門", "门").replace("點", "点")
                .replace("誰", "谁").replace("記", "记").replace("經", "经")
                .replace("給", "给").replace("當", "当").replace("還", "还");
        return text;
    }

    /** Strips the highlight markup Bilibili injects into search result titles. */
    public static String stripMarkup(String title) {
        if (title == null) return "";
        return title.replaceAll("<[^>]+>", "")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .trim();
    }

    /** Parses "5:25", "05:25" or a plain number of seconds. */
    public static int parseDurationToMs(String value) {
        if (value == null) return 0;
        String text = value.trim();
        if (text.isEmpty()) return 0;
        if (text.matches("\\d+")) {
            try {
                return Integer.parseInt(text) * 1000;
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        String[] parts = text.split(":");
        try {
            int total = 0;
            for (String part : parts) {
                if (part.isEmpty()) continue;
                total = total * 60 + Integer.parseInt(part.trim());
            }
            return total * 1000;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
