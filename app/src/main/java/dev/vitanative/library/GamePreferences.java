package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONObject;
import org.json.JSONException;

/** Only portable, bounded graphics choices. No paths, profile IDs or game data. */
final class GamePreferences {
    private static final Map<String,Integer> LIMITS = Map.ofEntries(
            Map.entry("fsr_input",3), Map.entry("fsr_sharp",5), Map.entry("hud_mask",HudMetrics.MAX_STORED),
            Map.entry("protect_text",2),
            Map.entry("ratio_w",9999), Map.entry("ratio_h",9999),
            Map.entry("screen_zoom",200), Map.entry("screen_pos_x",201), Map.entry("screen_pos_y",201),
            Map.entry("output_w",3840), Map.entry("output_h",2160),
            Map.entry(RenderResolution.TARGET_W,RenderResolution.MAX_TARGET_W), Map.entry(RenderResolution.TARGET_H,RenderResolution.MAX_TARGET_H),
            Map.entry("render_scale",6), Map.entry("graphics_accuracy",3), Map.entry("texture_budget",8), Map.entry("scale_filter",5), Map.entry("post_aa",3), Map.entry("exact_half",2),
            Map.entry("frame_pacing",3), Map.entry("frame_precision",4),
            Map.entry("fps_overlay",4), Map.entry("hud_position",4), Map.entry("hud_size",3),
            Map.entry("hud_opacity",3), Map.entry("hud_color",5), Map.entry("shader_build",3), Map.entry("shader_warmup",4),
            Map.entry("pipelines",3), Map.entry("pipeline_intensity",3), Map.entry("pipeline_startup",2), Map.entry("lsfg",3), Map.entry("adaptive_fg",2),
            Map.entry("dynamic_scale",8), Map.entry("dynamic_min",6), Map.entry("dynamic_max",6),
            Map.entry("dynamic_custom_fps",240), Map.entry("dynamic_speed",3), Map.entry("dynamic_recovery_seconds",60),
            Map.entry("cpu_hint",5), Map.entry("cpu_mask",Integer.MAX_VALUE), Map.entry("cpu_priority",3), Map.entry("workers_total",17), Map.entry("render_workers",18), Map.entry("compile_workers",9), Map.entry("task_async",5), Map.entry("zero_scale",3),
            Map.entry("fg_multiplier",3), Map.entry("fg_quality",2), Map.entry("fg_cuts",2), Map.entry("fg_flow",5),
            Map.entry("fg_output_cap",240));
    private static final java.util.Set<String> EXTENDED = java.util.Set.of(
            "dynamic_min", "dynamic_max", "dynamic_custom_fps", "dynamic_speed", "dynamic_recovery_seconds",
            "frame_pacing", "frame_precision", "fg_output_cap", "pipeline_intensity", "pipeline_startup", "scale_filter", "screen_zoom", "screen_pos_x", "screen_pos_y", "graphics_accuracy", "texture_budget", "cpu_mask", "cpu_priority", "workers_total", "render_workers", "compile_workers", "task_async", "hud_color");
    private static String prefix(Game game) { return game == null ? "" : "game." + game.titleId() + "."; }

    private static int minimum(String key) {
        if (key.startsWith("ratio_") || key.startsWith("output_")
                || key.equals(RenderResolution.TARGET_W) || key.equals(RenderResolution.TARGET_H) || key.equals("dynamic_max")
                || key.equals("dynamic_recovery_seconds") || key.equals("fg_output_cap") || key.equals("cpu_mask")) return 0;
        if ("screen_zoom".equals(key)) return 50;
        return key.equals("dynamic_custom_fps") ? DynamicResolution.MIN_FPS : 1;
    }

    private static int effective(SharedPreferences prefs, Game game, String key) {
        int value = prefs.getInt(prefix(game) + key, prefs.getInt(key, defaultValue(key)));
        return value >= minimum(key) && value <= LIMITS.get(key)
                && (!key.equals("fg_output_cap") || FrameLimitPolicy.validCap(value))
                && (!key.equals("hud_mask") || HudMetrics.validStored(value)) ? value : defaultValue(key);
    }

    private static Map<String,Integer> effectiveValues(SharedPreferences prefs, Game game) {
        var values = new LinkedHashMap<String,Integer>();
        for (String key : LIMITS.keySet()) if(!key.equals(RenderResolution.TARGET_W)&&!key.equals(RenderResolution.TARGET_H))
            values.put(key, effective(prefs, game, key));
        var target=RenderResolution.requested(prefs.getAll(),game==null?null:game.titleId());
        values.put(RenderResolution.TARGET_W,target.width());
        values.put(RenderResolution.TARGET_H,target.height());
        if (!RenderResolution.validBounds(values.get("render_scale"), values.get("dynamic_min"), values.get("dynamic_max"))) {
            values.put("dynamic_min", 1); values.put("dynamic_max", 0);
        }
        return values;
    }

