package dev.vitanative.library;

import android.content.SharedPreferences;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONObject;

/** Profile-local reusable graphics snapshots, limited to known scalar settings. */
final class GraphicsPresetStore {
    static final String PREFIX = "graphics_preset_v1.";
    private static final int MAX_PRESETS = 24, MAX_JSON = 16384;
    record Preset(String id, String name, Map<String, Object> values) {}
    record Change(String key, Object previous, Object effectiveBefore, Object after) {}
    record Plan(String title, List<Change> changes, int skipped) {}
    private record IntSpec(String label, int fallback, int min, int max, String[] choices) {}
    private final SharedPreferences prefs;
    private final Map<String, IntSpec> ints = new LinkedHashMap<>();
    private final Map<String, JSONObject> runtime = new LinkedHashMap<>();

    GraphicsPresetStore(SharedPreferences prefs, RuntimeSettings definitions) {
        this.prefs = prefs;
        choice("texture_budget", "GPU texture cache", GpuMemory.AUTO, "Automatic", "128 MiB", "256 MiB", "512 MiB", "768 MiB", "1024 MiB", "1536 MiB", "2048 MiB");
        choice("graphics_accuracy", "Rendering accuracy", GraphicsAccuracy.BALANCED, "Balanced", "Accurate", "Fast");
        choice("render_scale", "Render scale", 1, "1x", "2x", "3x", "4x", "5x", "6x");
        choice("scale_filter", "Image upscaling", ImageScaling.NATIVE, "Native output", "Nearest neighbour", "Bilinear", "Bicubic", "AMD FSR 1.0");
        choice("post_aa", "Anti-aliasing", AntiAliasing.ORIGINAL, "Off (extra post AA)", "FXAA", "Game original");
        choice("fps_overlay", "FPS overlay", 1, "Off", "Basic", "Full", "FPS only");
        choice("frame_pacing", "Frame pacing", 1, "Original timing", "VBlank aligned", "Immediate");
        choice("frame_precision", "Frame wait precision", 1, "Original", "Low overhead", "200 us", "500 us");
        choice("hud_position", "Overlay position", 1, "Top left", "Top right", "Bottom left", "Bottom right");
        choice("hud_size", "Overlay size", 2, "Small", "Medium", "Large");
        choice("hud_opacity", "Overlay opacity", 2, "55%", "85%", "100%");
        choice("hud_color", "Overlay colour", 1, "Vita blue", "Monochrome", "Amber", "Green", "Violet");
        dimension("hud_mask", "Overlay metrics mask", HudMetrics.MAX_STORED, 1, HudMetrics.MAX_STORED);
        dimension("ratio_w", "Aspect ratio width", 0, 0, 9999);
        dimension("ratio_h", "Aspect ratio height", 0, 0, 9999);
        dimension("screen_zoom", "Picture zoom (%)", 100, 50, 200);
        dimension("screen_pos_x", "Horizontal position (101 = centered)", 101, 1, 201);
        dimension("screen_pos_y", "Vertical position (101 = centered)", 101, 1, 201);
        for (JSONObject option : definitions.group("SCREENS", "Picture"))
            if (java.util.Set.of("aspect", "aspect_ratio").contains(option.optString("key")))
                runtime.put("runtime." + option.optString("key"), option);
        dimension("output_w", "Output width", 0, 0, 3840);
        dimension("output_h", "Output height", 0, 0, 2160);
        dimension(RenderResolution.TARGET_W, "Exact render width (0 = legacy)", 0, 0, RenderResolution.MAX_TARGET_W);
        dimension(RenderResolution.TARGET_H, "Exact render height (0 = legacy)", 0, 0, RenderResolution.MAX_TARGET_H);
        choice("exact_half", "Precise shader conversion", 1, "Off", "On");
        choice("shader_build", "Build-time shaders", 2, "Fast", "Balanced", "Maximum");
        choice("shader_warmup", "Shader warm-up", 2, "Light", "Balanced", "Aggressive", "File warm-up off");
        choice("pipelines", "Pipeline precompilation", 2, "On demand", "Recorded", "Recorded + predicted");
        choice("pipeline_intensity", "Pipeline intensity", 2, "Light", "Balanced", "Aggressive");
        choice("pipeline_startup", "Pipeline preparation timing", 1, "Before gameplay", "Background only");
        choice("cpu_hint", "CPU scheduling", 1, "Android default", "Automatic", "Performance cores", "Efficiency cores", "Manual affinity");
        dimension("cpu_mask", "CPU affinity mask (device CPU IDs)", 0, 0, Integer.MAX_VALUE);
        choice("cpu_priority", "Guest worker priority", 1, "Android default", "Higher (nice -2)", "Lower (nice +5)");
        choice("workers_total", "Compute helper budget", 1, workerChoices(16, false));
        choice("render_workers", "Rendering helper limit", 1, workerChoices(16, true));
        choice("compile_workers", "Shader/pipeline build workers", 1, workerChoices(8, false));
        choice("task_async", "Asynchronous execution", 1, "Automatic", "Synchronous", "Ordered renderer only", "Compilation only", "Both");
        choice("dynamic_scale", "Dynamic render scale", 1, "Off", "30 FPS", "60 FPS", "40 FPS", "45 FPS", "90 FPS", "120 FPS", "Custom target");
        dimension("dynamic_custom_fps", "Custom dynamic target FPS", 60, 15, 240);
        choice("dynamic_speed", "Dynamic adjustment speed", 2, "Slow", "Balanced", "Fast");
        dimension("dynamic_recovery_seconds", "Dynamic resolution recovery (seconds)", 5, 0, 60);
        dimension("dynamic_min", "Dynamic minimum scale", 1, 1, 6);
        dimension("dynamic_max", "Dynamic maximum scale (0 = selected scale)", 0, 0, 6);
        choice("lsfg", "Frame generation", 1, "Off", "Lossless Scaling", "ZeroFG");
        choice("adaptive_fg", "Interpolation pacing", 2, "Fixed", "Adaptive");
        choice("zero_scale", "ZeroFG resolution", 1, "100%", "75%", "50%");
        choice("fg_quality", "Interpolation quality", 1, "Performance", "Quality");
        choice("fg_multiplier", "Output multiplier", 1, "2x", "3x", "4x");
        dimension("fg_output_cap", "Frame generation output cap (0 = automatic)", 0, 0, 240);
        choice("fg_cuts", "Scene change detection", 1, "Off", "On");
        choice("fg_flow", "Motion resolution", 1, "Follow quality", "25%", "50%", "75%", "100%");
        choice("protect_text", "Protect text", 1, "Off", "On");
        choice("fsr_input", "FSR input scale", 1, "Game setting", "Quality", "Performance");
        choice("fsr_sharp", "FSR sharpening", 1, "Game setting", "Off", "Light", "Medium", "Strong");
        for (String group : List.of("Image", "Performance", "Advanced", "Upscaling"))
            for (JSONObject option : definitions.group("GRAPHICS", group))
                runtime.put("runtime." + option.optString("key"), option);
    }

