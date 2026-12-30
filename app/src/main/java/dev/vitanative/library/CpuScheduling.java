package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.system.Os;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Host scheduling requests for guest-created workers only. Guest Vita
 * scheduling semantics, worker count, Android main and renderer are separate. */
public final class CpuScheduling {
    public static final int DEFAULT = 1, AUTO = 2, PERFORMANCE = 3, EFFICIENCY = 4, MANUAL = 5;
    private static int requested = DEFAULT, priority = 1;
    private static boolean nativePolicy, legacy;
    private static native long snapshot();
    private CpuScheduling() {}
    static int mode(int n) { return n >= DEFAULT && n <= MANUAL ? n : DEFAULT; }
    static int priority(int n) { return n >= 1 && n <= 3 ? n : 1; }
    static boolean available(Context c) {
        try (var in = c.getAssets().open("nativ/cpu-scheduling-v1.txt")) {
            return "VITANATIVE_CPU_SCHEDULING_V1".equals(new String(StreamReads.read(in, 128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    /** The launch process may have a different native mask, so the renderer
     * must independently reject absent CPUs. UI supports IDs 0..30 only. */
    static int allowedMask() {
        try (var in = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (!line.startsWith("Cpus_allowed_list:")) continue;
                String list = line.substring(line.indexOf(':') + 1).trim();
                if (list.length() > 512 || list.isEmpty()) return 0;
                int mask = 0;
                for (String part : list.split(",", -1)) {
                    String[] limits = part.split("-", -1);
                    if (limits.length > 2) return 0;
                    int a = Integer.parseInt(limits[0]), b = limits.length == 2 ? Integer.parseInt(limits[1]) : a;
                    if (a < 0 || b < a || b > 4095) return 0;
                    for (int i = a; i <= Math.min(b, 30); i++) mask |= 1 << i;
                }
                return mask;
            }
        } catch (IOException | RuntimeException unavailable) {}
        return 0;
    }
    static String maskLabel(Context c, int mask) {
        if (mask <= 0) return c.getString(R.string.cpu_mask_none);
        var cores = new java.util.ArrayList<String>();
        for (int i = 0; i < 31; i++) if ((mask & (1 << i)) != 0) cores.add(Integer.toString(i));
        return String.join(", ", cores);
    }
    static String[] modes(Context c, boolean complete) {
        String d = c.getString(R.string.cpu_default), a = c.getString(R.string.cpu_auto);
        return complete ? new String[]{"Default", d, a, c.getString(R.string.cpu_performance),
                c.getString(R.string.cpu_efficiency), c.getString(R.string.cpu_manual)}
                : new String[]{"Default", d, c.getString(R.string.cpu_legacy)};
    }
    public static void configure(Activity a) throws android.system.ErrnoException {
        var intent = a.getIntent();
        requested = mode(intent.getIntExtra("vita_cpu_hint", DEFAULT));
        priority = priority(intent.getIntExtra("vita_cpu_priority", 1));
        nativePolicy = available(a);
        legacy = !nativePolicy && requested == AUTO && GraphicsPolicy.qualcomm();
        Os.unsetenv("VITA_BIG_CORES");
        Os.unsetenv("VITANATIVE_CPU_MODE");
        Os.unsetenv("VITANATIVE_CPU_MASK");
        Os.unsetenv("VITANATIVE_CPU_PRIORITY");
        if (nativePolicy) {
            Os.setenv("VITANATIVE_CPU_MODE", Integer.toString(requested), true);
            Os.setenv("VITANATIVE_CPU_PRIORITY", Integer.toString(priority), true);
            int mask = intent.getIntExtra("vita_cpu_mask", 0);
            Os.setenv("VITANATIVE_CPU_MASK", Integer.toString(Math.max(0, mask)), true);
        } else if (legacy) Os.setenv("VITA_BIG_CORES", "1", true);
        if ((!nativePolicy && (requested != DEFAULT && !legacy || priority != 1))
                || nativePolicy && requested == MANUAL && intent.getIntExtra("vita_cpu_mask", 0) <= 0)
            Toast.makeText(a, R.string.cpu_fallback, Toast.LENGTH_LONG).show();
    }
    private static int field(long n, int shift) { return (int)((n >>> shift) & 0xffffL); }
    static String summary(Context c) {
        if (legacy) return c.getString(R.string.cpu_legacy_status);
        if (!nativePolicy) return c.getString(R.string.cpu_default_status);
        if (requested == DEFAULT && priority == 1) return c.getString(R.string.cpu_default_status);
        try {
            long n = snapshot();
            return c.getString(R.string.cpu_status, modes(c, true)[requested], field(n, 0), field(n, 16),
                    field(n, 32), field(n, 48));
        } catch (UnsatisfiedLinkError missing) {
            return c.getString(R.string.cpu_status_unavailable);
        }
    }
}
