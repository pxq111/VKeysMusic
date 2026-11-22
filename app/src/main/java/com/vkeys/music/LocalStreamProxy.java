package com.vkeys.music;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal loopback HTTP server that forwards audio streams with the headers a CDN expects.
 *
 * <p>MediaPlayer can pass extra headers only on its <em>first</em> request. Some stream endpoints
 * redirect, re-issue range requests, or probe with a HEAD before the real GET, and every one of
 * those requests loses the headers. Pointing MediaPlayer at {@code 127.0.0.1} instead guarantees
 * that <em>every</em> upstream request carries the Referer / UA / Cookie set.</p>
 *
 * <p>Implemented with {@link ServerSocket} on purpose: the project has no networking dependency,
 * and this is a straight byte relay with Range pass-through, so a third-party server would add
 * weight without adding capability. Only loopback is ever bound and only {@code /stream} is
 * served, so no other app can use it as an open proxy.</p>
 */
final class LocalStreamProxy {
    private static final String TAG = "VKeysProxy";
    private static final int MAX_HEADERS = 64 * 1024;

    private static LocalStreamProxy instance;

    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final AtomicInteger token = new AtomicInteger();
    private final List<Target> targets = new ArrayList<>();
    private ServerSocket server;
    private volatile int port = -1;

    private LocalStreamProxy() {
    }

    static synchronized LocalStreamProxy get() {
        if (instance == null) instance = new LocalStreamProxy();
        return instance;
    }