    private static String[] workerChoices(int max, boolean serial) {
        String[] choices = new String[max + (serial ? 2 : 1)];
        choices[0] = "Automatic";
        if (serial) choices[1] = "No helpers (caller only)";
        for (int i = 1; i <= max; i++) choices[i + (serial ? 1 : 0)] = Integer.toString(i);
        return choices;
    }

    private void choice(String key, String label, int fallback, String... choices) {
        ints.put(key, new IntSpec(label, fallback, 1, choices.length, choices));
    }

    private void dimension(String key, String label, int fallback, int min, int max) {
        ints.put(key, new IntSpec(label, fallback, min, max, null));
    }

    Set<String> keys() {
        var result = new java.util.LinkedHashSet<>(ints.keySet());
        result.addAll(runtime.keySet());
        return Set.copyOf(result);
    }

    private static String scoped(String title, String key) {
        if (title != null && !HostedBuild.validTitle(title)) throw new IllegalArgumentException("Invalid title.");
        return title == null ? key : "game." + title + "." + key;
    }

    private Object fallback(String key) {
        IntSpec spec = ints.get(key);
        return spec != null ? spec.fallback() : runtime.get(key).optString("default");
    }

    private boolean valid(String key, Object value) {
        IntSpec spec = ints.get(key);
        if (spec != null) return value instanceof Integer n && n >= spec.min() && n <= spec.max()
                && (!key.equals("fg_output_cap") || FrameLimitPolicy.validCap(n))
                && (!key.equals("hud_mask") || HudMetrics.validStored(n));
        JSONObject option = runtime.get(key);
        if (option == null || !(value instanceof String str) || str.isEmpty() || str.length() > 64) return false;
        var choices = option.optJSONArray("values");
        if (choices != null) {
            for (int i = 0; i < choices.length(); i++) if (str.equals(choices.optString(i))) return true;
            return false;
        }
        try {
            BigDecimal n = new BigDecimal(str);
            return n.compareTo(new BigDecimal(option.optString("min"))) >= 0
                    && n.compareTo(new BigDecimal(option.optString("max"))) <= 0;
        } catch (NumberFormatException malformed) { return false; }
    }

