package com.floatmon.monitor;

import android.content.pm.PackageManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import rikka.shizuku.Shizuku;

public final class ShizukuShell implements ShellExecutor {
    private static final String EOF = "__LOADMON_EOF__";
    private static final AtomicLong SEQ = new AtomicLong(1);
    private static Method newProcessMethod;

    private Process process;
    private BufferedWriter writer;
    private BlockingQueue<String> lines;
    private Thread readerThread;
    private boolean closed;

    @Override
    public boolean isAvailable() {
        try {
            return Shizuku.pingBinder()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    && isAlive();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isBinderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public synchronized boolean isAlive() {
        return !closed && process != null && process.isAlive() && writer != null;
    }

    private static Method method() throws Exception {
        if (newProcessMethod == null) {
            Method m = Shizuku.class.getDeclaredMethod("newProcess",
                    String[].class, String[].class, String.class);
            m.setAccessible(true);
            newProcessMethod = m;
        }
        return newProcessMethod;
    }

    private synchronized boolean ensureStarted() {
        if (isAlive()) return true;
        closeInternal();
        closed = false;
        if (!waitForBinder(4000) || !hasPermission()) return false;
        try {
            Process p = (Process) method().invoke(null,
                    new String[]{"/system/bin/sh"}, null, null);
            if (p == null) return false;
            process = p;
            writer = new BufferedWriter(new OutputStreamWriter(p.getOutputStream()));
            lines = new LinkedBlockingQueue<>();
            final BlockingQueue<String> queue = lines;
            final BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()));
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
            }, "loadmon-shizuku-reader");
            readerThread.setDaemon(true);
            readerThread.start();
                writer.write("exec 2>&1\n");
            writer.flush();
            return true;
        } catch (Throwable t) {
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
        } catch (Throwable t) {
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
            BlockingQueue<String> q = lines;
            if (q == null) return null;
            try {
                line = q.poll(Math.min(remaining, 100), TimeUnit.MILLISECONDS);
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

    @Override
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
            } catch (Throwable ignored) {
            }
        }
        if (process != null) {
            try {
                process.destroy();
            } catch (Throwable ignored) {
            }
        }
        process = null;
        writer = null;
        lines = null;
        readerThread = null;
    }

    private static boolean waitForBinder(long timeoutMs) {
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (SystemClock.uptimeMillis() < deadline) {
            if (isBinderAlive()) return true;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