    /** Starts the loopback listener if it is not already running. Safe to call repeatedly. */
    synchronized boolean start() {
        if (server != null && !server.isClosed()) return true;
        try {
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            port = server.getLocalPort();
            Thread acceptor = new Thread(this::acceptLoop, "vkeys-proxy");
            acceptor.setDaemon(true);
            acceptor.start();
            Log.i(TAG, "listening on 127.0.0.1:" + port);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "start failed", e);
            server = null;
            port = -1;
            return false;
        }
    }

    /**
     * Registers an upstream URL and returns the loopback URL MediaPlayer should use instead.
     * Falls back to the original URL if the proxy cannot start, so playback still has a chance.
     *
     * @return proxy URL, or {@code original} when the proxy is unavailable
     */
    String route(String original, String referer, Map<String, String> extraHeaders) {
        return route(original, referer, extraHeaders, null);
    }

    /**
     * Registers an upstream URL with a refresh hook that can mint a fresh URL when the CDN rejects
     * the original (token expiry / IP rebinding).
     */
    String route(String original, String referer, Map<String, String> extraHeaders,
                 Refresher refresher) {
        if (!start()) return original;
        int id = token.incrementAndGet();
        synchronized (targets) {
            // Keep the registry small; old tokens are dead once MediaPlayer moved on.
            if (targets.size() > 32) targets.subList(0, targets.size() - 32).clear();
            targets.add(new Target(id, original, referer, extraHeaders, refresher));
        }
        return "http://127.0.0.1:" + port + "/stream/" + id;
    }

    /** Mints a fresh upstream URL after the CDN rejected the previous one. */
    interface Refresher {
        String refresh();
    }

    private void acceptLoop() {
        while (true) {
            ServerSocket socket = server;
            if (socket == null || socket.isClosed()) return;
            try {
                Socket client = socket.accept();
                pool.execute(() -> handle(client));
            } catch (IOException e) {
                if (server == null || server.isClosed()) return;
                Log.w(TAG, "accept failed: " + e.getMessage());
            }
        }
    }

    private void handle(Socket client) {
        try (Socket socket = client) {
            socket.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            Map<String, String> headers = readHeaders(in, socket);
            if (headers == null) return;

            String requestLine = headers.remove("#request");
            if (requestLine == null) return;
            if (!requestLine.startsWith("GET ") && !requestLine.startsWith("HEAD ")) {
                writeSimple(socket.getOutputStream(), 405, "Method Not Allowed");
                return;
            }
            boolean head = requestLine.startsWith("HEAD ");

            Target target = lookup(requestLine);
            if (target == null) {
                writeSimple(socket.getOutputStream(), 404, "Not Found");
                return;
            }
            relay(target, headers, socket, head);
        } catch (Exception e) {
            Log.w(TAG, "relay failed: " + e.getMessage());
        }
    }

    private void relay(Target target, Map<String, String> inbound, Socket socket, boolean head)
            throws IOException {
        HttpURLConnection conn = null;
        boolean retried = false;
        try {
            conn = openConnection(target.url, inbound, head, target);
            int code = conn.getResponseCode();
            Log.i(TAG, "upstream " + code + " range=" + inbound.get("Range")
                    + " url=" + shorten(target.url));
            if (code == 403 && !retried) {
                // The CDN token is bound to the exact request that minted it and expires quickly;
                // refresh it once through the source-provided hook instead of hammering the CDN.
                String freshUrl = target.refresher == null ? "" : target.refresher.refresh();
                if (freshUrl != null && !freshUrl.isEmpty() && !freshUrl.equals(target.url)) {
                    Log.i(TAG, "token expired, retrying once with a refreshed URL");
                    retried = true;
                    conn.disconnect();
                    conn = openConnection(freshUrl, inbound, head, target);
                    int retriedCode = conn.getResponseCode();
                    Log.i(TAG, "upstream after refresh " + retriedCode);
                    if (retriedCode == 200 || retriedCode == 206) {
                        writeAndStream(conn, socket, retriedCode, head);
                        return;
                    }
                }
            }
            writeAndStream(conn, socket, code, head);
        } catch (IOException e) {
            // The CDN rejecting us is expected; report it as-is so MediaPlayer can fail over.
            Log.w(TAG, "upstream error: " + e.getMessage());
            throw e;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void writeAndStream(HttpURLConnection conn, Socket socket, int code, boolean head)
            throws IOException {
        String contentType = conn.getContentType();
        long contentLength = conn.getContentLengthLong();
        String contentRange = conn.getHeaderField("Content-Range");
        String acceptRanges = conn.getHeaderField("Accept-Ranges");

        // MediaPlayer buffers by Content-Length; a 206 that advertises the full file size, or a
        // 200 that advertises a segment size, makes it wait forever. Recompute both from
        // Content-Range and fall back to the connection's own length only when it is consistent.
        long declaredTotal = parseTotal(contentRange);
        long rangeEnd = parseRangeEnd(contentRange);
        boolean partial = code == 206 && declaredTotal >= 0 && rangeEnd >= 0;
        if (partial) {
            long span = rangeEnd - parseRangeStart(contentRange) + 1;
            if (span > 0) contentLength = span;
        } else if (code == 200 && declaredTotal >= 0 && contentLength < 0) {
            contentLength = declaredTotal;
        }

        // A HEAD probe must describe the whole resource, not the (empty) body we return.
        if (head && declaredTotal >= 0) contentLength = declaredTotal;

        OutputStream out = new BufferedOutputStream(socket.getOutputStream());
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ')
                .append(code == 206 ? "Partial Content" : code == 200 ? "OK" : "Status")
                .append("\r\n");
        if (contentType != null && !contentType.isEmpty()) {
            sb.append("Content-Type: ").append(contentType).append("\r\n");
        } else {
            // Some CDNs omit the type on 206 responses; MediaPlayer detects MP4/AAC by probe,
            // but an explicit type avoids an extra sniffing round-trip.
            sb.append("Content-Type: ").append("application/octet-stream").append("\r\n");
        }
        if (contentLength >= 0) {
            sb.append("Content-Length: ").append(contentLength).append("\r\n");
        }
        if (contentRange != null && !contentRange.isEmpty()) {
            sb.append("Content-Range: ").append(contentRange).append("\r\n");
        }
        sb.append("Accept-Ranges: ").append(
                acceptRanges == null || acceptRanges.isEmpty() ? "bytes" : acceptRanges)
                .append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();

        if (head || (code != 200 && code != 206)) {
            if (head) drainHeadBody(conn);
            return;
        }
        InputStream body = conn.getInputStream();
        // Never write past the advertised length: a CDN that keeps the socket open past the
        // declared end would otherwise make the client read the next hop's bytes as audio data.
        long remaining = contentLength >= 0 ? contentLength : Long.MAX_VALUE;
        byte[] buffer = new byte[16 * 1024];
        int n;
        while (remaining > 0 && (n = body.read(buffer, 0, (int) Math.min(buffer.length, remaining)))
                != -1) {
            out.write(buffer, 0, n);
            out.flush();
            remaining -= n;
        }
    }

    /** Releases the response body of a HEAD probe without downloading it. */
    private static void drainHeadBody(HttpURLConnection conn) {
        try (InputStream ignored = conn.getInputStream()) {
            // Nothing to read: HttpURLConnection returns an empty stream for HEAD.
        } catch (IOException ignored) {
            // The status and headers are all the probe needed.
        }
    }

    /** "bytes 0-1023/960887" -> 960887; -1 when unknown or "*". */
    private static long parseTotal(String contentRange) {
        if (contentRange == null) return -1;
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0 || slash == contentRange.length() - 1) return -1;
        try {
            return Long.parseLong(contentRange.substring(slash + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "bytes 0-1023/960887" -> 0; -1 when malformed. */
    private static long parseRangeStart(String contentRange) {
        if (contentRange == null) return -1;
        int space = contentRange.indexOf(' ');
        int dash = contentRange.indexOf('-');
        if (space < 0 || dash <= space) return -1;
        try {
            return Long.parseLong(contentRange.substring(space + 1, dash).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "bytes 0-1023/960887" -> 1023; -1 when malformed. */
    private static long parseRangeEnd(String contentRange) {
        if (contentRange == null) return -1;
        int dash = contentRange.indexOf('-');
        int slash = contentRange.indexOf('/');
        if (dash < 0 || slash <= dash) return -1;
        try {
            return Long.parseLong(contentRange.substring(dash + 1, slash).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private HttpURLConnection openConnection(String url, Map<String, String> inbound,
                                             boolean head, Target target) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(head ? "HEAD" : "GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(12000);
        conn.setInstanceFollowRedirects(true);
        // MediaPlayer's own negotiation is honoured so seeking (Range) keeps working.
        copyIfPresent(inbound, conn, "Range");
        copyIfPresent(inbound, conn, "If-Range");
        conn.setRequestProperty("User-Agent", Http.UA);
        conn.setRequestProperty("Accept", "*/*");
        conn.setRequestProperty("Accept-Encoding", "identity");
        if (target.referer != null && !target.referer.isEmpty()) {
            conn.setRequestProperty("Referer", target.referer);
        }
        if (target.extraHeaders != null) {
            for (Map.Entry<String, String> entry : target.extraHeaders.entrySet()) {
                conn.setRequestProperty(entry.getKey(), entry.getValue());
            }
        }
        return conn;
    }

    private static void copyIfPresent(Map<String, String> inbound, HttpURLConnection conn,
                                      String name) {
        String value = inbound.get(name);
        if (value != null && !value.trim().isEmpty()) {
            conn.setRequestProperty(name, value.trim());
        }
    }

    private Target lookup(String requestLine) {
        int start = requestLine.indexOf("/stream/");
        if (start < 0) return null;
        String tail = requestLine.substring(start + "/stream/".length());
        int space = tail.indexOf(' ');
        if (space > 0) tail = tail.substring(0, space);
        int query = tail.indexOf('?');
        if (query >= 0) tail = tail.substring(0, query);
        try {
            int id = Integer.parseInt(tail.trim());
            synchronized (targets) {
                for (Target target : targets) {
                    if (target.id == id) return target;
                }
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    /** Reads the request head up to and including the terminating blank line. */
    private static Map<String, String> readHeaders(InputStream in, Socket socket)
            throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        int total = 0;
        // A request head always ends with CRLFCRLF (or a bare LFLF from lenient clients).
        while (total < MAX_HEADERS) {
            int b = in.read();
            if (b == -1) return null;
            total++;
            raw.write(b);
            byte[] data = raw.toByteArray();
            int size = data.length;
            if (size >= 2 && data[size - 1] == '\n' && data[size - 2] == '\n') break;
            if (size >= 4 && data[size - 1] == '\n' && data[size - 2] == '\r'
                    && data[size - 3] == '\n' && data[size - 4] == '\r') {
                break;
            }
        }
        String text = new String(raw.toByteArray(), StandardCharsets.ISO_8859_1);
        String[] lines = text.split("\r?\n");
        if (lines.length == 0) return null;
        Map<String, String> headers = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.put("#request", lines[0].trim());
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) continue;
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            headers.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
        }
        return headers;
    }

    private static void writeSimple(OutputStream out, int code, String reason) throws IOException {
        byte[] body = reason.getBytes(StandardCharsets.ISO_8859_1);
        String header = "HTTP/1.1 " + code + " " + reason + "\r\nContent-Length: " + body.length
                + "\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static String shorten(String url) {
        return url.length() > 90 ? url.substring(0, 90) + "…" : url;
    }

    private static final class Target {
        final int id;
        final String url;
        final String referer;
        final Map<String, String> extraHeaders;
        final Refresher refresher;

        Target(int id, String url, String referer, Map<String, String> extraHeaders,
               Refresher refresher) {
            this.id = id;
            this.url = url;
            this.referer = referer;
            this.extraHeaders = extraHeaders;
            this.refresher = refresher;
        }
    }
}
