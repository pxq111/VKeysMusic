package com.vkeys.music;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A resolver that turns QQ metadata (songmid) into a playable HTTP audio URL.
 * Implementations must be thread-safe and should return quickly; the router enforces
 * a hard per-source deadline around every resolution.
 *
 * <p>A source may also expose ranked <em>candidates</em> instead of a single URL. That lets the
 * router fall back to the next-best matching track when the first one fails the strict
 * duration check, instead of burning the whole loading budget on retries.</p>
 */
public abstract class MusicSource {
    public final String id;
    public final String name;
    public final String description;
    public final boolean custom;
    public final boolean fallback;

    protected MusicSource(String id, String name, String description,
                          boolean custom, boolean fallback) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.custom = custom;
        this.fallback = fallback;
    }

    /**
     * When true the router compares the real media duration reported by MediaPlayer with the
     * original track duration and rejects the source when the difference exceeds
     * {@link #durationToleranceMs()}. This is what keeps LRC lyrics aligned.
     */
    public boolean isStrictDuration() {
        return false;
    }

    /**
     * Allowed absolute difference between the real audio duration and the original track
     * duration, in milliseconds. Song metadata is usually accurate to about a second, so the
     * tolerance stays at two seconds.
     */
    public int durationToleranceMs() {
        return 2000;
    }

    /**
     * Whether a URL returned by {@link #candidates(Song)} is waiting to be fetched with
     * {@link #fallbackCandidates(Song)}. The caller checks this <em>before</em> paying for a media
     * probe, so the fallback pass can skip primary links it has already seen.
     */
    public boolean isPlaceholder(String url) {
        return false;
    }

    /**
     * Streams for the same song <em>without</em> the duration rule, best first.
     *
     * <p>Used only when the strict pass found nothing: the router keeps walking the pool and
     * remembers the closest result, and when that whole pass fails it plays one of these as an
     * explicitly labelled preview (mismatch=true). Resolving here is expensive, so the default is
     * "nothing extra" and sources that can search broadly opt in.</p>
     */
    public List<String> fallbackCandidates(Song song) throws Exception {
        return Collections.emptyList();
    }

    /**
     * The <b>last</b> step of the quality ladder: a deliberately degraded stream.
     *
     * <p>Contract: the router calls this only after {@link #candidates(Song)} produced nothing —
     * a timeout, an API rejection, or a link that died — so an implementation must ask for the
     * cheapest thing the platform will actually serve: the lowest bitrate ladder entry, or a
     * trial/preview clip when the platform only grants one. Returning an empty list means "this
     * platform has nothing playable at any quality", which is the only case that costs the user
     * the song.</p>
     *
     * <p>It runs on the network executor with its own (longer) deadline, so it must not wait for
     * anything interactive.</p>
     */
    public List<String> trialCandidates(Song song) throws Exception {
        return Collections.emptyList();
    }

    /**
     * First deadline for {@link #candidates(Song)}, in milliseconds. Sources with a fast API
     * should not raise this: the whole point is that a stalled hop is abandoned quickly and the
     * ladder steps down instead of leaving the listener on a spinner.
     */
    public long firstAttemptTimeoutMs() {
        return 3000L;
    }

    /** Deadline for {@link #trialCandidates(Song)}; a little wider than the strict attempt. */
    public long trialTimeoutMs() {
        return 4500L;
    }

    /**
     * Lyrics carried by this source's own payload, if any.
     *
     * <p>Some platforms hand the caption or LRC out together with the stream: a video upload with
     * subtitles, a track endpoint that returns {@code lyric} beside {@code url}. When that text
     * exists it is <b>better</b> than a catalogue lookup, because it was written for the exact
     * recording that is playing (right edit, right intro, right language). The router therefore
     * prefers it and only falls back to the global lyric search when the source has none.</p>
     *
     * <p>Default is empty: most sources do not carry lyrics, and making every implementation
     * override an empty method would be noise.</p>
     */
    public String lyricsFor(Song song) {
        return "";
    }

    /**
     * Same as {@link #lyricsFor(Song)} but told which stream URL is playing.
     *
     * <p>A source cannot see the player's state, so when a stream was resolved earlier (cache and
     * preload paths) the only way to know <em>which</em> upload is being heard is the URL itself.
     * Sources that resolve by catalogue lookup arrive here with an empty {@code streamUrl} and fall
     * back to song metadata; sources whose URL identifies the upload (a video id, a track id) can
     * use it.</p>
     */
    public String lyricsFor(Song song, String streamUrl) {
        return lyricsFor(song);
    }

    /**
     * Extra HTTP headers MediaPlayer must send when streaming this source's URL. Bilibili's CDN
     * answers 403 without a bilibili Referer, for example.
     */
    public Map<String, String> playbackHeaders() {
        return null;
    }

    /** Human readable tag shown next to the "now playing" status. */
    public String playbackLabel() {
        return name;
    }

    public abstract String resolve(Song song) throws Exception;

    /**
     * Ranked playable URLs for one song, best match first. Returning several entries lets the
     * router skip a candidate whose duration does not match without restarting the source.
     * The default implementation exposes the single {@link #resolve(Song)} result.
     */
    public java.util.List<String> candidates(Song song) throws Exception {
        return Collections.singletonList(resolve(song));
    }
}
