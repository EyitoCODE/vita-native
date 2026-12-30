package dev.vitanative.library;

import java.util.Map;
import org.json.JSONObject;

/** Decision 114: only reviewed graphics schema entries and their existing env
 * bindings. UI, presets and native schema forwarding share the same boundary.
 * This is not a GPU-code sandbox; native shaders are built-in or separately
 * approved guest translation/frame-generation artifacts. */
public final class PostProcessingPolicy {
    private PostProcessingPolicy() {}
    private static final Map<String,String> GRAPHICS = Map.ofEntries(
            Map.entry("present_mode", "RECOMP_PRESENT_MODE"),
            Map.entry("frames_in_flight", "RECOMP_FRAMES_IN_FLIGHT"),
            Map.entry("anisotropy", "RECOMP_ANISO"),
            Map.entry("texture_lod_bias", "VITANATIVE_TEXTURE_LOD_QUARTERS"),
            Map.entry("shadow_filter", "RECOMP_SHADOW_FILTER"),
            Map.entry("full_res_world", "RECOMP_TARGET_SCALE"),
            Map.entry("ssao", "RECOMP_SSAO_ON"),
            Map.entry("ssao_strength", ""),
            Map.entry("fsr", ""),
            Map.entry("perf_log", ""),
            Map.entry("sharpen", "RECOMP_SHARPEN"));
    public static boolean approvedOption(JSONObject option) {
        if (!"GRAPHICS".equals(option.optString("section"))) return true;
        String key = option.optString("key");
        String env = GRAPHICS.get(key);
        if (env == null || !env.equals(option.optString("environment", ""))) return false;
        if (key.equals("ssao") || key.equals("ssao_strength"))
            return "ssao".equals(option.optString("requires"));
        if (key.equals("fsr")) return "fsr".equals(option.optString("requires"));
        if (key.equals("sharpen"))
            return option.optDouble("min", Double.NaN) == 0.0 && option.optDouble("max", Double.NaN) == 1.0
                    && option.optDouble("step", Double.NaN) == 0.01;
        return true;
    }
}
