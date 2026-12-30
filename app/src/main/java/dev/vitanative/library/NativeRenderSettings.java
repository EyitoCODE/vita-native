package dev.vitanative.library;

import android.app.Activity;
import android.content.Context;
import android.system.Os;
import java.nio.charset.StandardCharsets;

/** Configure the hosted runtime before SDL startup. The archived runtime only
 * understands the legacy 30/60 FPS target, so enhanced range controls are gated
 * by a marker shipped with a verified rebuilt native library. */
public final class NativeRenderSettings {
    private static final String MARKER = "nativ/render-resolution-bounds-v1.txt";
    private static final String TOKEN = "VITANATIVE_RENDER_BOUNDS_V1";
    private static final String EXTENDED_MARKER = "nativ/dynamic-resolution-v2.txt";
    private static final String EXTENDED_TOKEN = "VITANATIVE_DYNAMIC_RESOLUTION_V2";
    private static final String EXACT_MARKER = "nativ/fractional-render-trial-v1.txt";
    private static final String EXACT_TOKEN = "VITANATIVE_FRACTIONAL_RENDER_TRIAL_V1\n";
    private static final String[] TRIAL_FLAGS = {"RECOMP_RATIONAL_EXPERIMENTAL","RECOMP_RATIONAL_SAFE_FALLBACK",
            "RECOMP_RATIONAL_PRIVATE_DEPTH","RECOMP_RATIONAL_GUEST_DEPTH","RECOMP_RATIONAL_F16","RECOMP_RATIONAL_F16_DIRECT",
            "RECOMP_RATIONAL_DIAG"};
    static final String EXACT_ENV = "VITANATIVE_RENDER_TARGET";
    private NativeRenderSettings() {}

    private static boolean marker(Context context, String asset, String token) {
        try (var input = context.getAssets().open(asset)) {
            byte[] bytes = StreamReads.read(input, 65);
            return bytes.length <= 64 && token.equals(new String(bytes, StandardCharsets.US_ASCII).trim());
        } catch (java.io.IOException | RuntimeException unavailable) { return false; }
    }

    static boolean supportsExact(Context context) {
        try(var input=context.getAssets().open(EXACT_MARKER)){
            byte[] bytes=StreamReads.read(input,65);
            return java.util.Arrays.equals(bytes,EXACT_TOKEN.getBytes(StandardCharsets.US_ASCII));
        }catch(java.io.IOException|RuntimeException unavailable){return false;}
    }

    /** Capability, paired exact bounds and reviewed launch settings are all
     * required. Isolated patched sessions keep their original contract. */
    static RenderResolution.Size requestedExact(Activity activity) {
        if (!supportsExact(activity) || activity.getIntent().hasExtra(PatchPlayActivity.TICKET)) return RenderResolution.LEGACY;
        try {
            var intent = activity.getIntent();
            var target = new RenderResolution.Size(intent.getIntExtra("vita_render_w",0), intent.getIntExtra("vita_render_h",0));
            if (!RenderResolution.isTrialExact(target)) return RenderResolution.LEGACY;
            var graphics = intent.getBundleExtra("dev.vitanative.graphics.v1");
            if (graphics == null) return RenderResolution.LEGACY;
            String settings = graphics.getString("runtime_settings", "");
            if (settings.length() > 32768 || !"0".equals(new org.json.JSONObject(settings).optString("fsr")))
                return RenderResolution.LEGACY;
            // Native rechecks these and the actual aspect hook after startup.
            // An already-known conflicting environment is not a trial request.
            String forcedFsr=Os.getenv("RECOMP_FSR");
            if(forcedFsr!=null&&!forcedFsr.isEmpty()&&!"0".equals(forcedFsr)
                    ||Os.getenv("RECOMP_GFX_CHECK")!=null||Os.getenv("RECOMP_MV")!=null
                    ||Os.getenv("RECOMP_TARGET_SCALE")!=null)return RenderResolution.LEGACY;
            return target;
        } catch (org.json.JSONException | RuntimeException malformed) { return RenderResolution.LEGACY; }
    }

    private static boolean clearTrialEnvironment() {
        boolean ok=true;
        // Clear the activation gate first and make every cleanup attempt even
        // if another valid environment operation unexpectedly fails.
        for(String name:TRIAL_FLAGS)try{Os.unsetenv(name);}catch(android.system.ErrnoException|RuntimeException unavailable){ok=false;}
        try{Os.unsetenv(EXACT_ENV);}catch(android.system.ErrnoException|RuntimeException unavailable){ok=false;}
        return ok;
    }

