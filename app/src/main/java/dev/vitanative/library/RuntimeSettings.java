package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Reads the runtime option schema and resolves profile defaults and per-title overrides for launch. */
final class RuntimeSettings {
    private final List<JSONObject> definitions = new ArrayList<>();

    RuntimeSettings(Activity activity) {
        try (InputStream input = activity.getAssets().open("runtime-options.json")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
            JSONObject schema = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            JSONArray options = schema.getJSONArray("options");
            JSONObject shared = schema.getJSONObject("choices");
            for (int i = 0; i < options.length(); i++) {
                JSONObject option = options.getJSONObject(i);
                if (option.has("choices")) {
                    JSONObject choices = shared.getJSONObject(option.getString("choices"));
                    option.put("values", choices.getJSONArray("values"));
                    option.put("labels", choices.getJSONArray("labels"));
                }
                definitions.add(option);
            }
        } catch (Exception error) {
            throw new IllegalStateException("Could not read runtime settings", error);
        }
    }

    List<JSONObject> group(String section, String group) {
        List<JSONObject> result = new ArrayList<>();
        for (JSONObject option : definitions) {
            if (section.equals(option.optString("section")) && group.equals(option.optString("group"))) result.add(option);
        }
        return result;
    }

    List<String> keys(String section) {
        List<String> keys = new ArrayList<>();
        for (JSONObject option : definitions) {
            if (section.equals(option.optString("section"))) keys.add("runtime." + option.optString("key"));
        }
        return keys;
    }

