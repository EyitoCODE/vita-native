package dev.vitanative.library;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.system.Os;
import android.widget.Toast;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Soft sampled-texture budget, not a device VRAM limit. Renderer owns GPU
 * objects; UI only requests pressure relief and reads atomic estimates. */
public final class GpuMemory {
    public static final int AUTO = 1;
    private static final int[] MIB = {0, 0, 128, 256, 512, 768, 1024, 1536, 2048};
    private static final long MB = 1L << 20;
    private static native void setPressure(boolean low);
    private static native long snapshot();
    private static volatile int configured;
    private static volatile long lastSnapshot;
    private static volatile boolean lowMemory, telemetry;
    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running, pressured, nativeAvailable;
    private int healthySamples, overSamples;
    private long lastWarning = -60000;
    private final Runnable poll = this::sample;
    public static int normalize(int value) { return value >= AUTO && value < MIB.length ? value : AUTO; }
    static String[] choices(Context c) {
        String[] labels = new String[MIB.length];
        labels[0] = c.getString(R.string.gpu_memory_default);
        labels[AUTO] = c.getString(R.string.gpu_memory_auto);
        for (int i = 2; i < MIB.length; i++) labels[i] = c.getString(R.string.gpu_memory_mib, MIB[i]);
        return labels;
    }
    private static ActivityManager.MemoryInfo info(Context c) {
        ActivityManager manager = c.getSystemService(ActivityManager.class);
        var memory = new ActivityManager.MemoryInfo();
        if (manager != null) manager.getMemoryInfo(memory);
        return memory;
    }
    static int budget(Context c, int selection) {
        ActivityManager manager = c.getSystemService(ActivityManager.class);
        long ram = info(c).totalMem / MB;
        long cap = ram > 0 ? Math.max(128, Math.min(2048, ram / 5)) : 256;
        if (manager != null && manager.isLowRamDevice()) cap = Math.min(256, cap);
        int automatic = (int)(ram > 0 ? Math.max(128, Math.min(1024, ram / 8)) : 256);
        int wanted = MIB[normalize(selection)];
        return (int)Math.min(cap, wanted == 0 ? automatic : wanted);
    }
    private static boolean marker(Context c) {
        try (var in = c.getAssets().open("nativ/gpu-memory-v1.txt")) {
            return "VITANATIVE_GPU_MEMORY_V1".equals(new String(StreamReads.read(in, 128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException absent) { return false; }
    }
    private GpuMemory(Activity a, boolean supported) {
        activity = a;
        nativeAvailable = supported;
    }
    /** Existing archived renderer already consumes this bounded legacy env.
     * New telemetry and trimming are separately capability-gated. */
    public static GpuMemory configure(Activity a) throws android.system.ErrnoException {
        var options = a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        int selection = normalize(options == null ? AUTO : options.getInt("texture_budget", AUTO));
        int budget = budget(a, selection);
        if (selection == AUTO) {
            // An exact authored title can recommend a smaller cache.
            try {
                int hint = Integer.parseInt(Os.getenv("RECOMP_GPU_TEX_BUDGET_MB"));
                if (hint >= 128 && hint <= 2048) budget = Math.min(budget, hint);
            } catch (NumberFormatException ignored) {}
        }
        Os.setenv("RECOMP_GPU_TEX_BUDGET_MB", Integer.toString(budget), true);
        configured = budget;
        lastSnapshot = 0;
        lowMemory = false;
        telemetry = marker(a);
        return new GpuMemory(a, telemetry);
    }
    public void resume() {
        if (running) return;
        running = true;
        handler.postDelayed(poll, 2000);
    }
    public void pause() {
        running = false;
        handler.removeCallbacks(poll);
    }
    private void sample() {
        if (!running || activity.isFinishing() || activity.isDestroyed()) return;
        try {
            ActivityManager.MemoryInfo m = info(activity);
            boolean low = m.lowMemory || (m.threshold > 0 && m.availMem <= m.threshold);
            if (low) { pressured = true; healthySamples = 0; }
            else if (pressured && ++healthySamples >= 3) pressured = false;
            lowMemory = pressured;
            if (nativeAvailable) {
                try {
                    setPressure(pressured);
                    lastSnapshot = snapshot();
                } catch (UnsatisfiedLinkError missing) {
                    nativeAvailable = false;
                    telemetry = false;
                    lastSnapshot = 0;
                }
            }
            long s = lastSnapshot;
            int limit = field(s, 32);
            if (limit > 0 && field(s, 0) > limit) overSamples++;
            else overSamples = 0;
            long now = SystemClock.elapsedRealtime();
            if ((pressured || overSamples >= 3) && now - lastWarning >= 60000) {
                lastWarning = now;
                Toast.makeText(activity, pressured ? (nativeAvailable
                        ? R.string.gpu_memory_pressure_trim : R.string.gpu_memory_pressure_legacy)
                        : R.string.gpu_memory_working_set, Toast.LENGTH_LONG).show();
            }
        } catch (RuntimeException unavailable) {
            android.util.Log.w("VitaGpuMemory", "Memory information unavailable", unavailable);
        } finally {
            if (running) handler.postDelayed(poll, 5000);
        }
    }
    private static int field(long value, int shift) { return (int)((value >>> shift) & 0xffffL); }

    /** Last completed renderer frame, not fabricated physical allocation or
     * system RAM. Replacements are included, not added to the total again. */
    static String hudEstimate() {
        long s = lastSnapshot;
        return telemetry && field(s,32)>0 ? field(s,0)+" / "+field(s,32)+" MiB" : "-";
    }
    static String summary(Context c) {
        if (configured <= 0) return c.getString(R.string.gpu_memory_not_configured);
        long s = lastSnapshot;
        int effective = field(s, 32);
        String result = effective > 0 ? c.getString(R.string.gpu_memory_status, field(s, 0),
                field(s, 16), effective, configured)
                : c.getString(telemetry ? R.string.gpu_memory_waiting : R.string.gpu_memory_legacy, configured);
        return lowMemory ? result + "\n" + c.getString(R.string.gpu_memory_low_status) : result;
    }
}
