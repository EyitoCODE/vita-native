package dev.vitanative.library;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

/** Read public Android counters and optional read-only device counters off the UI thread. */
final class HudSensors {
    static final String NA = "—";
    private static final String GPU = "/sys/class/kgsl/kgsl-3d0/";
    private static final String CPU = "/sys/devices/system/cpu/cpufreq/";
    private final java.util.Set<String> inaccessible = new java.util.HashSet<>();
    private final java.util.Map<String,Long> policies = new java.util.LinkedHashMap<>();
    private boolean discovered;
    volatile String[] values = {NA, NA, NA, NA, NA, NA, NA};

    private long read(String path) {
        if (inaccessible.contains(path)) return -1;
        try (var in = new BufferedReader(new FileReader(path), 128)) {
            String line = in.readLine();
            return line == null ? -1 : Long.parseLong(line.trim().split("[^0-9]+", 2)[0]);
        } catch (java.io.IOException | SecurityException unavailable) {
            inaccessible.add(path);
        } catch (NumberFormatException ignored) {}
        return -1;
    }

    private String clock() {
        if (!discovered) {
            discovered = true;
            for (int i = 0; i < Runtime.getRuntime().availableProcessors(); i++) {
                String base = CPU + "policy" + i + "/";
                long max = read(base + "cpuinfo_max_freq");
                if (max > 0) policies.put(base, max);
            }
        }
        double peak = -1;
        for (var policy : policies.entrySet()) {
            long hz = read(policy.getKey() + "scaling_cur_freq");
            if (hz > 0) peak = Math.max(peak, 100.0 * hz / policy.getValue());
        }
        return peak < 0 ? NA : Math.round(peak) + "%";
    }

    void sample(Context context) {
        long load = read(GPU + "gpu_busy_percentage");
        long frequency = read(GPU + "devfreq/cur_freq");
        if (frequency <= 0) frequency = read(GPU + "gpuclk");
        String gpu = (load >= 0 && load <= 100 ? load + "%" : NA) + "  "
                + (frequency > 0 ? Math.round(frequency / 1e6) + "M" : NA);
        String temp = NA, watts = NA, battery = NA;
        Intent power = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (power != null) {
            int t = power.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (t != Integer.MIN_VALUE) temp = Math.round(t / 10f) + "°";
            int level = power.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = power.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
            if (level >= 0 && scale > 0) battery = Math.round(level * 100f / scale) + "%";
            int mv = power.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
            int ua = context.getSystemService(BatteryManager.class)
                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            if (mv > 0 && ua != Integer.MIN_VALUE && ua != 0)
                watts = String.format(Locale.US, "%+.1f W", ua * (double)mv / 1e9);
        }
        var info = new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(info);
        double gb = 1073741824.0;
        String ram = String.format(Locale.US, "%.1f / %.1f GB", (info.totalMem - info.availMem)/gb, info.totalMem/gb);
        String game = String.format(Locale.US, "%.1f GB", android.os.Debug.getPss()/1048576.0);
        values = new String[]{gpu, clock(), temp, watts, battery, game, ram};
    }
}