    void capture(Activity owner, SharedPreferences prefs, Game game, Runnable redraw) {
        var buttons = group("CONTROLS", "Button mapping");
        String[] labels = buttons.stream().map(o -> o.optString("label")).toArray(String[]::new);
        new android.app.AlertDialog.Builder(owner).setTitle("Choose a Vita action").setItems(labels, (d, index) -> {
            var selected = buttons.get(index);
            String name = selected.optString("key");
            var dialog = new android.app.AlertDialog.Builder(owner).setTitle(labels[index])
                    .setMessage("Press a controller button. If already assigned, the two bindings will swap. For analog triggers, use the manual list.")
                    .setNegativeButton("Cancel", null).create();
            dialog.setOnKeyListener((current, code, event) -> {
                if (!event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD)
                        && !event.isFromSource(android.view.InputDevice.SOURCE_DPAD)) return false;
                String binding = switch (code) {
                    case android.view.KeyEvent.KEYCODE_BUTTON_A -> "south";
                    case android.view.KeyEvent.KEYCODE_BUTTON_B -> "east";
                    case android.view.KeyEvent.KEYCODE_BUTTON_X -> "west";
                    case android.view.KeyEvent.KEYCODE_BUTTON_Y -> "north";
                    case android.view.KeyEvent.KEYCODE_BUTTON_START -> "start";
                    case android.view.KeyEvent.KEYCODE_BUTTON_SELECT -> "back";
                    case android.view.KeyEvent.KEYCODE_BUTTON_L1 -> "left_shoulder";
                    case android.view.KeyEvent.KEYCODE_BUTTON_R1 -> "right_shoulder";
                    case android.view.KeyEvent.KEYCODE_BUTTON_L2 -> "left_trigger";
                    case android.view.KeyEvent.KEYCODE_BUTTON_R2 -> "right_trigger";
                    case android.view.KeyEvent.KEYCODE_BUTTON_THUMBL -> "left_stick";
                    case android.view.KeyEvent.KEYCODE_BUTTON_THUMBR -> "right_stick";
                    case android.view.KeyEvent.KEYCODE_DPAD_UP -> "dpad_up";
                    case android.view.KeyEvent.KEYCODE_DPAD_DOWN -> "dpad_down";
                    case android.view.KeyEvent.KEYCODE_DPAD_LEFT -> "dpad_left";
                    case android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> "dpad_right";
                    default -> null;
                };
                if (binding == null) return false;
                if (event.getAction() != android.view.KeyEvent.ACTION_UP || event.isCanceled()) return true;
                var changes = prefs.edit();
                String previous = bindingValue(prefs, game, selected);
                for (var other : buttons) {
                    if (other != selected && binding.equals(bindingValue(prefs, game, other))) {
                        changes.putString(key(game, other.optString("key")), previous);
                        previous = "none";
                    }
                }
                changes.putString(key(game, name), binding).apply();
                current.dismiss();
                redraw.run();
                return true;
            });
            dialog.show();
        }).setNegativeButton("Cancel", null).show();
    }

    private static String bindingValue(SharedPreferences prefs, Game game, JSONObject option) {
        String set = effective(prefs, game, option.optString("key"));
        return set.isEmpty() ? contextual(prefs, game, option).optString("default") : set;
    }

    static JSONObject frameRates(JSONObject option, java.util.function.Predicate<String> supported) {
        try {
            JSONObject filtered = new JSONObject(option.toString());
            JSONArray values = option.getJSONArray("values"), labels = option.getJSONArray("labels");
            JSONArray accepted = new JSONArray(), names = new JSONArray();
            for (int i = 0; i < values.length(); i++) {
                if (supported.test(values.getString(i))) {
                    accepted.put(values.getString(i));
                    names.put(labels.getString(i));
                }
            }
            filtered.put("values", accepted);
            filtered.put("labels", names);
            return filtered;
        } catch (org.json.JSONException error) { throw new IllegalStateException(error); }
    }

    private static String key(Game game, String name) {
        return (game == null ? "" : "game." + game.titleId() + ".") + "runtime." + name;
    }

    // Migrate older keys within the active profile before rendering or serializing options.
    static void migrate(SharedPreferences preferences) {
        SharedPreferences.Editor changes = preferences.edit();
        for (java.util.Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            String old = entry.getKey();
            if (!(entry.getValue() instanceof Integer) || old.contains("runtime.")
                    || !(old.equals("sharpen") || old.matches("game\\.[A-Z0-9]+\\.sharpen"))) continue;
            int value = (Integer) entry.getValue();
            String target = old.substring(0, old.length() - "sharpen".length()) + "runtime.sharpen";
            if (!preferences.contains(target)) {
                String[] values = {"", "0", "0.35", "0.75"};
                if (value >= 0 && value < values.length) changes.putString(target, values[value]);
            }
            changes.remove(old);
        }
        changes.apply();
    }

    void controllerSlot(SharedPreferences prefs, Game game, int slot, boolean save) {
        String prefix = "mapping." + slot + ".";
        var edit = prefs.edit();
        for (JSONObject option : definitions) {
            String name = option.optString("key");
            if (!name.startsWith("pad_bind_")) continue;
            if (save) {
                String value = effective(prefs,game,name);
                edit.putString(prefix+name,value.isEmpty() ? option.optString("default") : value);
            } else if (prefs.contains(prefix+name)) {
                edit.putString(key(game,name),prefs.getString(prefix+name,""));
            }
        }
        if (save) edit.putBoolean(prefix+"used",true);
        edit.apply();
    }

    static String effective(SharedPreferences preferences, Game game, String name) {
        if ("frame_rate".equals(name)) return preferences.getString(key(game, name), "");
        return preferences.getString(key(game, name), preferences.getString(key(null, name), ""));
    }

    static String label(SharedPreferences preferences, Game game, JSONObject option) {
        option = contextual(preferences, game, option);
        String value = effective(preferences, game, option.optString("key"));
        if (value.isEmpty()) value = option.optString("default");
        boolean frameRate = "frame_rate".equals(option.optString("key"));
        String label = value;
        JSONArray values = option.optJSONArray("values");
        JSONArray labels = option.optJSONArray("labels");
        if (values != null) {
            for (int i = 0; i < values.length(); i++) if (value.equals(values.optString(i))) label = labels.optString(i);
        }
        if (frameRate && label.equals(value)) {
            JSONArray names = option.optJSONArray("labels");
            return settingValue(names.optString(0), true, false);
        }
        return settingValue(label, isDefault(value, option),
                !frameRate && game != null && !preferences.contains(key(game, option.optString("key"))));
    }

    static String settingValue(String label, boolean defaultValue, boolean inherited) {
        if (inherited) return label + "  ·  Inherited";
        return defaultValue ? label + " (default)" : label;
    }

    private static JSONObject contextual(SharedPreferences preferences, Game game, JSONObject option) {
        String name = option.optString("key");
        if (!java.util.Arrays.asList("pad_bind_l", "pad_bind_r", "pad_bind_l2", "pad_bind_r2").contains(name)
                || !effective(preferences, game, "shoulder_buttons").equals("bumpers")) return option;
        try {
            JSONObject copy = new JSONObject(option.toString());
            String value = switch (name) {
                case "pad_bind_l" -> "left_shoulder";
                case "pad_bind_r" -> "right_shoulder";
                case "pad_bind_l2" -> "left_trigger";
                default -> "right_trigger";
            };
            copy.put("default", value);
            return copy;
        } catch (org.json.JSONException error) { throw new IllegalStateException(error); }
    }

    private static boolean isDefault(String value, JSONObject option) {
        if (option.has("values")) return value.equals(option.optString("default"));
        try { return Double.parseDouble(value) == option.optDouble("default"); }
        catch (NumberFormatException error) { return false; }
    }

    static void edit(Activity activity, SharedPreferences preferences, Game game, JSONObject option, Runnable redraw) {
        option = contextual(preferences, game, option);
        String key = key(game, option.optString("key"));
        JSONArray values = option.optJSONArray("values");
        if (values == null) {
            number(activity, preferences, game, option, redraw);
            return;
        }
        List<String> labels = new ArrayList<>();
        boolean inherits = game != null && !"frame_rate".equals(option.optString("key"));
        if (inherits) labels.add("Use global default");
        JSONArray names = option.optJSONArray("labels");
        for (int i = 0; i < names.length(); i++) labels.add(names.optString(i)
                + (isDefault(values.optString(i), option) ? " (default)" : ""));
        int offset = inherits ? 1 : 0;
        String current = preferences.getString(key, "");
        if (current.isEmpty()) current = option.optString("default");
        int checked = 0;
        for (int i = 0; i < values.length(); i++) if (current.equals(values.optString(i))) checked = i + offset;
        if (inherits && !preferences.contains(key)) checked = 0;
        new AlertDialog.Builder(activity).setTitle(option.optString("label"))
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, index) -> {
                    if (inherits && index == 0) preferences.edit().remove(key).apply();
                    else preferences.edit().putString(key, values.optString(index - offset)).apply();
                    dialog.dismiss();
                    redraw.run();
                }).setNegativeButton("Cancel", null).show();
    }

    private static void number(Activity activity, SharedPreferences preferences, Game game, JSONObject option, Runnable redraw) {
        String key = key(game, option.optString("key"));
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        String value = effective(preferences, game, option.optString("key"));
        input.setText(value.isEmpty() ? option.optString("default") : value);
        input.selectAll();
        double min = option.optDouble("min"), max = option.optDouble("max");
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(option.optString("label"))
                .setMessage("Enter a value from " + min + " to " + max + ". "
                        + option.optString("default") + " (default). Changes apply on the next game start.")
                .setView(input).setNegativeButton("Cancel", null)
                .setNeutralButton(game == null ? "Reset value" : "Use global", (d, which) -> {
                    preferences.edit().remove(key).apply();
                    redraw.run();
                }).setPositiveButton("Save", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                double selected = Double.parseDouble(input.getText().toString().trim());
                if (!Double.isFinite(selected) || selected < min || selected > max) throw new NumberFormatException();
                if (option.optDouble("step") == 1 && selected != Math.rint(selected)) throw new NumberFormatException();
                preferences.edit().putString(key, Double.toString(selected)).apply();
                dialog.dismiss();
                redraw.run();
            } catch (NumberFormatException error) {
                input.setError("Enter a valid value in the displayed range.");
            }
        });
    }

    // Send effective values in the launch intent. The separate game process validates them against its own schema.
    String serialize(SharedPreferences preferences, Game game, java.util.Set<String> frameRates) {
        JSONObject settings = new JSONObject();
        try {
            for (JSONObject option : definitions) {
                String name = option.getString("key");
                String value = effective(preferences, game, name);
                if (value.isEmpty()) value = contextual(preferences, game, option).optString("default");
                if ("frame_rate".equals(name) && !frameRates.contains(value)) value = GameFrameRates.OWN;
                settings.put(name, value);
            }
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
        return settings.toString();
    }
}
