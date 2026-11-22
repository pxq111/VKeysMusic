package com.vkeys.music;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Why a source produced no stream, and whether that says anything about the <em>platform</em>.
 *
 * <p>This distinction is the whole point of the class. "酷我 searched in 251ms, got 20 hits and
 * none of them was this song" is a perfectly healthy platform answering correctly about a track
 * it does not have. Counting that as a failure is how a fully working source gets muted for two
 * minutes after two unlucky songs. Only transport-level trouble -- a timeout, a connection reset,
 * a DNS failure, a 5xx -- is evidence about the platform itself.</p>
 *
 * <p>The same classification drives the negative-result cache: a pool that came back empty only
 * because every platform was unreachable must <em>not</em> be cached as "this song has no
 * source", while a pool that answered cleanly and found nothing should be.</p>
 */
public final class FailureKind {
    private FailureKind() {
    }

    /**
     * A timeout, a refused/reset connection, DNS trouble, or a 5xx: the platform could not be
     * asked, or answered that it is broken. This is the only kind that increments a breaker.
     */
    public static boolean isPlatformFault(Throwable t) {
        if (t == null) return false;
        // Unwrap: Future.get() and friends re-throw inside ExecutionException.
        Throwable cause = t;
        for (int depth = 0; depth < 6 && cause != null; depth++) {
            if (cause instanceof SocketTimeoutException) return true;
            if (cause instanceof InterruptedIOException) return true;  // includes read timeout
            if (cause instanceof UnknownHostException) return true;
            if (cause instanceof java.net.ConnectException) return true;
            if (cause instanceof java.net.NoRouteToHostException) return true;
            if (cause instanceof java.net.SocketException) return true;
            String simple = cause.getClass().getSimpleName();
            String message = lower(cause.getMessage());
            if (simple.contains("Timeout")) return true;
            if (message.contains("timed out") || message.contains("timeout")) return true;
            if (message.contains("socket closed") || message.contains("connection reset")) return true;
            if (message.contains("unable to resolve host") || message.contains("econnreset")) return true;
            // HTTP status carried in an IOException message ("HTTP 503", "HTTP 500").
            int http = httpStatusOf(message);
            if (http >= 500) return true;
            cause = cause.getCause();
        }
        return false;
    }

    /**
     * {@code true} when the source looked and answered cleanly but had nothing for this song.
     * Such a result is never evidence of a platform problem.
     */
    public static boolean isNoMatch(Throwable t) {
        if (t == null) return true;
        if (isPlatformFault(t)) return false;
        String message = lower(messageOf(t));
        // Explicit "the catalogue does not have it" vocabulary used across the sources.
        String[] markers = {
                "无匹配", "未找到", "无同名", "无搜索结果", "没有找到", "无可播放地址",
                "无可用", "无 2 秒内", "无可辨识", "不匹配", "暂无",
        };
        for (String marker : markers) {
            if (message.contains(marker)) return true;
        }
        // A 4xx is the API saying "no", not "I am broken".
        int http = httpStatusOf(message);
        if (http >= 400 && http < 500) return true;
        // Anything left (a parse error, a null pointer inside a source) is a code problem. It is
        // not the platform's fault either, so it must not trip the breaker; it just is not a
        // clean "no match", which only matters for how confidently we cache the empty result.
        return false;
    }

    /**
     * {@code true} when the failure was a socket read/connect timeout specifically. Used for the
     * status line so the user sees "超时" rather than a generic message.
     */
    public static boolean isTimeout(Throwable t) {
        if (t == null) return false;
        Throwable cause = t;
        for (int depth = 0; depth < 6 && cause != null; depth++) {
            if (cause instanceof SocketTimeoutException) return true;
            if (lower(cause.getMessage()).contains("timed out")) return true;
            if (lower(cause.getMessage()).contains("timeout")) return true;
            cause = cause.getCause();
        }
        return false;
    }

    /** {@code true} for "解析超时", which the router produces itself when its deadline fires. */
    public static boolean isRouterTimeout(String reason) {
        return reason != null && reason.contains("超时");
    }

    private static int httpStatusOf(String lowerMessage) {
        int index = lowerMessage.indexOf("http ");
        if (index < 0) return -1;
        int start = index + 5;
        int end = start;
        while (end < lowerMessage.length() && Character.isDigit(lowerMessage.charAt(end))) end++;
        if (end == start) return -1;
        try {
            return Integer.parseInt(lowerMessage.substring(start, Math.min(end, start + 3)));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String messageOf(Throwable t) {
        String message = t.getMessage();
        return message == null ? t.getClass().getSimpleName() : message;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    /** Convenience for callers that only have a string reason. */
    public static boolean isPlatformFaultMessage(String reason) {
        return isPlatformFault(new IOException(reason == null ? "" : reason));
    }
}