    private Object effective(Map<String, ?> current, String title, String key) {
        if(key.equals(RenderResolution.TARGET_W)||key.equals(RenderResolution.TARGET_H)){
            var target=RenderResolution.requested(current,title);
            return key.equals(RenderResolution.TARGET_W)?target.width():target.height();
        }
        Object value = current.containsKey(scoped(title, key)) ? current.get(scoped(title, key)) : current.get(key);
        if (value == null || Integer.valueOf(0).equals(value) && ints.containsKey(key) && ints.get(key).min() > 0
                || "".equals(value)) return fallback(key);
        return valid(key, value) ? value : null;
    }

    private static boolean pairValid(Map<String, Object> values, String pair) {
        Object x = values.get(pair + "_w"), y = values.get(pair + "_h");
        if (x == null && y == null) return true;
        if (!(x instanceof Integer w) || !(y instanceof Integer h)) return false;
        if (w == 0 && h == 0) return true;
        return switch(pair){
            case "ratio" -> h > 0 && w >= 1.324 * h && w <= 4.41 * h;
            case "render" -> RenderResolution.validTarget(w,h);
            default -> GraphicsPolicy.valid(w, h);
        };
    }

    private static boolean dynamicPairValid(Map<String, Object> values) {
        Object lo = values.get("dynamic_min"), hi = values.get("dynamic_max");
        if (lo == null && hi == null) return true;
        return lo instanceof Integer min && hi instanceof Integer max
                && values.get("render_scale") instanceof Integer base && RenderResolution.validBounds(base, min, max);
    }

    private static void removeBadPairs(Map<String, Object> values) {
        for (String pair : List.of("ratio", "output", "render")) if (!pairValid(values, pair)) {
            values.remove(pair + "_w"); values.remove(pair + "_h");
        }
        if (!dynamicPairValid(values)) { values.remove("dynamic_min"); values.remove("dynamic_max"); }
        if (Integer.valueOf(DynamicResolution.CUSTOM).equals(values.get("dynamic_scale"))
                && !(values.get("dynamic_custom_fps") instanceof Integer fps && DynamicResolution.customValid(fps)))
            values.remove("dynamic_scale");
    }

    Map<String, Object> capture(String title, Set<String> allowed) {
        Map<String, ?> current = prefs.getAll();
        var values = new LinkedHashMap<String, Object>();
        for (String key : keys()) if (allowed.contains(key)) {
            Object value = effective(current, title, key);
            if (value != null && valid(key, value)) values.put(key, value);
        }
        removeBadPairs(values);
        return Map.copyOf(values);
    }

    String describe(String key, Object value) {
        IntSpec spec = ints.get(key);
        if (spec != null) {
            if (spec.choices() != null && value instanceof Integer n && n >= 1 && n <= spec.choices().length)
                return spec.label() + ": " + spec.choices()[n - 1];
            return spec.label() + ": " + (value == null ? "Unknown" : value);
        }
        JSONObject option = runtime.get(key);
        if (option == null) return key;
        String label = value == null ? "Unknown" : value.toString();
        var choices = option.optJSONArray("values");
        var names = option.optJSONArray("labels");
        if (choices != null && names != null) {
            for (int i = 0; i < choices.length(); i++) if (label.equals(choices.optString(i))) label = names.optString(i);
        }
        return option.optString("label") + ": " + label;
    }

