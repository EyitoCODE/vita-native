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
    private final boolean enhancedTextures,enhancedAudio;
    private final android.content.Context context;

    RuntimeSettings(android.content.Context activity) {
        context=activity.getApplicationContext();
        enhancedTextures = TextureFiltering.available(activity);
        enhancedAudio=AudioSettings.available(activity);
        try (InputStream input = activity.getAssets().open("runtime-options.json")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
            JSONObject schema = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            JSONArray options = schema.getJSONArray("options");
            JSONObject shared = schema.getJSONObject("choices");
            for (int i = 0; i < options.length(); i++) {
                JSONObject option = options.getJSONObject(i);
                if (!PostProcessingPolicy.approvedOption(option)) continue;
                if (option.has("choices")) {
                    JSONObject choices = shared.getJSONObject(option.getString("choices"));
                    option.put("values", choices.getJSONArray("values"));
                    option.put("labels", choices.getJSONArray("labels"));
                }
                if ("texture_lod_bias".equals(option.optString("key")) && !enhancedTextures) continue;
                if ("anisotropy".equals(option.optString("key")) && !enhancedTextures)
                    option = TextureFiltering.legacyDefinition(option);
                if ("input_mode".equals(option.optString("key")) && !hasTouchMode(activity)) {
                    definitions.add(frameRates(option, value -> !"touch".equals(value)));
                } else definitions.add(option);
            }
            AudioSettings.extend(activity,definitions);
        } catch (Exception error) {
            throw new IllegalStateException("Could not read runtime settings", error);
        }
    }

    private static boolean hasTouchMode(android.content.Context activity) {
        try (InputStream ignored = activity.getAssets().open("nativ/touch-input.txt")) {
            return true;
        } catch (java.io.IOException olderRuntime) {
            return false;
        }
    }

    List<JSONObject> definitions(){
        return definitions.stream().map(option->{
            if(!"audio_output_device".equals(option.optString("key")))return option;
            try{return AudioSettings.outputDefinition(context);}
            catch(org.json.JSONException unavailable){return option;}
        }).collect(StreamLists.immutable());
    }

    List<JSONObject> group(String section, String group) {
        List<JSONObject> result = new ArrayList<>();
        for (JSONObject option : definitions()) {
            if (section.equals(option.optString("section")) && group.equals(option.optString("group"))) result.add(option);
        }
        return result;
    }

    List<JSONObject> profileComparisonOptions() {
        // Only settings that have meaningful defaults across compatible titles.
        var keys = java.util.Set.of("present_mode", "frames_in_flight", "anisotropy", "texture_lod_bias", "volume", "audio_sync_trim_ms",
                "input_mode", "stick_l_dead", "stick_r_dead");
        return definitions.stream().filter(option -> keys.contains(option.optString("key"))).collect(java.util.stream.Collectors.toList());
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
        new ReviewSheet.Builder(owner).setTitle("Choose a Vita action").setAdapter(ControlPresentationUi.choices(owner,labels,false), (d, index) -> {
            var selected = buttons.get(index);
            String name = selected.optString("key");
            var dialog = new ReviewSheet.Builder(owner).setTitle(labels[index])
                    .setView(ControlPresentationUi.notice(owner,"Physical input to Vita action","Press a controller button. If it is in use, review the changes before saving. For analog triggers, use the manual list."))
                    .setNegativeButton("Cancel", null).create();
            int[] pressed={-1,-1};long[] down={0};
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
                if(event.getAction()==android.view.KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                    pressed[0]=event.getDeviceId();pressed[1]=code;down[0]=event.getDownTime();return true;
                }
                if(event.getAction()!=android.view.KeyEvent.ACTION_UP||event.isCanceled()||pressed[0]!=event.getDeviceId()
                        ||pressed[1]!=code||down[0]!=event.getDownTime())return true;
                var before = mappingSnapshot(buttons, prefs, game);
                current.dismiss();
                reviewBinding(owner, prefs, game, profile, buttons, before, name, binding, false, redraw);
                return true;
            });
            dialog.show();
        }).setNegativeButton("Cancel", null).show();
    }

    private static String inheritedBinding(SharedPreferences prefs, Game game, JSONObject definition) {
        String value = effective(prefs, null, definition.optString("key"));
        return value.isEmpty() ? contextual(prefs, game, definition).optString("default") : value;
    }

    private static void reviewBinding(Activity owner, SharedPreferences prefs, Game game, String profile,
                                      List<JSONObject> buttons, List<ControllerMapping.Binding> before,
                                      String name, String binding, boolean inherit, Runnable redraw) {
        var changes = ControllerMapping.capture(before, name, binding);
        var target = before.stream().filter(b -> b.key().equals(name)).findFirst().orElseThrow();
        java.util.function.Consumer<List<ControllerMapping.Move>> apply = chosen -> {
            var option = buttons.stream().filter(o -> name.equals(o.optString("key"))).findFirst().orElseThrow();
            if (!profile.equals(new UserProfiles(owner).active().id())
                    || !before.equals(mappingSnapshot(buttons, prefs, game))
                    || inherit && !binding.equals(inheritedBinding(prefs, game, option))) {
                new ReviewSheet.Builder(owner).setTitle("Bindings changed")
                        .setMessage("Open Button mapping again. Nothing was changed by this preview.")
                        .setPositiveButton("OK", null).show();
                return;
            }
            var edit = prefs.edit();
            for (var move : chosen) {
                String key = key(game, move.binding().key());
                if (inherit && move.binding().key().equals(name)) edit.remove(key);
                else edit.putString(key, move.after());
            }
            edit.apply();
            redraw.run();
        };
        var single = List.of(new ControllerMapping.Move(target, binding));
        var conflicts = ControllerMapping.owners(before, name, binding);
        if (conflicts.isEmpty() || changes.isEmpty()) {
            apply.accept(single);
            return;
        }
        var replace = new ArrayList<ControllerMapping.Move>();
        for (var other : conflicts) replace.add(new ControllerMapping.Move(other, "none"));
        replace.addAll(single);
        String labels = conflicts.stream().map(ControllerMapping.Binding::label)
                .collect(java.util.stream.Collectors.joining(", "));
        new ReviewSheet.Builder(owner).setTitle("Already used by " + labels)
                .setAdapter(ControlPresentationUi.choices(owner,new String[]{"Replace existing binding(s)", "Keep both assignments",
                        conflicts.size() == 1 ? "Swap assignments" : "Swap with first and clear other conflicts", "Cancel"},false),
                        (confirmation, option) -> {
                            switch (option) {
                                case 0 -> apply.accept(replace);
                                case 1 -> apply.accept(single);
                                case 2 -> apply.accept(changes);
                                default -> {}
                            }
                        }).setNegativeButton("Cancel", null).show();
    }

    private static List<ControllerMapping.Binding> mappingSnapshot(List<JSONObject> buttons, SharedPreferences prefs, Game game) {
        return buttons.stream().map(option -> new ControllerMapping.Binding(
                option.optString("key"), option.optString("label"), bindingValue(prefs, game, option))).collect(java.util.stream.Collectors.toList());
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

    record Preset(List<ControllerMapping.Binding> current, List<ControllerMapping.Binding> proposed,
                  boolean used, boolean valid) {
        String review() {
            StringBuilder summary = new StringBuilder();
            for (var pair : ControllerMapping.duplicates(proposed).entrySet()) {
                summary.append("\n").append(pair.getKey().replace('_', ' ')).append(" → ")
                        .append(pair.getValue().stream().map(ControllerMapping.Binding::label)
                                .collect(java.util.stream.Collectors.joining(", ")));
            }
            return summary.length() == 0 ? "" : "\n\nThese actions will share a button." + summary;
        }
    }

    Preset controllerPreset(SharedPreferences prefs, Game game, int slot) {
        String prefix = "mapping." + slot + ".";
        var buttons = definitions.stream().filter(o -> o.optString("key").startsWith("pad_bind_"))
                .collect(java.util.stream.Collectors.toList());
        var current = mappingSnapshot(buttons, prefs, game);
        var proposed = new ArrayList<ControllerMapping.Binding>();
        var settings = prefs.getAll();
        boolean valid = !buttons.isEmpty();
        for (int i = 0; i < buttons.size(); i++) {
            var now = current.get(i);
            var saved = settings.get(prefix + now.key());
            var value = saved instanceof String s ? s : now.button();
            if (saved != null && (!(saved instanceof String) || !supportsBinding(buttons.get(i), value))) valid = false;
            proposed.add(new ControllerMapping.Binding(now.key(), now.label(), value));
        }
        return new Preset(List.copyOf(current), List.copyOf(proposed), prefs.getBoolean(prefix + "used", false), valid);
    }

    private static boolean supportsBinding(JSONObject definition, String value) {
        var values = definition.optJSONArray("values");
        if (values != null) for (int i = 0; i < values.length(); i++)
            if (value.equals(values.optString(i))) return true;
        return false;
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
        if ("audio_output_device".equals(name)) return new Readout("System default (saved output unavailable)", source);
        if ("anisotropy".equals(name)) return new Readout(labels.optString(0) + " (saved override unavailable)", source);
        if ("present_mode".equals(name) && "adaptive".equals(value))
            return new Readout("FIFO (saved adaptive override unavailable)", source);
        return new Readout(value, source);
    }

    private static JSONObject contextual(SharedPreferences preferences, Game game, JSONObject option) {
        String name = option.optString("key");
        if (!java.util.Arrays.asList("pad_bind_l", "pad_bind_r", "pad_bind_l2", "pad_bind_r2").contains(name)
                || !effective(preferences, game, "shoulder_buttons").equals("triggers")) return option;
        try {
            JSONObject copy = new JSONObject(option.toString());
            String value = switch (name) {
                case "pad_bind_l" -> "left_trigger";
                case "pad_bind_r" -> "right_trigger";
                case "pad_bind_l2" -> "left_shoulder";
                default -> "right_shoulder";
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
        var buttons = name.startsWith("pad_bind_") ? group("CONTROLS", "Button mapping") : List.<JSONObject>of();
        var snapshot = mappingSnapshot(buttons, preferences, game);
        String profile = buttons.isEmpty() ? null : new UserProfiles(activity).active().id();
        String inherited = buttons.isEmpty() ? null : inheritedBinding(preferences, game,
                buttons.stream().filter(o -> name.equals(o.optString("key"))).findFirst().orElseThrow());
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
        new ReviewSheet.Builder(activity).setTitle(option.optString("label"))
                .setSingleChoiceItems(ControlPresentationUi.choices(activity, labels.toArray(new String[0]), true), checked, (dialog, index) -> {
                    if (!buttons.isEmpty()) {
                        boolean inherit = inherits && index == 0;
                        dialog.dismiss();
                        reviewBinding(activity, preferences, game, profile, buttons, snapshot, name,
                                inherit ? inherited : values.optString(index - offset), inherit, redraw);
                        return;
                    }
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
        var content = ControlPresentationUi.body(activity);
        var card = ControlPresentationUi.card(content, game == null ? "Profile default" : game.name());
        var value = ControlPresentationUi.label(activity, card, SettingsValues.label(scale.key, current), 23, BrandColors.TEXT, false);
        var slider = new android.widget.SeekBar(activity);
        slider.setContentDescription(title);
        slider.setStateDescription(value.getText());
        slider.setMax(scale.max - scale.min);
        slider.setKeyProgressIncrement(1);
        slider.setProgress(start);
        slider.setFocusable(true);
        slider.setMinimumHeight(ControlPresentationUi.dp(activity, LauncherVisualStyle.TOUCH_MIN_DP));
        if (activity instanceof LibraryActivity shell) {
            var accent = android.content.res.ColorStateList.valueOf(shell.launcherColor(BrandColors.HIGHLIGHT));
            slider.setProgressTintList(accent);
            slider.setThumbTintList(accent);
        }
        card.addView(slider, new android.widget.LinearLayout.LayoutParams(-1, -2));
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
            ControlPresentationUi.label(activity, card, "Positive values add audio delay. Negative values reduce the existing delay.", 15, BrandColors.SUBTLE, false);
        }
        new ReviewSheet.Builder(activity).setTitle(title).setView(AddGameReviewUi.scroll(activity, content))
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
        new ReviewSheet.Builder(activity).setTitle(option.optString("label"))
                .setSingleChoiceItems(ControlPresentationUi.choices(activity, labels.toArray(new String[0]), true), checked, (dialog, index) -> {
                    var edit = preferences.edit();
                    if (index == 0) edit.remove(key);
                    else edit.putString(key, choices.get(index - 1).value());
                    edit.apply();
                    dialog.dismiss();
                    redraw.run();
                }).setNegativeButton("Cancel", null).show();
    }

    // Send effective values in the launch intent. The separate game process validates them against its own schema.
    String serialize(SharedPreferences preferences, Game game, java.util.Set<String> frameRates, boolean hosted) {
        JSONObject settings = new JSONObject();
        try {
            for (JSONObject option : definitions) {
                String name = option.getString("key");
                if (!hosted && AudioSettings.extended(name)) continue;
                String value = effective(preferences, AudioSettings.profileOnly(name)?null:game, name);
                if (value.isEmpty()) value = contextual(preferences, game, option).optString("default");
                if ((!hosted||!enhancedAudio) && "audio_buffers".equals(name) && "0".equals(value)) value="1";
                if ("frame_rate".equals(name) && !frameRates.contains(value)) value = GameFrameRates.OWN;
                if (!hosted && ("frames_in_flight".equals(name) || "perf_log".equals(name))) continue;
                if (!hosted && "present_mode".equals(name) && java.util.Set.of("auto", "adaptive").contains(value))
                    value = "vsync";
                if (!hosted && "aspect_ratio".equals(name) && java.util.Set.of("16:9", "4:3").contains(value))
                    value = "native"; // older standalone schemas did not advertise these presets
                if ("anisotropy".equals(name)) value = TextureFiltering.normalize(value, hosted && enhancedTextures);
                if ("texture_lod_bias".equals(name)) {
                    if (!hosted || !enhancedTextures) continue;
                    value = TextureFiltering.lodValue(value);
                }
                settings.put(name, value);
            }
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
        return settings.toString();
    }
}
