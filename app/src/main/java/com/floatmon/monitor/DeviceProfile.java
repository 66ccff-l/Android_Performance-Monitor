package com.floatmon.monitor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
public final class DeviceProfile {
    public static final class Policy {
        public String path;
        public String related;
        public int maxKhz;
        public int firstCpu;
    }

    public static final class Thermal {
        public String path;
        public String type;
    }

    public int cpuCount = 8;
    public final List<Policy> policies = new ArrayList<>();
    public String gpuFreqPath;
    public String gpuLoadPath;
    public String gpuBusyPath;
    public String ddrPath;
    public String ddrMeasurePath;
    public String fpsPath;
    public String batteryDir = "/sys/class/power_supply/battery";
    public final List<String> cpuTempPaths = new ArrayList<>();
    public final List<String> gpuTempPaths = new ArrayList<>();
    public String rawDiscovery = "";

    public boolean hasCpuPolicies() {
        return !policies.isEmpty();
    }

    public static DeviceProfile discover(ShellExecutor shell) {
        DeviceProfile p = new DeviceProfile();
        if (shell == null) return p;

        String script = """
                echo "NCPU|$(ls -d /sys/devices/system/cpu/cpu[0-9]* 2>/dev/null | wc -l)"
                for pol in /sys/devices/system/cpu/cpufreq/policy*; do
                  [ -d "$pol" ] || continue
                  echo "POL|$pol|$(cat "$pol/related_cpus" 2>/dev/null)|$(cat "$pol/affected_cpus" 2>/dev/null)|$(cat "$pol/cpuinfo_max_freq" 2>/dev/null)"
                done
                for d in /sys/class/devfreq/*; do
                  [ -d "$d" ] || continue
                  echo "DEV|$d|$(cat "$d/name" 2>/dev/null)"
                done
                for f in /sys/class/kgsl/kgsl-3d0/gpuclk /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage /sys/class/kgsl/kgsl-3d0/gpubusy /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq /sys/class/kgsl/kgsl-3d0/devfreq/gpu_load; do
                  [ -f "$f" ] && echo "KGSL|$f"
                done
                for f in /sys/class/devfreq/*/gpu_load /sys/class/devfreq/*/load /sys/kernel/gpu/gpu_busy /sys/class/kgsl/kgsl-3d0/devfreq/gpu_load; do
                  [ -f "$f" ] && echo "GLOAD|$f"
                done
                for f in /sys/devices/system/cpu/bus_dcvs/DDR/cur_freq /sys/class/devfreq/*ddr*/cur_freq /sys/class/devfreq/*DDR*/cur_freq; do
                  [ -f "$f" ] && echo "DDRFILE|$f"
                done
                for f in /sys/class/drm/*/measured_fps /sys/devices/platform/soc/*/drm/card*/*/measured_fps /sys/devices/virtual/graphics/fb*/measured_fps; do
                  [ -f "$f" ] && echo "FPSFILE|$f"
                done
                DBG=$(awk '$3=="debugfs"{print $2; exit}' /proc/mounts 2>/dev/null)
                for d in "$DBG" /sys/kernel/debug; do
                  [ -n "$d" ] || continue
                  f="$d/clk/measure_only_mccc_clk/clk_measure"
                  [ -f "$f" ] && echo "DDRMEAS|$f"
                done
                echo "BATT|$(ls -d /sys/class/power_supply/battery 2>/dev/null | head -1)"
                for z in /sys/class/thermal/thermal_zone*; do
                  [ -d "$z" ] || continue
                  echo "TZ|$z|$(cat "$z/type" 2>/dev/null)"
                done
                """;
        String out = shell.exec(script, 15000);
        if (out == null) return p;
        p.rawDiscovery = out;

        List<Thermal> zones = new ArrayList<>();
        String genericGpuFreq = null;
        String genericGpuLoad = null;
        String ddrFile = null;

        for (String line : out.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] f = line.split("\\|", -1);
            if (f.length < 2) continue;
            switch (f[0]) {
                case "NCPU": {
                    try {
                        p.cpuCount = Math.max(1, Integer.parseInt(f[1].trim()));
                    } catch (Exception ignored) {
                    }
                    break;
                }
                case "POL": {
                    if (f.length < 5) break;
                    Policy pol = new Policy();
                    pol.path = f[1].trim();
                    pol.related = f[2].trim();
                    if (pol.related.isEmpty()) pol.related = f[3].trim();
                    try {
                        pol.maxKhz = Integer.parseInt(f[4].trim());
                    } catch (Exception ignored) {
                    }
                    pol.firstCpu = firstInt(pol.related, 0);
                    if (!pol.path.isEmpty()) p.policies.add(pol);
                    break;
                }
                case "DEV": {
                    String path = f[1].trim();
                    String name = f.length > 2 ? f[2].trim().toLowerCase() : "";
                    if (name.contains("kgsl") || name.contains("gpu") || name.contains("mali")) {
                        if (genericGpuFreq == null) genericGpuFreq = path + "/cur_freq";
                        if (genericGpuLoad == null) genericGpuLoad = path + "/gpu_load";
                    }
                    if (name.contains("ddr") || name.contains("mem")) {
                        if (ddrFile == null) ddrFile = path + "/cur_freq";
                    }
                    break;
                }
                case "KGSL": {
                    String path = f[1].trim();
                    if (path.endsWith("gpuclk")) p.gpuFreqPath = path;
                    else if (path.endsWith("gpu_busy_percentage")) p.gpuLoadPath = path;
                    else if (path.endsWith("gpubusy")) p.gpuBusyPath = path;
                    else if (path.endsWith("devfreq/gpu_load")) {
                        if (p.gpuLoadPath == null) p.gpuLoadPath = path;
                    }
                    break;
                }
                case "GLOAD": {
                    if (p.gpuLoadPath == null) p.gpuLoadPath = f[1].trim();
                    break;
                }
                case "DDRFILE": {
                    if (ddrFile == null) ddrFile = f[1].trim();
                    break;
                }
                case "FPSFILE": {
                    // Prefer the primary CRTC: kernels name the class device either
                    // "sde-crtc-0" or "card0-sde-crtc-0" depending on version.
                    String path = f[1].trim();
                    if (p.fpsPath == null || path.endsWith("sde-crtc-0/measured_fps")) {
                        p.fpsPath = path;
                    }
                    break;
                }
                case "DDRMEAS": {
                    if (p.ddrMeasurePath == null) p.ddrMeasurePath = f[1].trim();
                    break;
                }
                case "BATT": {
                    if (f.length > 1 && !f[1].trim().isEmpty()) p.batteryDir = f[1].trim();
                    break;
                }
                case "TZ": {
                    if (f.length < 3) break;
                    Thermal t = new Thermal();
                    t.path = f[1].trim();
                    t.type = f[2].trim().toLowerCase();
                    zones.add(t);
                    break;
                }
                default:
                    break;
            }
        }