    static void snapshot(SharedPreferences prefs, Game game, String slot, boolean restore) {
        var edit = prefs.edit();
        if (!restore) {
            effectiveValues(prefs, game).forEach((name, value) -> edit.putInt(slot + name, value));
        } else for (String name : LIMITS.keySet()) if (prefs.contains(slot + name)
                && !name.equals(RenderResolution.TARGET_W) && !name.equals(RenderResolution.TARGET_H)) {
            int value = prefs.getInt(slot + name, defaultValue(name));
            if (value >= minimum(name) && value <= LIMITS.get(name)
                    && (!name.equals("fg_output_cap") || FrameLimitPolicy.validCap(value))
                    && (!name.equals("hud_mask") || HudMetrics.validStored(value)))
                edit.putInt(prefix(game) + name, value);
        }
        if(restore){
            var saved=prefs.getAll();
            Object w=saved.get(slot+RenderResolution.TARGET_W),h=saved.get(slot+RenderResolution.TARGET_H);
            if(w instanceof Integer wi&&h instanceof Integer hi&&RenderResolution.validTarget(wi,hi)){
                edit.putInt(prefix(game)+RenderResolution.TARGET_W,wi).putInt(prefix(game)+RenderResolution.TARGET_H,hi);
            }else if(w==null&&h==null&&prefs.contains(slot+"render_scale")){
                // Old integer-only snapshot means legacy multiplier.
                edit.putInt(prefix(game)+RenderResolution.TARGET_W,0).putInt(prefix(game)+RenderResolution.TARGET_H,0);
            }
        }
        edit.apply();
    }

