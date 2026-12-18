package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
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
                if ("input_mode".equals(option.optString("key")) && !hasTouchMode(activity)) {
                    definitions.add(frameRates(option, value -> !"touch".equals(value)));
                } else definitions.add(option);
            }
        } catch (Exception error) {
            throw new IllegalStateException("Could not read runtime settings", error);
        }
    }

    private static boolean hasTouchMode(Activity activity) {
        try (InputStream ignored = activity.getAssets().open("nativ/touch-input.txt")) {
            return true;
        } catch (java.io.IOException olderRuntime) {
            return false;
        }
    }

    List<JSONObject> group(String section, String group) {
        List<JSONObject> result = new ArrayList<>();
        for (JSONObject option : definitions) {
            if (section.equals(option.optString("section")) && group.equals(option.optString("group"))) result.add(option);
        }
        return result;
    }

    List<JSONObject> profileComparisonOptions() {
        // Only settings that have meaningful defaults across compatible titles.
        var keys = java.util.Set.of("present_mode", "anisotropy", "volume", "audio_sync_trim_ms",
                "input_mode", "stick_l_dead", "stick_r_dead");
        return definitions.stream().filter(option -> keys.contains(option.optString("key"))).toList();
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
        String profile = new UserProfiles(owner).active().id();
        String[] labels = buttons.stream().map(o -> o.optString("label")).toArray(String[]::new);
        new android.app.AlertDialog.Builder(owner).setTitle("Choose a Vita action").setItems(labels, (d, index) -> {
            var selected = buttons.get(index);
            String name = selected.optString("key");
            var dialog = new android.app.AlertDialog.Builder(owner).setTitle(labels[index])
                    .setMessage("Press a controller button. If it is in use, review the changes before saving. For analog triggers, use the manual list.")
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
                var before = mappingSnapshot(buttons, prefs, game);
                var changes = ControllerMapping.capture(before, name, binding);
                current.dismiss();
                if (changes.isEmpty()) {
                    android.widget.Toast.makeText(owner, "This button is already assigned.", android.widget.Toast.LENGTH_SHORT).show();
                    return true;
                }
                Runnable apply = () -> {
                    if (!profile.equals(new UserProfiles(owner).active().id())
                            || !before.equals(mappingSnapshot(buttons, prefs, game))) {
                        new AlertDialog.Builder(owner).setTitle("Bindings changed")
                                .setMessage("Open Button mapping again. Nothing was changed by this preview.")
                                .setPositiveButton("OK", null).show();
                        return;
                    }
                    var edit = prefs.edit();
                    for (var move : changes) edit.putString(key(game, move.binding().key()), move.after());
                    edit.apply();
                    redraw.run();
                };
                if (changes.size() == 1) apply.run();
                else {
                    var preview = new StringBuilder("Review the affected Vita actions before saving.");
                    for (var move : changes) {
                        preview.append("\n\n").append(move.binding().label()).append(": ")
                                .append(physicalLabel(selected, move.binding().button())).append(" to ")
                                .append(physicalLabel(selected, move.after()));
                    }
                    new AlertDialog.Builder(owner).setTitle("Controller button already in use")
                            .setMessage(preview.toString()).setNegativeButton("Cancel", null)
                            .setPositiveButton("Apply changes", (confirm, which) -> apply.run()).show();
                }
                return true;
            });
            dialog.show();
        }).setNegativeButton("Cancel", null).show();
    }

    private static List<ControllerMapping.Binding> mappingSnapshot(List<JSONObject> buttons, SharedPreferences prefs, Game game) {
        return buttons.stream().map(option -> new ControllerMapping.Binding(
                option.optString("key"), option.optString("label"), bindingValue(prefs, game, option))).toList();
    }

    private static String physicalLabel(JSONObject option, String button) {
        var values = option.optJSONArray("values");
        var names = option.optJSONArray("labels");
        if (values != null && names != null) for (int i = 0; i < values.length(); i++)
            if (button.equals(values.optString(i))) return names.optString(i);
        return "Unknown button";
    }

    String mappingReview(SharedPreferences prefs, Game game) {
        var buttons = group("CONTROLS", "Button mapping");
        var duplicates = ControllerMapping.duplicates(mappingSnapshot(buttons, prefs, game));
        var message = new StringBuilder();
        if (duplicates.isEmpty()) message.append("No controller buttons are shared by multiple Vita actions.");
        else {
            message.append("These buttons are assigned to more than one Vita action. Sharing can be intentional.");
            for (var entry : duplicates.entrySet()) {
                String actions = entry.getValue().stream().map(ControllerMapping.Binding::label)
                        .collect(java.util.stream.Collectors.joining(", "));
                message.append("\n\n").append(physicalLabel(buttons.get(0), entry.getKey())).append(": ").append(actions);
            }
        }
        int entries = 0, touchpads = 0;
        for (int id : android.view.InputDevice.getDeviceIds()) {
            var device = android.view.InputDevice.getDevice(id);
            if (device == null || device.isVirtual()) continue;
            int sources = device.getSources();
            if (!DualSenseSignals.hasSource(sources, android.view.InputDevice.SOURCE_GAMEPAD)
                    && !DualSenseSignals.hasSource(sources, android.view.InputDevice.SOURCE_JOYSTICK)) continue;
            entries++;
            if (DualSenseSignals.hasSource(sources, android.view.InputDevice.SOURCE_TOUCHPAD)) touchpads++;
        }
        return message.append("\n\nAndroid gamepad or joystick entries: ").append(entries)
                .append("\nEntries advertising a touchpad: ").append(touchpads)
                .append("\nThese are device capabilities, not observed touch contacts or player assignments. ")
                .append("A touchpad can appear on a separate Android device entry. No mappings changed.")
                .toString();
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
                edit.putString(prefix + name, bindingValue(prefs, game, option));
            } else if (prefs.contains(prefix+name)) {
                edit.putString(key(game,name),prefs.getString(prefix+name,""));
            }
        }
        if (save) edit.putBoolean(prefix+"used",true);
        edit.apply();
    }

    static String effective(SharedPreferences preferences, Game game, String name) {
        if ("frame_rate".equals(name)) return preferences.getString(key(game, name), "");
        String value = preferences.getString(key(game, name), preferences.getString(key(null, name), ""));
        return "camera".equals(name) ? SettingsValues.androidCameraSource(value) : value;
    }

    record Readout(String value, SettingsValues.Source source) {}

    static Readout readout(SharedPreferences preferences, Game game, JSONObject option) {
        option = contextual(preferences, game, option);
        String name = option.optString("key");
        boolean frameRate = "frame_rate".equals(name);
        String value = effective(preferences, game, name);
        if (value.isEmpty()) value = option.optString("default");
        boolean override = game != null && preferences.contains(key(game, name));
        boolean profileValue = preferences.contains(key(null, name));
        var source = SettingsValues.source(game != null, frameRate, 1,
                override ? 1 : 0, profileValue ? 1 : 0);
        JSONArray values = option.optJSONArray("values");
        if (values == null) return new Readout(SettingsValues.label(name, value), source);
        JSONArray labels = option.optJSONArray("labels");
        for (int i = 0; i < values.length(); i++) if (value.equals(values.optString(i))) {
            return new Readout(labels.optString(i), source);
        }
        if (frameRate) return new Readout(labels.optString(0), SettingsValues.Source.GAME_DEFAULT);
        return new Readout(value, source);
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

    void edit(Activity activity, SharedPreferences preferences, Game game, JSONObject option, Runnable redraw) {
        option = contextual(preferences, game, option);
        String key = key(game, option.optString("key"));
        JSONArray values = option.optJSONArray("values");
        if (values == null) {
            var slider = SettingsValues.AudioSlider.forKey(option.optString("key"));
            if (slider != null) audioSlider(activity, preferences, game, option, slider, redraw);
            else number(activity, preferences, game, option, redraw);
            return;
        }
        List<String> labels = new ArrayList<>();
        boolean inherits = game != null && !"frame_rate".equals(option.optString("key"));
        if (inherits) labels.add(activity.getString(R.string.setting_use_profile));
        JSONArray names = option.optJSONArray("labels");
        String name = option.optString("key");
        var snapshot = name.startsWith("pad_bind_") ? mappingSnapshot(group("CONTROLS", "Button mapping"), preferences, game)
                : List.<ControllerMapping.Binding>of();
        for (int i = 0; i < names.length(); i++) {
            String value = values.optString(i);
            var assigned = ControllerMapping.owners(snapshot, name, value);
            String detail = assigned.isEmpty() ? "" : " (also used by " + assigned.stream()
                    .map(ControllerMapping.Binding::label).collect(java.util.stream.Collectors.joining(", ")) + ")";
            labels.add(names.optString(i) + (isDefault(value, option) ? " (default)" : "") + detail);
        }
        int offset = inherits ? 1 : 0;
        String current = preferences.getString(key, "");
        if ("camera".equals(option.optString("key"))) current = SettingsValues.androidCameraSource(current);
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

    private static void audioSlider(Activity activity, SharedPreferences preferences, Game game,
            JSONObject option, SettingsValues.AudioSlider scale, Runnable redraw) {
        String key = key(game, scale.key);
        String current = effective(preferences, game, scale.key);
        if (current.isEmpty()) current = option.optString("default");
        int start = scale.position(current);
        String title = option.optString("label");
        boolean controller = !activity.getWindow().getDecorView().isInTouchMode();
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        var content = new android.widget.LinearLayout(activity);
        content.setOrientation(android.widget.LinearLayout.VERTICAL);
        content.setPaddingRelative(padding, padding / 2, padding, padding / 2);
        var value = new android.widget.TextView(activity);
        value.setTextSize(18);
        value.setText(SettingsValues.label(scale.key, current));
        content.addView(value);
        var slider = new android.widget.SeekBar(activity);
        slider.setContentDescription(title);
        slider.setStateDescription(value.getText());
        slider.setMax(scale.max - scale.min);
        slider.setKeyProgressIncrement(1);
        slider.setProgress(start);
        slider.setFocusable(true);
        content.addView(slider, new android.widget.LinearLayout.LayoutParams(-1, -2));
        slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                String shown = SettingsValues.label(scale.key, scale.valueAt(progress));
                value.setText(shown);
                bar.setStateDescription(shown);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });
        if (scale == SettingsValues.AudioSlider.SYNC) {
            var help = new android.widget.TextView(activity);
            help.setText("Positive values add audio delay. Negative values reduce the existing delay.");
            content.addView(help);
        }
        new AlertDialog.Builder(activity).setTitle(title).setView(content)
                .setNegativeButton("Cancel", null)
                .setNeutralButton(activity.getString(game == null ? R.string.setting_use_app : R.string.setting_use_profile), (dialog, index) -> {
                    preferences.edit().remove(key).apply();
                    redraw.run();
                })
                .setPositiveButton("Save", (dialog, index) -> {
                    // Opening and saving without moving must not round an old value or create a new override.
                    if (slider.getProgress() != start)
                        preferences.edit().putString(key, scale.valueAt(slider.getProgress())).apply();
                    redraw.run();
                }).show();
        if (controller) slider.requestFocus();
    }

    private static void number(Activity activity, SharedPreferences preferences, Game game, JSONObject option, Runnable redraw) {
        String name = option.optString("key");
        String key = key(game, name);
        String selected = preferences.getString(key, "");
        String fallback = option.optString("default");
        var choices = SettingsValues.numeric(name, option.optString("min"), option.optString("max"),
                option.optString("step"), fallback, selected);
        List<String> labels = new ArrayList<>();
        labels.add(activity.getString(game == null ? R.string.setting_use_app : R.string.setting_use_profile));
        int checked = 0;
        for (var choice : choices) {
            labels.add(choice.label() + (choice.saved() ? " (saved value)"
                    : isDefault(choice.value(), option) ? " (default)" : ""));
            if (SettingsValues.sameNumber(choice.value(), selected)) checked = labels.size() - 1;
        }
        new AlertDialog.Builder(activity).setTitle(option.optString("label"))
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, index) -> {
                    var edit = preferences.edit();
                    if (index == 0) edit.remove(key);
                    else edit.putString(key, choices.get(index - 1).value());
                    edit.apply();
                    dialog.dismiss();
                    redraw.run();
                }).setNegativeButton("Cancel", null).show();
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
