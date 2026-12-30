package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.system.Os;
import android.widget.Toast;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The combined budget covers only optional compute helpers in the renderer
 * and pipeline build pools, not mandatory guest/audio/display/driver threads,
 * the ordered draw dispatcher or the separate program-file indexing service. */
public final class WorkerPolicy {
    public static final int AUTO = 1, SYNC = 2, RENDER_ASYNC = 3, COMPILE_ASYNC = 4, BOTH_ASYNC = 5;
    private record Plan(int total, int compile, int decode, int bounds, int rasterExtra) {}
    private static volatile Plan last = new Plan(-1,-1,-1,-1,-1);
    private static int mode = AUTO;
    private static boolean measured, blocked;
    private static native long snapshot();
    private WorkerPolicy() {}
    static int normalize(int n, int max) { return n >= 1 && n <= max ? n : AUTO; }
    static String[] limits(Context c, int max, boolean serial) {
        String[] out = new String[max + (serial ? 3 : 2)];
        out[0] = "Default";
        out[1] = c.getString(R.string.worker_auto);
        if (serial) out[2] = c.getString(R.string.worker_serial);
        for (int i = 1; i <= max; i++) out[i + (serial ? 2 : 1)] = c.getString(R.string.worker_count, i);
        return out;
    }
    static String[] modes(Context c) {
        return new String[]{"Default", c.getString(R.string.worker_auto), c.getString(R.string.worker_sync),
                c.getString(R.string.worker_render_async), c.getString(R.string.worker_compile_async),
                c.getString(R.string.worker_both_async)};
    }
    private static boolean marker(Context c) {
        try (var in = c.getAssets().open("nativ/worker-pools-v1.txt")) {
            return "VITANATIVE_WORKER_POOLS_V1".equals(new String(StreamReads.read(in, 128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException absent) { return false; }
    }
    private static int authoredCap(String key, int wanted, int min, int max) {
        try {
            int n = Integer.parseInt(Os.getenv(key));
            if (n >= min && n <= max) return Math.min(n, wanted);
        } catch (NumberFormatException ignored) {}
        return wanted;
    }
    /** Only an absent/default or explicitly enabled title choice may be
     * overridden by an explicit async request. Unknown authored values fail
     * closed; Auto preserves the original string. */
    private static boolean titleAllows(String key) {
        String value = Os.getenv(key);
        return value == null || value.isEmpty() || value.equals("1");
    }
    private static boolean buildMayRun() {
        String value = Os.getenv("RECOMP_GPU_ASYNC");
        if (value == null || value.isEmpty()) return !headless();
        // Reserve capacity for ambiguous title values rather than undercount.
        return !value.trim().equals("0");
    }
    private static boolean headless() {
        String s = Os.getenv("RECOMP_HEADLESS"); return s != null && !s.isEmpty() && !s.equals("0");
    }
    private static int cpuCap() { return Math.max(1, Math.min(16, Runtime.getRuntime().availableProcessors())); }

    /** After descriptor and shader-cache options, before SDL loads. Existing
     * Build 55 implements each of these exact legacy envs. Automatic leaves
     * each untouched; manual limits never increase a smaller authored cap. */
    public static void configure(Activity a) throws android.system.ErrnoException {
        var i = a.getIntent();
        int global = normalize(i.getIntExtra("vita_workers_total", AUTO), 17);
        int render = normalize(i.getIntExtra("vita_render_workers", AUTO), 18);
        int compile = normalize(i.getIntExtra("vita_compile_workers", AUTO), 9);
        mode = normalize(i.getIntExtra("vita_task_async", AUTO), BOTH_ASYNC);
        measured = marker(a); blocked = false;
        if (mode != AUTO) {
            boolean wantRender = mode == RENDER_ASYNC || mode == BOTH_ASYNC;
            boolean wantCompile = mode == COMPILE_ASYNC || mode == BOTH_ASYNC;
            boolean renderOk = wantRender && !headless() && titleAllows("RECOMP_GFX_ASYNC") && titleAllows("RECOMP_GFX_ASYNC_SCENES");
            boolean compileOk = wantCompile && !headless() && titleAllows("RECOMP_GPU_ASYNC");
            blocked = wantRender && !renderOk || wantCompile && !compileOk;
            Os.setenv("RECOMP_GFX_ASYNC", renderOk ? "1" : "0", true);
            Os.setenv("RECOMP_GPU_ASYNC", compileOk ? "1" : "0", true);
            if (!compileOk) Os.setenv("RECOMP_GPU_OVERLAP", "0", true);
        }
        boolean compOn = buildMayRun();
        int cpus = cpuCap();
        int total = global == AUTO ? -1 : Math.min(cpus, global - 1);
        int comp = compile == AUTO ? -1 : Math.min(Math.min(8, cpus), compile - 1);
        int renderCap = render == AUTO ? -1 : Math.min(cpus, render - 2);
        if (total >= 0) {
            int target = comp < 0 ? Math.max(1, Math.min(8, (cpus * 2) / 3)) : comp;
            // Keep some renderer capacity on a multi-worker budget unless
            // caller explicitly requested more compiler workers.
            if (comp < 0) target = Math.min(target, Math.max(1, (total * 2) / 3));
            comp = compOn ? Math.min(target, total) : 0;
            // Respect smaller authored compiler count before apportionment.
            if (comp > 0) comp = authoredCap("RECOMP_GPU_ASYNC_THREADS", comp, 1, 8);
            renderCap = renderCap < 0 ? total - comp : Math.min(renderCap, total - comp);
        } else if (comp >= 0) comp = compOn ? authoredCap("RECOMP_GPU_ASYNC_THREADS", comp, 1, 8) : 0;
        if (comp > 0) {
            Os.setenv("RECOMP_GPU_ASYNC_THREADS", Integer.toString(comp), true);
            int predicted = authoredCap("RECOMP_SHADER_PREDICT_WORKERS", Math.min(comp, 2), 1, 8);
            Os.setenv("RECOMP_SHADER_PREDICT_WORKERS", Integer.toString(predicted), true);
        }
        int decode = -1, bounds = -1, rasterExtra = -1;
        if (renderCap >= 0) {
            int d = (renderCap + 1) / 2, b = (renderCap + 2) / 4, r = renderCap - d - b;
            decode = authoredCap("RECOMP_DECODE_THREADS", d, 0, 16);
            bounds = authoredCap("RECOMP_FETCH_BBOX_THREADS", b, 0, 4);
            // Raster count in the legacy renderer includes the calling thread.
            int raster = authoredCap("RECOMP_RASTER_THREADS", r + 1, 1, 16);
            rasterExtra = raster - 1;
            Os.setenv("RECOMP_DECODE_THREADS", Integer.toString(decode), true);
            Os.setenv("RECOMP_FETCH_BBOX_THREADS", Integer.toString(bounds), true);
            Os.setenv("RECOMP_RASTER_THREADS", Integer.toString(raster), true);
        }
        last = new Plan(total, comp, decode, bounds, rasterExtra);
        if (blocked) Toast.makeText(a, R.string.worker_blocked, Toast.LENGTH_LONG).show();
        else if (mode != AUTO && (mode == SYNC || mode == RENDER_ASYNC))
            Toast.makeText(a, R.string.worker_sync_warning, Toast.LENGTH_LONG).show();
    }
    private static String count(Context c, int n) { return n < 0 ? c.getString(R.string.worker_auto) : Integer.toString(n); }
    private static String field(Context c, long n, int shift) {
        int value = (int)((n >>> shift) & 255L);
        return value == 0 ? c.getString(R.string.worker_not_started) : Integer.toString(value - 1);
    }
    static String summary(Context c) {
        Plan p = last;
        String plan = c.getString(R.string.worker_plan, modes(c)[mode], count(c,p.total), count(c,p.compile),
                count(c,p.decode), count(c,p.bounds), count(c,p.rasterExtra));
        if (blocked) plan += "\n" + c.getString(R.string.worker_blocked);
        if (measured) try {
            long s = snapshot();
            return plan + "\n" + c.getString(R.string.worker_actual,
                    field(c,s,0), field(c,s,16), field(c,s,8), field(c,s,24), field(c,s,32));
        } catch (UnsatisfiedLinkError absent) {}
        return plan + "\n" + c.getString(R.string.worker_legacy_status);
    }
}
