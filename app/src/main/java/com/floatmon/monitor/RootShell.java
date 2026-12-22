package com.floatmon.monitor;

import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class RootShell implements ShellExecutor {
    private static final String EOF = "__LOADMON_EOF__";
    private static final AtomicLong SEQ = new AtomicLong(1);

    private Process process;
    private BufferedWriter writer;
    private BlockingQueue<String> lines;
    private Thread readerThread;
    private boolean closed;

    @Override
    public synchronized boolean isAvailable() {
        return isAlive();
    }

    public synchronized boolean isAlive() {
        return !closed && process != null && process.isAlive() && writer != null;
    }

    private synchronized boolean ensureStarted() {
        if (isAlive()) return true;
        closeInternal();
        closed = false;
        try {
            process = new ProcessBuilder("su").redirectErrorStream(true).start();
            writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream()));
            lines = new LinkedBlockingQueue<>();
            final BlockingQueue<String> queue = lines;
            final BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            readerThread = new Thread(() -> {
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        queue.offer(line);
                    }
                } catch (IOException ignored) {
                } finally {
                    queue.offer(EOF);
                }
            }, "loadmonitor-root-reader");
            readerThread.setDaemon(true);
            readerThread.start();
            return true;
        } catch (IOException e) {
            closeInternal();
            return false;
        }
    }

    @Override
    public synchronized String exec(String script, long timeoutMs) {
        if (!ensureStarted()) return null;
        final long id = SEQ.getAndIncrement();
        final String marker = "__LOADMON_END_" + id + "__";
        try {
            writer.write(script);
            if (!script.endsWith("\n")) writer.write("\n");
            writer.write("echo " + marker + "\n");
            writer.flush();
        } catch (IOException e) {
            closeInternal();
            return null;
        }

        StringBuilder out = new StringBuilder();
        long deadline = SystemClock.uptimeMillis() + Math.max(500, timeoutMs);
        while (true) {
            long remaining = deadline - SystemClock.uptimeMillis();
            if (remaining <= 0) {
                closeInternal();
                return null;
            }
            String line;
            try {
                line = lines.poll(Math.min(remaining, 100), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            if (line == null) continue;
            if (EOF.equals(line)) {
                closeInternal();
                return null;
            }
            if (marker.equals(line)) return out.toString();
            out.append(line).append('\n');
        }
    }

    public void close() {
        synchronized (this) {
            closed = true;
            closeInternal();
        }
    }

    private void closeInternal() {
        if (writer != null) {
            try {
                writer.write("exit\n");
                writer.flush();
            } catch (IOException ignored) {
            }
        }
        if (process != null) {
            try {
                process.destroy();
            } catch (Exception ignored) {
            }
        }
        process = null;
        writer = null;
        lines = null;
        readerThread = null;
    }

    public static boolean quickCheck() {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            }
            String s = sb.toString();
            return s.contains("uid=0");
        } catch (Exception e) {
            return false;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
