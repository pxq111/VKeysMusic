package com.vkeys.music;

import android.media.MediaMetadataRetriever;

import java.util.Map;

/**
 * "Is this link real audio, and how long is it?" — answered without touching the shared
 * {@code MediaPlayer}.
 *
 * <p>{@link MediaMetadataRetriever} opens the stream (remote URLs are supported since API 14)
 * and reports the container duration, so a last-resort candidate can be validated in parallel
 * with the player that is still busy with the strict pass. A link that reports no duration is
 * treated as unusable: a redirect page or an empty file must never become "prepared".</p>
 */
final class MediaProbe {
    private MediaProbe() {
    }

    /** @return the media duration in milliseconds, or 0 when the link does not produce audio */
    static int duration(String url, Map<String, String> headers) {
        if (url == null || url.isEmpty()) return 0;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(url, headers);
            String value = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (value == null) return 0;
            int ms = Integer.parseInt(value.trim());
            return Math.max(0, ms);
        } catch (Exception e) {
            return 0;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }
}
