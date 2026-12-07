package com.agentmonitor.live;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/**
 * Foreground-only Server-Sent Events (SSE) wakeup client.
 * Pushes ~150ms state transitions while visible and disconnects immediately on pause.
 */
public final class NativeEventStream {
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
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8), 4096)) {
                        String eventType = "";
                        StringBuilder dataBuf = new StringBuilder();
                        String line;
                        while (stillCurrent(token) && (line = reader.readLine()) != null) {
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
                                if (dataBuf.length() > 0) dataBuf.append('\n');
                                dataBuf.append(line.substring(5).trim());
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