        if (p.gpuFreqPath == null) p.gpuFreqPath = genericGpuFreq;
        if (p.gpuLoadPath == null) p.gpuLoadPath = genericGpuLoad;
        if (ddrFile != null) p.ddrPath = ddrFile;

        p.policies.sort(Comparator.comparingInt(o -> o.firstCpu));
        if (p.policies.isEmpty() && p.cpuCount > 0) {
            Policy all = new Policy();
            all.path = "/sys/devices/system/cpu/cpufreq/policy0";
            all.related = "0";
            all.firstCpu = 0;
            p.policies.add(all);
        }

        chooseThermalZones(p, zones);
        return p;
    }

    private static void chooseThermalZones(DeviceProfile p, List<Thermal> zones) {
        String cpuTherm = null;
        String socTherm = null;
        String bigCore = null;
        String bigCore2 = null;
        List<String> cpuss = new ArrayList<>();
        List<String> cpuCores = new ArrayList<>();
        List<String> gpuss = new ArrayList<>();
        List<String> gpuGeneric = new ArrayList<>();

        for (Thermal t : zones) {
            if (t.type.contains("cpu_therm") || t.type.equals("cpu-therm")) cpuTherm = t.path;
            if (socTherm == null && (t.type.contains("soc_therm") || t.type.equals("soc-thermal"))) {
                socTherm = t.path;
            }
            if (t.type.startsWith("cpuss") || t.type.contains("cpuss")) cpuss.add(t.path);
            if (bigCore == null && (t.type.equals("cpu-1-0-0") || t.type.equals("cpu_1_0_0"))) {
                bigCore = t.path;
            }
            if (bigCore2 == null && (t.type.equals("cpu-1-1-0") || t.type.equals("cpu_1_1_0"))) {
                bigCore2 = t.path;
            }
            if (t.type.startsWith("cpu-") || t.type.startsWith("cpu_")) cpuCores.add(t.path);
            if (t.type.startsWith("gpuss") || t.type.startsWith("gpu-") || t.type.contains("gpu_therm")) {
                gpuss.add(t.path);
            }
            if (t.type.contains("gpu") && !gpuss.contains(t.path)) gpuGeneric.add(t.path);
        }

        if (bigCore != null) {
            // Big-core hotspot sensors react faster than cpu_therm.
            p.cpuTempPaths.add(bigCore);
            if (bigCore2 != null) p.cpuTempPaths.add(bigCore2);
        } else if (!cpuss.isEmpty()) {
            p.cpuTempPaths.addAll(cpuss.subList(0, Math.min(4, cpuss.size())));
        } else if (cpuTherm != null) {
            p.cpuTempPaths.add(cpuTherm);
        } else if (socTherm != null) {
            p.cpuTempPaths.add(socTherm);
        } else if (!cpuCores.isEmpty()) {
            p.cpuTempPaths.addAll(cpuCores.subList(0, Math.min(4, cpuCores.size())));
        }

        if (!gpuss.isEmpty()) {
            p.gpuTempPaths.addAll(gpuss.subList(0, Math.min(8, gpuss.size())));
        } else if (!gpuGeneric.isEmpty()) {
            p.gpuTempPaths.addAll(gpuGeneric.subList(0, Math.min(3, gpuGeneric.size())));
        }
    }

    private static int firstInt(String value, int fallback) {
        if (value == null) return fallback;
        String[] parts = value.trim().split("\\s+");
        for (String part : parts) {
            try {
                return Integer.parseInt(part);
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }
}
