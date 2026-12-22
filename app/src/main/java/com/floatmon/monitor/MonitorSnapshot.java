package com.floatmon.monitor;

import java.util.ArrayList;
import java.util.List;

public final class MonitorSnapshot {
    public static final class Cluster {
        public int startCpu;
        public int endCpu;
        public long curMhz;
        public long maxMhz;
        public float loadPct;

        public String label() {
            if (startCpu == endCpu) return "#" + startCpu;
            return "#" + startCpu + "~" + endCpu;
        }
    }

    public boolean hasData;
    public String error;

    public float cpuLoadPct = -1f;
    public float gpuLoadPct = -1f;
    public float ramPct = -1f;
    public float swapPct = -1f;
    public float ramUsedGb = -1f;
    public float swapUsedGb = -1f;
    public float cpuTempC = -1f;
    public float gpuTempC = -1f;
    public float batteryTempC = -1f;
    public float batteryWatts = Float.NaN;
    public int batteryPct = -1;
    public long ddrMts;
    public long gpuMhz;
    public long gpuMaxMhz;

    public String fps = "--";
    public String batteryStatus = "";

    public long timestampMs;
    public final List<Cluster> clusters = new ArrayList<>();

    public String summary() {
        if (error != null) return "负载监视器：" + error;
        if (!hasData) return "负载监视器：正在读取数据";
        StringBuilder sb = new StringBuilder("负载监视器：");
        sb.append("CPU ").append(Math.round(cpuLoadPct)).append("%");
        if (cpuTempC >= 0) sb.append(" ").append(String.format(java.util.Locale.US, "%.1f°C", cpuTempC));
        if (gpuLoadPct >= 0) sb.append("，GPU ").append(Math.round(gpuLoadPct)).append("%");
        sb.append("，内存 ").append(Math.round(ramPct)).append("%");
        return sb.toString();
    }
}