    private Map<String, Object> validated(Map<String, ?> values) throws IOException {
        var result = new LinkedHashMap<String, Object>();
        int max = keys().size() + (values.containsKey("power_guard") ? 1 : 0);
        if (values.isEmpty() || values.size() > max) throw new IOException("No valid graphics settings.");
        for (var entry : values.entrySet()) {
            if ("power_guard".equals(entry.getKey())) {
                // Preserve old preset records; ignore the retired option in
                // the effective plan and in new presets.
                if (!(entry.getValue() instanceof Integer retired) || retired < 1 || retired > 2)
                    throw new IOException("Unsupported retired power guard value.");
                continue;
            }
            if (!valid(entry.getKey(), entry.getValue())) throw new IOException("Unsupported graphics setting.");
            result.put(entry.getKey(), entry.getValue());
        }
        if (result.isEmpty()) throw new IOException("No valid graphics settings.");
        if (!pairValid(result, "ratio") || !pairValid(result, "output") || !pairValid(result,"render") || !dynamicPairValid(result))
            throw new IOException("Invalid dimensions or dynamic resolution bounds.");
        if (Integer.valueOf(DynamicResolution.CUSTOM).equals(result.get("dynamic_scale"))
                && !(result.get("dynamic_custom_fps") instanceof Integer fps && DynamicResolution.customValid(fps)))
            throw new IOException("Missing custom dynamic FPS target.");
        return Map.copyOf(result);
    }

    List<Preset> list() {
        var results = new ArrayList<Preset>();
        for (var entry : prefs.getAll().entrySet()) {
            if (!entry.getKey().startsWith(PREFIX) || !(entry.getValue() instanceof String text)
                    || text.length() > MAX_JSON || !entry.getKey().substring(PREFIX.length()).matches("[a-f0-9-]{36}")) continue;
            try {
                JSONObject doc = new JSONObject(text), settings = doc.getJSONObject("settings");
                if (doc.getInt("schema") != 1 || doc.length() != 3) continue;
                String name = cleanName(doc.getString("name"));
                var values = new LinkedHashMap<String, Object>();
                for (var it = settings.keys(); it.hasNext();) {
                    String key = it.next(); values.put(key, settings.get(key));
                }
                results.add(new Preset(entry.getKey(), name, validated(values)));
            } catch (Exception malformed) { /* Leave unreadable records untouched. */ }
        }
        results.sort(java.util.Comparator.comparing(Preset::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Preset::id));
        return List.copyOf(results);
    }

    private static String cleanName(String input) throws IOException {
        String name = input == null ? "" : input.trim();
        if (name.isEmpty() || name.length() > 48 || name.codePoints().anyMatch(Character::isISOControl))
            throw new IOException("Enter a name of 1 to 48 characters.");
        return name;
    }

    void save(String input, Map<String, Object> values) throws IOException {
        String name = cleanName(input);
        var checked = validated(values);
        if (prefs.getAll().keySet().stream().filter(k -> k.startsWith(PREFIX)).count() >= MAX_PRESETS)
            throw new IOException("Remove a saved preset before adding another (24 maximum).");
        if (list().stream().anyMatch(p -> p.name().equalsIgnoreCase(name)))
            throw new IOException("A preset with that name already exists.");
        String id = PREFIX + UUID.randomUUID();
        try {
            String json = new JSONObject().put("schema", 1).put("name", name)
                    .put("settings", new JSONObject(checked)).toString();
            if (!prefs.edit().putString(id, json).commit()) {
                prefs.edit().remove(id).commit();
                throw new IOException("Could not save preset.");
            }
        } catch (org.json.JSONException malformed) { throw new IOException("Could not encode preset.", malformed); }
    }

    boolean contains(Preset preset) { return list().contains(preset); }

    void remove(Preset preset) throws IOException {
        if (!contains(preset)) throw new IOException("Preset changed; open it again.");
        String prior = prefs.getString(preset.id(), "");
        if (!prefs.edit().remove(preset.id()).commit()) {
            prefs.edit().putString(preset.id(), prior).commit();
            throw new IOException("Could not remove preset.");
        }
    }

    private static Object original(Map<String, ?> current, String key) {
        Object value = current.get(key);
        return value instanceof Set<?> set ? Set.copyOf(set) : value;
    }

