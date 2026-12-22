package com.floatmon.monitor;

public interface ShellExecutor {
    String exec(String script, long timeoutMs);

    boolean isAvailable();

    default void close() {
    }
}
