package com.agentmonitor.live;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/**
 * Foreground-only Server-Sent Events (SSE) wakeup client.
 * Pushes ~150ms state transitions while visible and disconnects immediately on pause.
 * Enforces strict per-line (16 KB) and per-frame (128 KB) memory caps against stream floods.
 */
public final class NativeEventStream {
    static final int MAX_LINE_BYTES = 16 * 1024;
    static final int MAX_FRAME_DATA_CHARS = 128 * 1024;

    public interface Listener {
        void onEvent(String kind, String taskId);
        void onRevoked();
    }

    private final Listener listener;
    private final Object lock = new Object();
    private volatile boolean active;
    private volatile boolean connected;
    private String activeToken = "";
    private Thread readerThread;
    private HttpsURLConnection activeConnection;

    public NativeEventStream(Listener listener) {
        this.listener = listener;
    }

    public boolean isConnected() {
        return active && connected;
    }

    public void start(final String token) {
        if (token == null || token.isEmpty()) {
            stop();
            return;
        }
        synchronized (lock) {
            if (active && token.equals(activeToken) && readerThread != null && readerThread.isAlive()) {
                return;
            }
        }
        stop();
        synchronized (lock) {
            active = true;
            connected = false;
            activeToken = token;
            Thread t = new Thread(() -> runLoop(token), "monitor-native-sse");
            t.setDaemon(true);
            readerThread = t;
            t.start();
        }
    }

    public void stop() {
        final HttpsURLConnection connToClose;
        final Thread threadToInterrupt;
        synchronized (lock) {
            active = false;
            connected = false;
            activeToken = "";
            connToClose = activeConnection;
            activeConnection = null;
            threadToInterrupt = readerThread;
            readerThread = null;
        }
        if (threadToInterrupt != null) {
            threadToInterrupt.interrupt();
        }
        if (connToClose != null) {
            Thread closer = new Thread(() -> {
                try { connToClose.disconnect(); } catch (RuntimeException ignored) { }
            }, "monitor-sse-close");
            closer.setDaemon(true);
            closer.start();
        }
    }

    private boolean stillCurrent(String token) {
        synchronized (lock) {
            return active && token.equals(activeToken) && Thread.currentThread() == readerThread;
        }
    }

    /** Reads one UTF-8 line up to {@code maxBytes}, throwing {@link IOException} if exceeded without newline. */
    static String readBoundedLine(InputStream in, ByteArrayOutputStream lineBuf, int maxBytes) throws IOException {
        lineBuf.reset();
        int b;
        boolean sawByte = false;
        while ((b = in.read()) != -1) {
            sawByte = true;
            if (b == '\n') {
                break;
            }
            if (b == '\r') {
                continue;
            }
            if (lineBuf.size() >= maxBytes) {
                throw new IOException("SSE line exceeded " + maxBytes + " bytes");
            }
            lineBuf.write(b);
        }
        if (!sawByte && lineBuf.size() == 0) {
            return null;
        }
        return new String(lineBuf.toByteArray(), StandardCharsets.UTF_8);
    }

    private void runLoop(String token) {
        long backoffMs = 2500L;
        while (stillCurrent(token)) {
            HttpsURLConnection conn = null;
            try {
                conn = NativeApi.openEventStream(token);
                synchronized (lock) {
                    if (!stillCurrent(token)) {
                        conn.disconnect();
                        return;
                    }
                    activeConnection = conn;
                }
                int code = conn.getResponseCode();
                if (code == 401 || code == 403) {
                    connected = false;
                    if (stillCurrent(token)) listener.onRevoked();
                    return;
                }
                if (code != 200) {
                    connected = false;
                    backoffMs = Math.min(30000L, backoffMs * 2);
                } else {
                    try (InputStream rawIn = new java.io.BufferedInputStream(conn.getInputStream(), 4096)) {
                        ByteArrayOutputStream lineBuf = new ByteArrayOutputStream(256);
                        String eventType = "";
                        StringBuilder dataBuf = new StringBuilder();
                        String line;
                        while (stillCurrent(token) && (line = readBoundedLine(rawIn, lineBuf, MAX_LINE_BYTES)) != null) {
                            if (line.isEmpty()) {
                                if (!eventType.isEmpty() || dataBuf.length() > 0) {
                                    backoffMs = 2500L;
                                    dispatchFrame(token, eventType, dataBuf.toString());
                                    eventType = "";
                                    dataBuf.setLength(0);
                                }
                                continue;
                            }
                            if (line.startsWith(":")) {
                                connected = true;
                                continue;
                            }
                            if (line.startsWith("event:")) {
                                eventType = line.substring(6).trim();
                            } else if (line.startsWith("data:")) {
                                String payloadPart = line.substring(5).trim();
                                if (dataBuf.length() + payloadPart.length() + 1 > MAX_FRAME_DATA_CHARS) {
                                    throw new IOException("SSE frame data exceeded " + MAX_FRAME_DATA_CHARS + " chars");
                                }
                                if (dataBuf.length() > 0) dataBuf.append('\n');
                                dataBuf.append(payloadPart);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                connected = false;
            } finally {
                connected = false;
                synchronized (lock) {
                    if (activeConnection == conn) activeConnection = null;
                }
                if (conn != null) {
                    try { conn.disconnect(); } catch (RuntimeException ignored) { }
                }
            }
            if (!stillCurrent(token)) return;
            try {
                Thread.sleep(backoffMs);
            } catch (InterruptedException interrupted) {
                return;
            }
            backoffMs = Math.min(30000L, backoffMs * 2);
        }
    }

    private void dispatchFrame(String token, String eventType, String rawData) {
        if (!stillCurrent(token)) return;
        if ("connected".equals(eventType)) {
            connected = true;
            return;
        }
        if ("revoked".equals(eventType)) {
            connected = false;
            listener.onRevoked();
            stop();
            return;
        }
        if ("update".equals(eventType) || eventType.isEmpty()) {
            connected = true;
            String kind = "snapshot";
            String taskId = "";
            if (rawData != null && rawData.startsWith("{")) {
                try {
                    JSONObject obj = new JSONObject(rawData);
                    kind = obj.optString("kind", "snapshot");
                    taskId = obj.optString("task_id", "");
                } catch (Exception ignored) { }
            }
            listener.onEvent(kind, taskId);
        }
    }
}
