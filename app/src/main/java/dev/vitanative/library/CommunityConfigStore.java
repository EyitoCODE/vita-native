package dev.vitanative.library;

import android.content.SharedPreferences;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Profile-local config library. Only explicit apply and undo may write game preferences. */
final class CommunityConfigStore {
    private static final int MAX_CONFIGS = 32;

    record Entry(String key, CommunityConfig config) {}
    record Change(CommunityConfig.Option option, int before, int after) {}
    record Undo(String title, String version, String id, Map<String, Integer> previous,
                Map<String, Integer> applied) {}

    private final SharedPreferences prefs;
    private final String title, version, items, undo, game;

    CommunityConfigStore(SharedPreferences prefs, String title, String version) {
        if (!CommunityConfig.validEdition(title, version)) throw new IllegalArgumentException("Invalid game edition.");
        this.prefs = prefs;
        this.title = title;
        this.version = version;
        String prefix = "community_config." + title + ".";
        items = prefix + "item." + version + ".";
        undo = prefix + "undo.";
        game = "game." + title + ".";
    }

    CommunityConfig capture(String name) {
        Map<String, ?> current = prefs.getAll();
        var settings = new LinkedHashMap<String, Integer>();
        for (var option : CommunityConfig.Option.values()) {
            int value = effective(current, option);
            if (option.accepts(value)) settings.put(option.key, value);
        }
        return new CommunityConfig(title, version, name.trim(), settings);
    }

    List<Entry> list() {
        var result = new ArrayList<Entry>();
        for (var item : prefs.getAll().entrySet()) {
            if (!item.getKey().startsWith(items) || !(item.getValue() instanceof String json)
                    || json.length() > CommunityConfig.MAX_BYTES) continue;
            try {
                var input = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
                result.add(new Entry(item.getKey(), CommunityConfig.read(input, title, version)));
            } catch (IOException malformed) {
                // A damaged local entry is excluded from the library.
            }
        }
        result.sort(Comparator.comparing((Entry item) -> item.config().name(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Entry::key));
        return List.copyOf(result);
    }

    Entry save(CommunityConfig config) throws IOException {
        requireEdition(config);
        if (prefs.getAll().keySet().stream().filter(key -> key.startsWith(items)).count() >= MAX_CONFIGS)
            throw new IOException("This edition has 32 saved configs. Remove one before saving another.");
        if (list().stream().anyMatch(item -> item.config().name().equalsIgnoreCase(config.name())))
            throw new IOException("A config with this name already exists for this edition.");
        String key = items + UUID.randomUUID();
        prefs.edit().putString(key, config.encode()).apply();
        return new Entry(key, config);
    }

    void remove(Entry entry) throws IOException {
        requireEdition(entry.config());
        if (!entry.key().startsWith(items) || !entry.config().encode().equals(prefs.getAll().get(entry.key())))
            throw new IOException("This saved config is no longer available.");
        prefs.edit().remove(entry.key()).apply();
    }

    List<Change> preview(CommunityConfig config) throws IOException {
        requireEdition(config);
        return changes(prefs.getAll(), config);
    }

    void apply(CommunityConfig config, List<Change> reviewed) throws IOException {
        requireEdition(config);
        Map<String, ?> current = prefs.getAll();
        if (!changes(current, config).equals(reviewed))
            throw new IOException("Settings changed. Open the config again to review the differences.");
        if (reviewed.isEmpty()) return;
        var edit = clearUndo(prefs.edit()).putString(undo + "version", version)
                .putString(undo + "id", UUID.randomUUID().toString());
        for (Change change : reviewed) {
            String key = change.option().key;
            if (current.get(game + key) instanceof Integer previous) edit.putInt(undo + "previous." + key, previous);
            edit.putInt(undo + "applied." + key, change.after());
            edit.putInt(game + key, change.after());
        }
        edit.apply();
    }

    boolean hasUndo() {
        return previewUndo() != null;
    }

    Undo previewUndo() {
        Map<String, ?> current = prefs.getAll();
        if (!version.equals(current.get(undo + "version"))) return null;
        var previous = new LinkedHashMap<String, Integer>();
        var applied = new LinkedHashMap<String, Integer>();
        for (var option : CommunityConfig.Option.values()) {
            String key = option.key;
            Object value = current.get(undo + "applied." + key);
            if (value == null) continue;
            if (!(value instanceof Integer appliedValue) || !value.equals(current.get(game + key))) return null;
            applied.put(key, appliedValue);
            if (current.get(undo + "previous." + key) instanceof Integer oldValue) previous.put(key, oldValue);
        }
        if (applied.isEmpty()) return null;
        Object id = current.get(undo + "id");
        return new Undo(title, version, id instanceof String token ? token : null, Map.copyOf(previous),
                Map.copyOf(applied));
    }

    void undo(Undo reviewed) throws IOException {
        if (reviewed == null || !reviewed.equals(previewUndo()))
            throw new IOException("The previous config can no longer be undone. Your latest choices were kept.");
        var edit = prefs.edit();
        for (String key : reviewed.applied().keySet()) {
            Integer previous = reviewed.previous().get(key);
            if (previous != null) edit.putInt(game + key, previous);
            else edit.remove(game + key);
        }
        clearUndo(edit).apply();
    }

    private SharedPreferences.Editor clearUndo(SharedPreferences.Editor edit) {
        for (var option : CommunityConfig.Option.values()) {
            edit.remove(undo + "previous." + option.key);
            edit.remove(undo + "applied." + option.key);
        }
        return edit.remove(undo + "version").remove(undo + "id");
    }

    private List<Change> changes(Map<String, ?> current, CommunityConfig config) {
        var result = new ArrayList<Change>();
        for (var option : CommunityConfig.Option.values()) {
            Integer after = config.settings().get(option.key);
            int before = effective(current, option);
            if (after != null && after != before) result.add(new Change(option, before, after));
        }
        return List.copyOf(result);
    }

    private int effective(Map<String, ?> current, CommunityConfig.Option option) {
        int selected = value(current, game + option.key, value(current, option.key, 0));
        return selected == 0 ? GamePreferences.defaultValue(option.key) : selected;
    }

    private static int value(Map<String, ?> values, String key, int fallback) {
        return values.get(key) instanceof Integer value ? value : fallback;
    }

    private void requireEdition(CommunityConfig config) throws IOException {
        if (!config.matches(title, version)) throw new IOException("This config belongs to a different title or game version.");
    }
}