    private static boolean configureExact(Activity activity) {
        if(!clearTrialEnvironment())return false;
        try {
            var target=requestedExact(activity);
            if (!RenderResolution.isTrialExact(target)) return false;
            // Suspend the old integral governor for this launch only. Do not
            // rewrite SSAO, FSR or any persisted user graphics setting.
            for (String name : new String[]{"VITA_DYNAMIC_FPS","VITA_DYNAMIC_MIN","VITA_DYNAMIC_MAX",
                    "VITA_DYNAMIC_SPEED","VITA_DYNAMIC_RECOVERY_MS"}) Os.unsetenv(name);
            // First internal trial excludes guest-backed depth publication.
            // Its environment gate is cleared above, never enabled here.
            // Numeric diagnostics are enabled only for this validated trial.
            for(String flag:TRIAL_FLAGS)if(!"RECOMP_RATIONAL_GUEST_DEPTH".equals(flag))Os.setenv(flag,"1",true);
            Os.setenv(EXACT_ENV,RenderResolution.targetValue(target),true);
            return true;
        } catch (android.system.ErrnoException | RuntimeException unavailable) {
            clearTrialEnvironment();
            return false;
        }
    }

    static boolean supportsExtended(Context context) {
        return marker(context, EXTENDED_MARKER, EXTENDED_TOKEN);
    }

    static boolean supportsBounds(Context context) {
        return supportsExtended(context) || marker(context, MARKER, TOKEN);
    }

    public static void configure(Activity activity) {
        if (configureExact(activity)) return;
        var intent = activity.getIntent();
        if (!intent.hasExtra("vita_dynamic_scale")) return;
        try {
            int choice = intent.getIntExtra("vita_dynamic_scale", 1);
            var graphics = intent.getBundleExtra("dev.vitanative.graphics.v1");
            int base = RenderResolution.scale(graphics == null ? 1 : graphics.getInt("render_scale", 1));
            boolean extended = supportsExtended(activity);
            int target = DynamicResolution.target(choice,
                    intent.getIntExtra("vita_dynamic_custom_fps", DynamicResolution.DEFAULT_CUSTOM_FPS), extended);
            if (target > 0) {
                Os.setenv("VITA_DYNAMIC_FPS", Integer.toString(target), true);
                if (supportsBounds(activity)) {
                    var range = RenderResolution.bounds(base, intent.getIntExtra("vita_dynamic_min", 1),
                            intent.getIntExtra("vita_dynamic_max", 0));
                    Os.setenv("VITA_DYNAMIC_MIN", Integer.toString(range.min()), true);
                    Os.setenv("VITA_DYNAMIC_MAX", Integer.toString(range.max()), true);
                } else {
                    Os.unsetenv("VITA_DYNAMIC_MIN");
                    Os.unsetenv("VITA_DYNAMIC_MAX");
                }
                if (extended) {
                    int speed = DynamicResolution.speed(intent.getIntExtra("vita_dynamic_speed", DynamicResolution.BALANCED));
                    int recovery = DynamicResolution.recovery(intent.getIntExtra("vita_dynamic_recovery_seconds",
                            DynamicResolution.DEFAULT_RECOVERY_SECONDS));
                    Os.setenv("VITA_DYNAMIC_SPEED", Integer.toString(speed), true);
                    Os.setenv("VITA_DYNAMIC_RECOVERY_MS", Integer.toString(recovery * 1000), true);
                } else {
                    Os.unsetenv("VITA_DYNAMIC_SPEED");
                    Os.unsetenv("VITA_DYNAMIC_RECOVERY_MS");
                }
            } else {
                Os.unsetenv("VITA_DYNAMIC_FPS");
                Os.unsetenv("VITA_DYNAMIC_MIN");
                Os.unsetenv("VITA_DYNAMIC_MAX");
                Os.unsetenv("VITA_DYNAMIC_SPEED");
                Os.unsetenv("VITA_DYNAMIC_RECOVERY_MS");
            }
        } catch (android.system.ErrnoException | RuntimeException unavailable) {
            // Retain the native default rather than fail a game launch.
        }
    }
}