    static String export(Context context, Uri uri, SharedPreferences prefs, Game game) throws Exception {
        JSONObject settings = new JSONObject();
        var values = effectiveValues(prefs, game);
        boolean extended = values.get("post_aa") == AntiAliasing.ORIGINAL || values.get("shader_warmup") == 4
                || values.get("dynamic_scale") > DynamicResolution.FPS_60 || values.get("cpu_hint") > 2
                || values.get("hud_mask") > HudMetrics.LEGACY
                || EXTENDED.stream().anyMatch(k -> prefs.contains(prefix(game) + k) || prefs.contains(k));
        var stored=prefs.getAll();
        boolean exact=RenderResolution.isExact(RenderResolution.requested(stored,game.titleId()))
                || (!RenderResolution.inherited(stored,game.titleId())
                    && RenderResolution.isExact(RenderResolution.requested(stored,null)));
        for (var entry : values.entrySet()) {
            boolean targetKey=entry.getKey().equals(RenderResolution.TARGET_W)||entry.getKey().equals(RenderResolution.TARGET_H);
            if(targetKey?exact:exact||extended||!EXTENDED.contains(entry.getKey())) settings.put(entry.getKey(), entry.getValue());
        }
        JSONObject document = new JSONObject().put("schema",exact?3:extended?2:1)
                .put("title",game.titleId()).put("graphics",settings);
        try (var out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Could not create the settings file.");
            out.write(document.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        return "Graphics settings exported";
    }

    static int defaultValue(String key) {
        return switch (key) {
            case "fsr_input","fsr_sharp","protect_text","pipeline_startup" -> 1;
            case "hud_mask" -> HudMetrics.MAX_STORED;
            case "hud_color" -> 1;
            case "post_aa" -> AntiAliasing.ORIGINAL;
            case "scale_filter" -> ImageScaling.NATIVE;
            case "graphics_accuracy" -> GraphicsAccuracy.BALANCED;
            case "texture_budget" -> GpuMemory.AUTO;
            case "cpu_mask" -> 0;
            case "cpu_priority", "workers_total", "render_workers", "compile_workers", "task_async" -> 1;
            case "screen_zoom" -> 100;
            case "screen_pos_x", "screen_pos_y" -> 101;
            case "ratio_w","ratio_h","output_w","output_h","render_w","render_h","dynamic_max","fg_output_cap" -> 0;
            case "dynamic_min", "frame_pacing", "frame_precision" -> 1;
            case "dynamic_custom_fps" -> DynamicResolution.DEFAULT_CUSTOM_FPS;
            case "dynamic_speed" -> DynamicResolution.BALANCED;
            case "dynamic_recovery_seconds" -> DynamicResolution.DEFAULT_RECOVERY_SECONDS;
            case "render_scale", "fps_overlay", "hud_position", "lsfg", "exact_half",
                    "dynamic_scale", "cpu_hint", "zero_scale", "fg_quality", "fg_multiplier", "fg_cuts", "fg_flow" -> 1;
            default -> 2;
        };
    }

    static Map<String,Integer> read(Context context, Uri uri, Game game) throws IOException {
        try (var in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Could not open settings.");
            byte[] data = StreamReads.read(in, 16385);
            if (data.length > 16384) throw new IOException("Settings file exceeds 16 KB.");
            var doc = new JSONObject(new String(data, StandardCharsets.UTF_8));
            Object schema = doc.opt("schema");
            boolean exact = Integer.valueOf(3).equals(schema);
            boolean extended = exact || Integer.valueOf(2).equals(schema);
            if ((!extended && !Integer.valueOf(1).equals(schema)) || !game.titleId().equals(doc.opt("title")))
                throw new IOException("Select a compatible settings file for " + game.titleId() + ".");
            JSONObject choices = doc.getJSONObject("graphics");
            Map<String,Integer> values = new LinkedHashMap<>();
            var keys = choices.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object raw = choices.get(key);
                // Accept old valid files, but do not restore the retired
                // battery/thermal guard or export it in new snapshots.
                if ("power_guard".equals(key)) {
                    if (!(raw instanceof Integer retired) || retired < 1 || retired > 2)
                        throw new IOException("Unsupported retired power guard value.");
                    continue;
                }
                if (!LIMITS.containsKey(key) || !(raw instanceof Integer n) || n < minimum(key) || n > LIMITS.get(key)
                        || !exact&&(key.equals(RenderResolution.TARGET_W)||key.equals(RenderResolution.TARGET_H))
                        || key.equals("fg_output_cap") && !FrameLimitPolicy.validCap(n)
                        || key.equals("hud_mask") && !HudMetrics.validStored(n)
                        || !extended && (EXTENDED.contains(key) || key.equals("dynamic_scale") && n > DynamicResolution.FPS_60
                        || key.equals("shader_warmup") && n == 4 || key.equals("post_aa") && n == AntiAliasing.ORIGINAL
                        || key.equals("cpu_hint") && n > 2 || key.equals("hud_mask") && n > HudMetrics.LEGACY))
                    throw new IOException("Unsupported graphics option or value.");
                values.put(prefix(game) + key, n);
                if (key.equals("lsfg") && ((n == 2 && !FrameGeneration.ready(context))
                        || (n == 3 && !FrameGeneration.zeroAvailable(context))))
                    throw new IOException("The frame generator in this file is unavailable on this device.");
            }
            for (String name : new String[]{"ratio","output"}) {
                int w = choices.optInt(name+"_w", -1), h = choices.optInt(name+"_h", -1);
                if ((w == -1 && h == -1) || (w == 0 && h == 0)) continue;
                if (name.equals("ratio") ? h <= 0 || w < 1.324*h || w > 4.41*h : !GraphicsPolicy.valid(w,h))
                    throw new IOException("Invalid dimensions in graphics settings.");
            }
            if(exact){
                Object w=choices.opt(RenderResolution.TARGET_W),h=choices.opt(RenderResolution.TARGET_H);
                if(!(w instanceof Integer wi)||!(h instanceof Integer hi)||!RenderResolution.validTarget(wi,hi))
                    throw new IOException("Invalid exact render dimensions in graphics settings.");
            }else if(choices.has("render_scale")){
                // Importing an older integer-only selection explicitly restores it;
                // otherwise an inherited exact target could override that choice.
                values.put(prefix(game)+RenderResolution.TARGET_W,0);
                values.put(prefix(game)+RenderResolution.TARGET_H,0);
            }
            if (choices.has("dynamic_min") || choices.has("dynamic_max")) {
                if (!choices.has("dynamic_min") || !choices.has("dynamic_max") || !choices.has("render_scale")
                        || !RenderResolution.validBounds(choices.getInt("render_scale"),
                            choices.getInt("dynamic_min"), choices.getInt("dynamic_max")))
                    throw new IOException("Invalid dynamic render scale bounds.");
            }
            if (choices.optInt("dynamic_scale", 1) == DynamicResolution.CUSTOM
                    && !DynamicResolution.customValid(choices.optInt("dynamic_custom_fps", 0)))
                throw new IOException("Invalid custom dynamic FPS target.");
            if (values.isEmpty()) throw new IOException("The file contains no graphics settings.");
            return values;
        } catch (JSONException malformed) {
            throw new IOException("Select a Vita Native graphics settings JSON file.", malformed);
        }
    }
}
