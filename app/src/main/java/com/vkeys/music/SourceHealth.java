package com.vkeys.music;

import android.util.Log;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Short-lived platform breakers and per-link failure memory for the router.
 *
 * <p>Two different things live here on purpose, because they answer two different questions:</p>
 *
 * <ul>
 *   <li><b>Which link is dead?</b> {@link #isLinkBad}/{@link #recordLinkFailure}. A single
 *       video/stream URL that failed is remembered <em>by URL</em> (and by song, for sources that
 *       expose one). The next play of the same song skips exactly that link and still asks the
 *       source for its other versions, so one bad Bilibili upload can never hide a working one.</li>
 *   <li><b>Is the whole platform unreachable right now?</b> {@link #isOpen}/{@link #recordFailure}
 *       /{@link #recordSuccess}. Only after {@link #FAILURES_TO_TRIP} consecutive failures does the
 *       platform cool down, and the cooldown expires on its own after
 *       {@link #COOLDOWN_MS}. This is a circuit breaker, never a permanent ban.</li>
 * </ul>
 *
 * <p>The permanent, user-driven "this source is wrong for this song" ban is a different beast and
 * stays in {@link SourceBlacklist}: that one records a wrong <em>recording</em>, not a failure, so
 * it must actually keep the source away for that song.</p>
 *
 * <p>All state is process-local by design. A breaker is about "this network, right now"; writing it
 * to disk would keep a platform muted long after the Wi-Fi came back.</p>
 */
public final class SourceHealth {
    private static final String TAG = "VKeysHealth";

    /** Consecutive failures before a platform is considered down for a while. */
    static final int FAILURES_TO_TRIP = 2;
    /** How long a tripped platform stays out of the pool. Re-cools if it fails again. */
    static final long COOLDOWN_MS = 2 * 60 * 1000L;
    /** A link that failed is skipped for this long, then given one more chance. */
    static final long LINK_FAIL_QUARANTINE_MS = 30 * 60 * 1000L;
    /** Bookkeeping cannot grow without bound over a long session. */
    private static final int MAX_LINKS = 400;

    private static final Map<String, Breaker> BREAKERS = new ConcurrentHashMap<>();
    private static final Map<String, Long> BAD_LINKS = new ConcurrentHashMap<>();

    private SourceHealth() {
    }

    static final class Breaker {
        int consecutiveFailures;
        long openUntilMs;
        int trips;

        boolean isOpen(long now) {
            return now < openUntilMs;
        }
    }

    /**
     * {@code true} when the platform may be asked right now.
     *
     * <p>A breaker only ever <em>closes</em> here. It must never open, or a single check after the
     * cooldown expired would wipe the failure count and then report "open" from the stale
     * timestamp -- which is exactly how a fully recovered pool once got skipped wholesale. Opening
     * is {@link #recordFailure}'s job and happens only on a real failure.</p>
     */
    static boolean isOpen(String sourceId) {
        if (sourceId == null || sourceId.isEmpty()) return false;
        Breaker breaker = BREAKERS.get(sourceId);
        if (breaker == null) return false;
        long now = System.currentTimeMillis();
        if (breaker.openUntilMs > 0 && now >= breaker.openUntilMs) {
            // Cooldown expired: close cleanly and start a fresh count.
            breaker.openUntilMs = 0L;
            breaker.consecutiveFailures = 0;
            Log.i(TAG, "cooldown expired for " + sourceId + ", breaker closed");
        }
        return breaker.openUntilMs > now;
    }

    /** Milliseconds left on the breaker, 0 when the platform is available. */
    static long cooldownRemainingMs(String sourceId) {
        Breaker breaker = sourceId == null ? null : BREAKERS.get(sourceId);
        if (breaker == null) return 0L;
        return Math.max(0L, breaker.openUntilMs - System.currentTimeMillis());
    }

    /**
     * Counts one <b>platform-fault</b> failure for a source and opens the breaker when the
     * threshold is reached.
     *
     * <p>Call this only when {@link FailureKind#isPlatformFault} says the trouble was transport
     * level. "I searched your catalogue and this song is not in it" is a healthy answer and must
     * never reach here: two unlucky songs in a row would otherwise mute a perfectly good source
     * for two minutes.</p>
     */
    static void recordFailure(String sourceId) {
        recordFailure(sourceId, "fault");
    }

    /** Reasons that are decisions by the user or about one recording, never about the platform. */
    private static final String[] NEVER_A_PLATFORM_FAULT = {
            "已被你拉黑", "blacklist", "wrong version", "错误版本", "用户"
    };

    /**
     * @param detail short tag for the log; kept explicit so a misclassification is visible in
     *               logcat instead of silently counting a no-match as a fault
     */
    static void recordFailure(String sourceId, String detail) {
        if (sourceId == null || sourceId.isEmpty()) return;
        // A rejection the user made, or a link refused because of one, says nothing about whether
        // the platform is reachable. Counting it here is how "I rejected one B站 video" could
        // still mute B站 for everything: the refusal would arrive as a failure with a
        // user-specific reason. These never reach the breaker.
        if (detail != null) {
            for (String marker : NEVER_A_PLATFORM_FAULT) {
                if (detail.contains(marker)) {
                    Log.i(TAG, "not counting a breaker fault for " + sourceId
                            + ": user/recording decision (" + detail + ")");
                    return;
                }
            }
        }
        Breaker breaker = BREAKERS.computeIfAbsent(sourceId, k -> new Breaker());
        long now = System.currentTimeMillis();
        if (breaker.isOpen(now)) {
            // Still cooling down; a late result from an in-flight request must not extend it.
            return;
        }
        breaker.consecutiveFailures++;
        if (breaker.consecutiveFailures >= FAILURES_TO_TRIP) {
            breaker.openUntilMs = now + COOLDOWN_MS;
            breaker.trips++;
            Log.w(TAG, "breaker OPEN for " + sourceId + " after "
                    + breaker.consecutiveFailures + " platform faults (" + detail + "), cooldown "
                    + (COOLDOWN_MS / 1000) + "s (trip #" + breaker.trips + ")");
        } else {
            Log.i(TAG, "platform fault " + breaker.consecutiveFailures + "/" + FAILURES_TO_TRIP
                    + " for " + sourceId + " (" + detail + ")");
        }
    }

    /**
     * A source answered correctly but had nothing for this song. Explicitly <b>not</b> a failure:
     * it is recorded for the log only, and the breaker is left alone.
     */
    static void recordNoMatch(String sourceId, String detail) {
        if (sourceId == null || sourceId.isEmpty()) return;
        Breaker breaker = BREAKERS.get(sourceId);
        int faults = breaker == null ? 0 : breaker.consecutiveFailures;
        Log.i(TAG, "no-match for " + sourceId + " (" + detail + "), breaker untouched"
                + (faults > 0 ? " at " + faults + "/" + FAILURES_TO_TRIP : ""));
    }

    /** Any answer at all proves the platform is reachable; the breaker closes immediately. */
    static void recordSuccess(String sourceId) {
        if (sourceId == null || sourceId.isEmpty()) return;
        Breaker breaker = BREAKERS.get(sourceId);
        if (breaker == null) return;
        if (breaker.consecutiveFailures > 0 || breaker.openUntilMs > 0) {
            Log.i(TAG, "breaker reset for " + sourceId);
        }
        breaker.consecutiveFailures = 0;
        breaker.openUntilMs = 0L;
    }

    /** Test hook: forget every breaker and every bad link. */
    static void reset() {
        BREAKERS.clear();
        BAD_LINKS.clear();
    }

    // ---------------------------------------------------------------------------------
    // Per-link memory
    // ---------------------------------------------------------------------------------

    /** {@code true} when this exact URL failed recently and should be skipped. */
    static boolean isLinkBad(String url) {
        if (url == null || url.isEmpty()) return false;
        Long at = BAD_LINKS.get(url);
        if (at == null) return false;
        if (System.currentTimeMillis() - at > LINK_FAIL_QUARANTINE_MS) {
            BAD_LINKS.remove(url);
            return false;
        }
        return true;
    }

    /** Remembers one dead stream URL. The cooldown is per URL, never per platform. */
    static void recordLinkFailure(String url) {
        if (url == null || url.isEmpty()) return;
        if (BAD_LINKS.size() > MAX_LINKS) {
            // Oldest-first eviction keeps the map small without a background sweeper.
            int drop = BAD_LINKS.size() - MAX_LINKS;
            for (String key : new ArrayList<>(BAD_LINKS.keySet())) {
                if (drop-- <= 0) break;
                BAD_LINKS.remove(key);
            }
        }
        BAD_LINKS.put(url, System.currentTimeMillis());
        Log.i(TAG, "dead link remembered (" + BAD_LINKS.size() + " total): "
                + (url.length() > 60 ? url.substring(0, 60) + "…" : url));
    }

    /**
     * Drops known-dead links from a candidate list and reports how many were removed, so the
     * caller can log it and fall through to the source's next version instead of skipping the
     * whole source.
     */
    static List<String> filterDeadLinks(List<String> urls) {
        List<String> usable = new ArrayList<>();
        if (urls == null) return usable;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String url : urls) {
            if (url == null || url.isEmpty()) continue;
            if (!seen.add(url)) continue;
            if (isLinkBad(url)) continue;
            usable.add(url);
        }
        return usable;
    }

    /** Human-readable breaker state for the settings page and logs. */
    static String describe(String sourceId) {
        Breaker breaker = sourceId == null ? null : BREAKERS.get(sourceId);
        if (breaker == null) return "";
        long left = cooldownRemainingMs(sourceId);
        if (left > 0) return "冷却中，还有 " + ((left + 999) / 1000) + " 秒";
        if (breaker.consecutiveFailures > 0) {
            return "连续失败 " + breaker.consecutiveFailures + "/" + FAILURES_TO_TRIP;
        }
        return "";
    }
}
