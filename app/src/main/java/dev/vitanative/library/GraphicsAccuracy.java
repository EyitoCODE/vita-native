package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.system.Os;
import android.widget.Toast;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Rendering correctness only. Does not change render/output size, sampling,
 * texture pack selection, temporal/frame generation, AA, FPS or power policy. */
public final class GraphicsAccuracy {
    public static final int BALANCED = 1, ACCURATE = 2, FAST = 3;
    private GraphicsAccuracy() {}
    public static int normalize(int value) {
        return value >= BALANCED && value <= FAST ? value : BALANCED;
    }
    public static boolean fastAvailable(Context c) {
        try (var in = c.getAssets().open("nativ/graphics-accuracy-v1.txt")) {
            return "VITANATIVE_GRAPHICS_ACCURACY_V1".equals(new String(StreamReads.read(in,128),
                    StandardCharsets.US_ASCII).trim());
        } catch (IOException missing) { return false; }
    }
    /** Existing Build 55 consumes the three exactness envs. Fast default
     * cannot be forced safely before knowing the actually selected Vulkan
     * device: enable the request only with the verified native selection gate. */
    public static void configure(Activity a) throws android.system.ErrnoException {
        var options = a.getIntent().getBundleExtra("dev.vitanative.graphics.v1");
        if (options == null) { Os.unsetenv("VITANATIVE_GRAPHICS_ACCURACY"); return; }
        int wanted = normalize(options.getInt("graphics_accuracy", BALANCED));
        boolean precise = options.getBoolean("exact_half", false);
        int effective = wanted == FAST && !fastAvailable(a) ? BALANCED : wanted;
        Os.setenv("VITANATIVE_GRAPHICS_ACCURACY", Integer.toString(effective), true);
        if (effective == ACCURATE || precise) Os.setenv("RECOMP_GPU_F16", "exact", true);
        if (effective == ACCURATE) {
            // CPU reference block decoder for original game textures; the
            // texture-pack and sampler choices stay independent.
            Os.setenv("RECOMP_GPU_NO_BC", "1", true);
            Os.setenv("RECOMP_GPU_VIEW_FAST", "0", true);
        }
        // Balanced/Fast retain authored title overrides; the native selected
        // device decides whether it can use the native F16 shortcut.
        if (wanted != effective) Toast.makeText(a, R.string.accuracy_fast_fallback, Toast.LENGTH_LONG).show();
        android.util.Log.i("VitaGraphics", "Requested accuracy=" + wanted + ", launch policy=" + effective);
    }
    /** Keep recipe/shader directories separate across accuracy policies and
     * explicit title overrides. Default untouched Balanced retains its key. */
    static String cacheSalt() {
        String mode = Os.getenv("VITANATIVE_GRAPHICS_ACCURACY");
        String f16 = Os.getenv("RECOMP_GPU_F16"), bc = Os.getenv("RECOMP_GPU_NO_BC"), view = Os.getenv("RECOMP_GPU_VIEW_FAST");
        if ((mode == null || mode.equals("1")) && (f16 == null || f16.isEmpty()) && bc == null && view == null) return "";
        return "\naccuracy-v1:" + (mode == null ? "1" : mode) + ":" + (f16 == null ? "auto" : f16)
                + ":" + (bc == null ? "auto" : bc) + ":" + (view == null ? "auto" : view);
    }
    public static void report(Activity a, int requested, int active, int reason) {
        if (requested != normalize(requested) || active != normalize(active) || reason < 0 || reason > 2) return;
        android.util.Log.i("VitaGraphics", "Native accuracy policy=" + active + ", requested=" + requested + ", reason=" + reason);
        if (requested == FAST && active != FAST)
            a.runOnUiThread(() -> {
                if (!a.isFinishing() && !a.isDestroyed())
                    Toast.makeText(a, reason == 2 ? R.string.accuracy_fast_override : R.string.accuracy_fast_device,
                            Toast.LENGTH_LONG).show();
            });
    }
}
