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
            Map.entry("fsr_input",3), Map.entry("fsr_sharp",5), Map.entry("hud_mask",4095),
            Map.entry("protect_text",2), Map.entry("power_guard",2),
            Map.entry("ratio_w",9999), Map.entry("ratio_h",9999),
            Map.entry("output_w",3840), Map.entry("output_h",2160),
            Map.entry("render_scale",6), Map.entry("post_aa",2), Map.entry("exact_half",2),
            Map.entry("fps_overlay",4), Map.entry("hud_position",4), Map.entry("hud_size",3),
            Map.entry("hud_opacity",3), Map.entry("shader_build",3), Map.entry("shader_warmup",3),
            Map.entry("pipelines",3), Map.entry("lsfg",3), Map.entry("adaptive_fg",2),
            Map.entry("dynamic_scale",3), Map.entry("cpu_hint",2), Map.entry("zero_scale",3),
            Map.entry("fg_multiplier",3), Map.entry("fg_quality",2), Map.entry("fg_cuts",2), Map.entry("fg_flow",5));
    private static final String[] KEYS = {"render_scale", "post_aa", "shader_build", "shader_warmup",
            "pipelines", "lsfg", "adaptive_fg"};
    private static final int[][] PRESETS = {
            {1,1,2,1,2,1,2}, {1,2,2,2,2,1,2}, {1,1,3,2,3,1,2}
    };
    static final String[] NAMES = {"Battery saver", "Balanced", "Performance"};
    static final String[] DESCRIPTIONS = {
            "Native resolution, no anti-aliasing and light shader warm-up.",
            "Native resolution, anti-aliasing and recorded pipelines.",
            "Native resolution, no anti-aliasing, maximum shader preparation and predicted pipelines."
    };

    private static String prefix(Game game) { return game == null ? "" : "game." + game.titleId() + "."; }

    static void snapshot(SharedPreferences prefs, Game game, String slot, boolean restore) {
        var edit = prefs.edit();
        for (String name : LIMITS.keySet()) {
            String local = prefix(game) + name;
            if (!restore) {
                int value = prefs.getInt(local,prefs.getInt(name,0));
                edit.putInt(slot+name,value == 0 ? defaultValue(name) : value);
            } else if (prefs.contains(slot+name)) edit.putInt(local,prefs.getInt(slot+name,0));
        }
        edit.apply();
    }

    static void preset(SharedPreferences prefs, Game game, int index) {
        var edit = prefs.edit();
        for (int i = 0; i < KEYS.length; i++) edit.putInt(prefix(game) + KEYS[i], PRESETS[index][i]);
        edit.apply();
    }

    static String current(SharedPreferences prefs, Game game) {
        outer: for (int i = 0; i < PRESETS.length; i++) {
            for (int k = 0; k < KEYS.length; k++) {
                String key = KEYS[k];
                int value = prefs.getInt(prefix(game) + key, prefs.getInt(key, 0));
                if ((value == 0 ? defaultValue(key) : value) != PRESETS[i][k]) continue outer;
            }
            return NAMES[i];
        }
        return "Custom";
    }

    static String export(Context context, Uri uri, SharedPreferences prefs, Game game) throws Exception {
        JSONObject settings = new JSONObject();
        for (String key : LIMITS.keySet()) {
            int value = prefs.getInt(prefix(game) + key, prefs.getInt(key, 0));
            settings.put(key, value == 0 ? defaultValue(key) : value);
        }
        JSONObject document = new JSONObject().put("schema",1).put("title",game.titleId()).put("graphics",settings);
        try (var out = context.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Could not create the settings file.");
            out.write(document.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        return "Graphics settings exported";
    }

    private static int defaultValue(String key) {
        return switch (key) {
            case "fsr_input","fsr_sharp","protect_text","power_guard" -> 1;
            case "hud_mask" -> 4095;
            case "ratio_w","ratio_h","output_w","output_h" -> 0;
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
            if (!Integer.valueOf(1).equals(doc.opt("schema")) || !game.titleId().equals(doc.opt("title")))
                throw new IOException("Select a compatible settings file for " + game.titleId() + ".");
            JSONObject choices = doc.getJSONObject("graphics");
            Map<String,Integer> values = new LinkedHashMap<>();
            var keys = choices.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object raw = choices.get(key);
                boolean dimension = key.startsWith("ratio_") || key.startsWith("output_");
                if (!LIMITS.containsKey(key) || !(raw instanceof Integer n) || n < (dimension ? 0 : 1) || n > LIMITS.get(key))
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
            if (values.isEmpty()) throw new IOException("The file contains no graphics settings.");
            return values;
        } catch (JSONException malformed) {
            throw new IOException("Select a Vita Native graphics settings JSON file.", malformed);
        }
    }
}
