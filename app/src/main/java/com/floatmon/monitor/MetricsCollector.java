package com.floatmon.monitor;

import android.content.Context;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MetricsCollector {
    public interface Listener {
        void onSnapshot(MonitorSnapshot snapshot);
    }

    private static final Pattern NUMBER = Pattern.compile("-?\\d+");
    private static final Pattern FPS_VALUE = Pattern.compile("fps:\\s*([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern MEM_LINE = Pattern.compile("(\\w+):\\s+(\\d+)");

    private final ShellExecutor shell;
    private final DeviceProfile profile;
    private final Listener listener;
    private final BatteryManager batteryManager;
    private final PowerManager powerManager;

    private ScheduledExecutorService executor;
    private int intervalMs = 1000;
    private volatile boolean stopped;

    private long[] prevBusy = new long[32];
    private long[] prevTotal = new long[32];
    private boolean havePrev;

    private float smoothCpu = -1f;
    private float smoothGpu = -1f;
    private double filteredBatteryUa = Double.NaN;

    public MetricsCollector(Context context, ShellExecutor shell, DeviceProfile profile, Listener listener) {
        this.shell = shell;
        this.profile = profile;
        this.listener = listener;
        this.batteryManager = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
        this.powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        int n = Math.max(8, profile == null ? 8 : profile.cpuCount) + 1;
        prevBusy = new long[n];
        prevTotal = new long[n];
    }

    public synchronized void start(int intervalMs) {
        stop();
        stopped = false;
        this.intervalMs = Math.max(500, Math.min(3000, intervalMs));
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "loadmonitor-collector");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::tickSafely, 0, this.intervalMs, TimeUnit.MILLISECONDS);
    }

    public synchronized void setInterval(int intervalMs) {
        if (intervalMs == this.intervalMs && executor != null && !executor.isShutdown()) return;
        start(intervalMs);
    }

    public synchronized void stop() {
        stopped = true;
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void tickSafely() {
        if (stopped) return;
        // No point polling while the screen is off.
        if (powerManager != null && !powerManager.isInteractive()) return;
        MonitorSnapshot s;
        try {
            s = tick();
        } catch (Throwable t) {
            s = new MonitorSnapshot();
            s.error = "读取失败：" + t.getClass().getSimpleName();
            s.timestampMs = System.currentTimeMillis();
        }
        if (stopped) return;
        listener.onSnapshot(s);
    }

    private MonitorSnapshot tick() {
        MonitorSnapshot s = new MonitorSnapshot();
        s.timestampMs = System.currentTimeMillis();
        if (profile == null || shell == null) {
            s.error = "ROOT 未授权";
            return s;
        }

        String output = shell.exec(buildScript(profile), 3500);
        if (output == null) {
            s.error = "ROOT 未授权或读取超时";
            return s;
        }

        List<String> statLines = new ArrayList<>();
        String memLine = null;
        String gpuLine = null;
        String ddrLine = null;
        String ddrMeasureLine = null;
        String fpsLine = null;
        String batLine = null;
        String batUevent = null;
        List<String[]> temps = new ArrayList<>();
        Set<String> cpuTempSet = new HashSet<>(profile.cpuTempPaths);
        Set<String> gpuTempSet = new HashSet<>(profile.gpuTempPaths);
        java.util.Map<String, String> policyCur = new java.util.HashMap<>();

        for (String raw : output.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            int bar = line.indexOf('|');
            if (bar <= 0) continue;
            String key = line.substring(0, bar);
            String rest = line.substring(bar + 1);
            switch (key) {
                case "STAT":
                    for (String one : rest.split(";")) {
                        if (!one.trim().isEmpty()) statLines.add(one.trim());
                    }
                    break;
                case "MEM":
                    memLine = rest;
                    break;
                case "POL": {
                    int p2 = rest.indexOf('|');
                    if (p2 > 0) policyCur.put(rest.substring(0, p2), rest.substring(p2 + 1).trim());
                    break;
                }
                case "GPU":
                    gpuLine = rest;
                    break;
                case "DDR":
                    ddrLine = rest;
                    break;
                case "DDRM":
                    ddrMeasureLine = rest;
                    break;
                case "FPS":
                    fpsLine = rest;
                    break;
                case "TEMP": {
                    int p2 = rest.indexOf('|');
                    if (p2 > 0) temps.add(new String[]{rest.substring(0, p2), rest.substring(p2 + 1).trim()});
                    break;
                }
                case "BAT":
                    batLine = rest;
                    break;
                case "BATUE":
                    batUevent = rest;
                    break;
                default:
                    break;
            }
        }

        if (statLines.isEmpty() && memLine == null) {
            s.error = "未读到内核数据，请检查 Root 授权";
            return s;
        }
        int maxCores = Math.max(8, profile.cpuCount);
        if (prevBusy.length < maxCores + 1) {
            long[] nb = new long[maxCores + 1];
            long[] nt = new long[maxCores + 1];
            System.arraycopy(prevBusy, 0, nb, 0, Math.min(prevBusy.length, nb.length));
            System.arraycopy(prevTotal, 0, nt, 0, Math.min(prevTotal.length, nt.length));
            prevBusy = nb;
            prevTotal = nt;
        }

        long[] curBusy = new long[maxCores + 1];
        long[] curTotal = new long[maxCores + 1];
        long[] deltaBusy = new long[maxCores + 1];
        long[] deltaTotal = new long[maxCores + 1];
        boolean sawAggregate = false;

        for (String stat : statLines) {
            String[] f = stat.trim().split("\\s+");
            if (f.length < 6) continue;
            String name = f[0];
            int idx;
            if ("cpu".equals(name)) {
                idx = 0;
                sawAggregate = true;
            } else if (name.startsWith("cpu")) {
                try {
                    idx = Integer.parseInt(name.substring(3)) + 1;
                } catch (Exception e) {
                    continue;
                }
                if (idx < 0 || idx > maxCores) continue;
            } else {
                continue;
            }
            long total = 0;
            long idle = 0;
            for (int i = 1; i < f.length && i <= 8; i++) {
                try {
                    long v = Long.parseLong(f[i]);
                    total += v;
                    if (i == 4 || i == 5) idle += v;
                } catch (Exception ignored) {
                }
            }
            curTotal[idx] = total;
            curBusy[idx] = total - idle;
            if (havePrev) {
                deltaTotal[idx] = Math.max(0, total - prevTotal[idx]);
                deltaBusy[idx] = Math.max(0, (total - idle) - prevBusy[idx]);
            }
        }

        if (!havePrev) {
            havePrev = true;
            s.cpuLoadPct = 0;
        } else {
            float raw = -1f;
            if (sawAggregate && deltaTotal[0] > 0) {
                raw = clampPct(deltaBusy[0] * 100f / deltaTotal[0]);
            } else {
                long db = 0, dt = 0;
                for (int i = 1; i <= maxCores; i++) {
                    db += deltaBusy[i];
                    dt += deltaTotal[i];
                }
                if (dt > 0) raw = clampPct(db * 100f / dt);
            }
            if (raw >= 0) smoothCpu = smoothCpu < 0 ? raw : smoothCpu * 0.38f + raw * 0.62f;
            s.cpuLoadPct = smoothCpu;
        }

        prevBusy = curBusy;
        prevTotal = curTotal;
        if (!profile.policies.isEmpty()) {
            for (DeviceProfile.Policy pol : profile.policies) {
                MonitorSnapshot.Cluster c = new MonitorSnapshot.Cluster();
                int start = Integer.MAX_VALUE;
                int end = -1;
                long db = 0;
                long dt = 0;
                for (int cpu : parseInts(pol.related)) {
                    start = Math.min(start, cpu);
                    end = Math.max(end, cpu);
                    int idx = cpu + 1;
                    if (idx >= 0 && idx < deltaTotal.length) {
                        db += deltaBusy[idx];
                        dt += deltaTotal[idx];
                    }
                }
                if (start == Integer.MAX_VALUE) {
                    start = pol.firstCpu;
                    end = pol.firstCpu;
                }
                c.startCpu = start;
                c.endCpu = end;
                c.maxMhz = pol.maxKhz > 0 ? pol.maxKhz / 1000L : 0;
                long khz = parseLong(policyCur.get(pol.path), 0);
                c.curMhz = khz > 0 ? khz / 1000L : 0;
                c.loadPct = dt > 0 ? clampPct(db * 100f / dt) : 0f;
                s.clusters.add(c);
            }
            while (s.clusters.size() > 3) {
                MonitorSnapshot.Cluster a = s.clusters.remove(0);
                MonitorSnapshot.Cluster b = s.clusters.remove(0);
                MonitorSnapshot.Cluster merged = new MonitorSnapshot.Cluster();
                merged.startCpu = Math.min(a.startCpu, b.startCpu);
                merged.endCpu = Math.max(a.endCpu, b.endCpu);
                merged.curMhz = b.curMhz;
                merged.maxMhz = Math.max(a.maxMhz, b.maxMhz);
                merged.loadPct = (a.loadPct + b.loadPct) / 2f;
                s.clusters.add(0, merged);
            }
        } else {
            MonitorSnapshot.Cluster c = new MonitorSnapshot.Cluster();
            c.startCpu = 0;
            c.endCpu = Math.max(0, profile.cpuCount - 1);
            c.loadPct = s.cpuLoadPct;
            s.clusters.add(c);
        }
        if (gpuLine != null) {
            String[] f = gpuLine.split("\\|", -1);
            long freq = parseLong(get(f, 0), 0);
            s.gpuMhz = normalizeFreq(freq);
            float load = -1f;
            String loadText = get(f, 1);
            if (loadText != null && !loadText.trim().isEmpty()) {
                int v = firstInt(loadText, -1);
                if (v >= 0) load = clampPct(v);
            }
            if (load < 0) {
                int[] busy = allInts(get(f, 2));
                if (busy.length >= 2 && busy[1] > 0) {
                    load = clampPct(busy[0] * 100f / busy[1]);
                }
            }
            if (load >= 0) smoothGpu = smoothGpu < 0 ? load : smoothGpu * 0.35f + load * 0.65f;
            s.gpuLoadPct = smoothGpu;
        }
        // MCCC reports the DRAM clock in Hz; the displayed rate is 2x that.
        // Fall back to bus_dcvs when the debugfs node is not readable.
        if (ddrMeasureLine != null) {
            long hz = parseLong(ddrMeasureLine.trim(), 0);
            if (hz > 100_000_000L) {
                s.ddrMts = hz / 500_000L; // (Hz * 2) / 1e6, truncated
            } else if (hz > 10_000L) {
                s.ddrMts = hz * 2;
            }
        }
        if (s.ddrMts <= 0 && ddrLine != null) {
            long clockMhz = normalizeFreq(parseLong(ddrLine.trim(), 0));
            s.ddrMts = clockMhz > 0 ? clockMhz * 2 : 0;
        }
        if (memLine != null) {
            long total = 0, available = 0, swapTotal = 0, swapFree = 0;
            for (String part : memLine.split(";")) {
                Matcher m = MEM_LINE.matcher(part);
                if (!m.find()) continue;
                long kb;
                try {
                    kb = Long.parseLong(m.group(2));
                } catch (Exception e) {
                    continue;
                }
                switch (m.group(1)) {
                    case "MemTotal": total = kb; break;
                    case "MemAvailable": available = kb; break;
                    case "SwapTotal": swapTotal = kb; break;
                    case "SwapFree": swapFree = kb; break;
                    default: break;
                }
            }
            if (total > 0) {
                long used = Math.max(0, total - available);
                s.ramPct = clampPct(used * 100f / total);
                s.ramUsedGb = used / 1048576f;
            }
            if (swapTotal > 0) {
                long used = Math.max(0, swapTotal - swapFree);
                s.swapPct = clampPct(used * 100f / swapTotal);
                s.swapUsedGb = used / 1048576f;
            }
        }
        float cpuTemp = -1000, gpuTemp = -1000;
        for (String[] t : temps) {
            float c = normalizeTemp(parseLong(t[1], 0));
            if (c < -50 || c > 180) continue;
            if (cpuTempSet.contains(t[0])) cpuTemp = Math.max(cpuTemp, c);
            if (gpuTempSet.contains(t[0])) gpuTemp = Math.max(gpuTemp, c);
        }
        if (cpuTemp > -100) s.cpuTempC = cpuTemp;
        if (gpuTemp > -100) s.gpuTempC = gpuTemp;
        // BatteryManager is the preferred current source; uevent is a fallback.
        long ueventCurrentUa = Long.MIN_VALUE;
        long voltageUv = 0;
        int cap = -1;
        long tempRaw = 0;
        if (batUevent != null) {
            for (String part : batUevent.split(";")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String k = part.substring(0, eq).trim();
                String v = part.substring(eq + 1).trim();
                switch (k) {
                    case "POWER_SUPPLY_CURRENT_NOW":
                        ueventCurrentUa = parseLong(v, Long.MIN_VALUE);
                        break;
                    case "POWER_SUPPLY_VOLTAGE_NOW":
                        voltageUv = parseLong(v, 0);
                        break;
                    case "POWER_SUPPLY_CAPACITY":
                        cap = (int) parseLong(v, -1);
                        break;
                    case "POWER_SUPPLY_TEMP":
                        tempRaw = parseLong(v, 0);
                        break;
                    case "POWER_SUPPLY_STATUS":
                        s.batteryStatus = v;
                        break;
                    default:
                        break;
                }
            }
        }
        if (batLine != null) {
            String[] f = batLine.split("\\|", -1);
            if (ueventCurrentUa == Long.MIN_VALUE) ueventCurrentUa = parseLong(get(f, 0), Long.MIN_VALUE);
            if (voltageUv == 0) voltageUv = parseLong(get(f, 1), 0);
            if (cap < 0) cap = (int) parseLong(get(f, 2), -1);
            if (tempRaw == 0) tempRaw = parseLong(get(f, 3), 0);
            if (s.batteryStatus == null || s.batteryStatus.isEmpty()) {
                s.batteryStatus = get(f, 4) == null ? "" : get(f, 4).trim();
            }
        }
        if (cap >= 0 && cap <= 100) s.batteryPct = cap;
        if (tempRaw != 0) {
            float t = normalizeTemp(tempRaw);
            if (t > -50 && t < 120) s.batteryTempC = t;
        }

        long currentUa = Long.MIN_VALUE;
        boolean fromBatteryManager = false;
        int bmValue = Integer.MIN_VALUE;
        if (batteryManager != null) {
            try {
                bmValue = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if (bmValue != Integer.MIN_VALUE) {
                    currentUa = bmValue;
                    fromBatteryManager = true;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!fromBatteryManager) currentUa = ueventCurrentUa;

        if (currentUa != Long.MIN_VALUE && voltageUv > 0) {
            // Smooth signed current before converting to watts.
            if (Double.isNaN(filteredBatteryUa)) filteredBatteryUa = currentUa;
            else filteredBatteryUa = filteredBatteryUa * 0.72 + currentUa * 0.28;

            // This gauge uses the opposite sign from AOSP; negate so output is
            // negative and charging is positive.
            s.batteryWatts = (float) (-filteredBatteryUa * (double) voltageUv
                    / 1_000_000_000_000d);
        }

        if (fpsLine != null) {
            Matcher m = FPS_VALUE.matcher(fpsLine);
            if (m.find()) {
                try {
                    float fps = Float.parseFloat(m.group(1));
                    if (fps >= 0 && fps <= 240) {
                        s.fps = String.format(Locale.US, "%.1f", fps);
                    }
                } catch (Exception ignored) {
                }
            }
        } else {
            s.fps = "--";
        }

        s.hasData = s.cpuLoadPct >= 0 || s.ramPct >= 0 || s.gpuMhz > 0;
        if (!s.hasData && s.error == null) s.error = "暂无数据";
        return s;
    }

    private static String buildScript(DeviceProfile p) {
        StringBuilder b = new StringBuilder(2048);
        if (p.ddrMeasurePath != null) {
            b.append("echo \"DDRM|$(cat ").append(p.ddrMeasurePath).append(" 2>/dev/null)\"\n");
        }
        if (p.ddrPath != null) {
            b.append("echo \"DDR|$(cat ").append(p.ddrPath).append(" 2>/dev/null)\"\n");
        }
        if (p.fpsPath != null) {
            b.append("echo \"FPS|$(cat ").append(p.fpsPath).append(" 2>/dev/null)\"\n");
        }
        b.append("echo \"STAT|$(grep '^cpu' /proc/stat | tr '\\n' ';')\"\n");
        b.append("echo \"MEM|$(grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo | tr '\\n' ';')\"\n");
        if (p.policies != null) {
            for (DeviceProfile.Policy pol : p.policies) {
                b.append("echo \"POL|").append(pol.path).append("|$(cat ")
                        .append(pol.path).append("/scaling_cur_freq 2>/dev/null)\"\n");
            }
        }
        if (p.gpuFreqPath != null || p.gpuLoadPath != null || p.gpuBusyPath != null) {
            b.append("echo \"GPU|");
            b.append(p.gpuFreqPath == null ? "" : "$(cat " + p.gpuFreqPath + " 2>/dev/null)");
            b.append("|");
            b.append(p.gpuLoadPath == null ? "" : "$(cat " + p.gpuLoadPath + " 2>/dev/null)");
            b.append("|");
            b.append(p.gpuBusyPath == null ? "" : "$(cat " + p.gpuBusyPath + " 2>/dev/null)");
            b.append("\"\n");
        }
        for (String path : p.cpuTempPaths) {
            b.append("echo \"TEMP|").append(path).append("|$(cat ").append(path).append("/temp 2>/dev/null)\"\n");
        }
        for (String path : p.gpuTempPaths) {
            b.append("echo \"TEMP|").append(path).append("|$(cat ").append(path).append("/temp 2>/dev/null)\"\n");
        }
        if (p.batteryDir != null && !p.batteryDir.isEmpty()) {
            String d = p.batteryDir;
            b.append("echo \"BATUE|$(grep '^POWER_SUPPLY_' ").append(d)
                    .append("/uevent 2>/dev/null | tr '\\n' ';')\"\n");
            b.append("echo \"BAT|$(cat ").append(d).append("/current_now 2>/dev/null)|$(cat ")
                    .append(d).append("/voltage_now 2>/dev/null)|$(cat ")
                    .append(d).append("/capacity 2>/dev/null)|$(cat ")
                    .append(d).append("/temp 2>/dev/null)|$(cat ")
                    .append(d).append("/status 2>/dev/null)\"\n");
        }
        return b.toString();
    }

    private static String get(String[] arr, int idx) {
        return idx >= 0 && idx < arr.length ? arr[idx] : null;
    }

    private static long normalizeFreq(long raw) {
        if (raw <= 0) return 0;
        if (raw > 20_000_000L) return raw / 1_000_000L;
        if (raw > 100_000L) return raw / 1_000L;
        return raw;
    }

    private static float normalizeTemp(long raw) {
        long abs = Math.abs(raw);
        if (abs > 2000) return raw / 1000f;
        if (abs > 200) return raw / 10f;
        return raw;
    }

    private static float clampPct(float v) {
        return Math.max(0f, Math.min(100f, v));
    }

    private static long parseLong(String s, long fallback) {
        if (s == null) return fallback;
        Matcher m = NUMBER.matcher(s);
        if (!m.find()) return fallback;
        try {
            return Long.parseLong(m.group());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static double parseDouble(String s, double fallback) {
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int firstInt(String s, int fallback) {
        if (s == null) return fallback;
        Matcher m = NUMBER.matcher(s);
        if (!m.find()) return fallback;
        try {
            return Integer.parseInt(m.group());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int[] allInts(String s) {
        if (s == null) return new int[0];
        Matcher m = NUMBER.matcher(s);
        List<Integer> list = new ArrayList<>();
        while (m.find()) {
            try {
                list.add(Integer.parseInt(m.group()));
            } catch (Exception ignored) {
            }
        }
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = list.get(i);
        return out;
    }

    private static List<Integer> parseInts(String s) {
        List<Integer> out = new ArrayList<>();
        if (s == null) return out;
        for (String part : s.trim().split("[\\s,]+")) {
            try {
                out.add(Integer.parseInt(part));
            } catch (Exception ignored) {
            }
        }
        return out;
    }
}