    Plan preview(String title, Map<String, Object> source, Set<String> allowed) throws IOException {
        var filtered = new LinkedHashMap<>(validated(source));
        filtered.keySet().retainAll(allowed);
        removeBadPairs(filtered);
        // An explicitly chosen old integer preset can be applied on the new
        // runtime without a dormant inherited exact target overriding it.
        if(filtered.containsKey("render_scale")&&!source.containsKey(RenderResolution.TARGET_W)
                &&!source.containsKey(RenderResolution.TARGET_H)&&allowed.containsAll(Set.of(RenderResolution.TARGET_W,RenderResolution.TARGET_H))){
            filtered.put(RenderResolution.TARGET_W,0);filtered.put(RenderResolution.TARGET_H,0);
        }
        Map<String, ?> current = prefs.getAll();
        var changes = new ArrayList<Change>();
        for (String key : new java.util.TreeSet<>(filtered.keySet())) {
            Object before = effective(current, title, key), after = filtered.get(key);
            if (!java.util.Objects.equals(before, after))
                changes.add(new Change(key, original(current, scoped(title, key)), before, after));
        }
        // If one dimension changes, include its paired component in the same
        // reviewed transaction even when the effective value happens to match.
        for (String pair : List.of("ratio", "output", "render", "dynamic")) {
            String w = pair.equals("dynamic") ? "dynamic_min" : pair + "_w";
            String h = pair.equals("dynamic") ? "dynamic_max" : pair + "_h";
            if (changes.stream().anyMatch(c -> c.key().equals(w) || c.key().equals(h))) {
                for (String key : List.of(w, h)) if (changes.stream().noneMatch(c -> c.key().equals(key)))
                    changes.add(new Change(key, original(current, scoped(title, key)), effective(current, title, key), filtered.get(key)));
            }
        }
        if (Integer.valueOf(DynamicResolution.CUSTOM).equals(filtered.get("dynamic_scale"))
                && changes.stream().anyMatch(c -> c.key().equals("dynamic_scale") || c.key().equals("dynamic_custom_fps"))) {
            for (String key : List.of("dynamic_scale", "dynamic_custom_fps"))
                if (changes.stream().noneMatch(c -> c.key().equals(key)))
                    changes.add(new Change(key, original(current, scoped(title, key)), effective(current, title, key), filtered.get(key)));
        }
        changes.sort(java.util.Comparator.comparing(Change::key));
        return new Plan(title, List.copyOf(changes), (int)source.keySet().stream().filter(k->!filtered.containsKey(k)).count());
    }

    private static void write(SharedPreferences.Editor edit, String key, Object value) {
        if (value instanceof Integer n) edit.putInt(key, n);
        else if (value instanceof String text) edit.putString(key, text);
        else if (value == null) edit.remove(key);
        else if (value instanceof Boolean b) edit.putBoolean(key, b);
        else if (value instanceof Long n) edit.putLong(key,n);
        else if (value instanceof Float n) edit.putFloat(key,n);
        else if (value instanceof Set<?> set) {
            var strings = new java.util.HashSet<String>();
            for (Object entry : set) if (entry instanceof String text) strings.add(text);
            edit.putStringSet(key, strings);
        } else throw new IllegalArgumentException("Unsupported existing preference type.");
    }

    void apply(Plan reviewed, Map<String, Object> source, Set<String> allowed) throws IOException {
        if (!reviewed.equals(preview(reviewed.title(), source, allowed)))
            throw new IOException("Graphics settings changed; review again.");
        var edit = prefs.edit();
        for (Change c : reviewed.changes()) write(edit, scoped(reviewed.title(), c.key()), c.after());
        if (!edit.commit()) {
            var rollback = prefs.edit();
            for (Change c : reviewed.changes()) write(rollback, scoped(reviewed.title(), c.key()), c.previous());
            rollback.commit();
            throw new IOException("Could not save graphics settings.");
        }
    }

    void undo(Plan applied) throws IOException {
        Map<String, ?> now = prefs.getAll();
        for (Change c : applied.changes()) if (!java.util.Objects.equals(c.after(),now.get(scoped(applied.title(),c.key()))))
            throw new IOException("Graphics settings changed; latest values were kept.");
        var edit = prefs.edit();
        for (Change c : applied.changes()) write(edit, scoped(applied.title(), c.key()), c.previous());
        if (!edit.commit()) {
            var rollback = prefs.edit();
            for (Change c : applied.changes()) write(rollback, scoped(applied.title(),c.key()), c.after());
            rollback.commit();
            throw new IOException("Could not undo graphics changes.");
        }
    }
}
