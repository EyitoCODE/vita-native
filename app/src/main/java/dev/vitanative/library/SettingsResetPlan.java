package dev.vitanative.library;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** An in-memory snapshot of exactly the selected preferences, not an app-data reset. */
record SettingsResetPlan(Map<String, Object> values, List<String> labels) {
    enum Scope { PROFILE, GAME, ALL_GAMES }

    static SettingsResetPlan capture(Map<String, ?> current, Scope scope, String title,
                                     boolean all, Collection<String> section) {
        var selected = new java.util.HashMap<String, Object>();
        var labels = new TreeSet<String>();
        for (var entry : current.entrySet()) {
            String name = entry.getKey();
            if (name.startsWith("game.")) {
                if (scope == Scope.PROFILE) continue;
                int separator = name.indexOf('.', 5);
                if (separator <= 5 || separator == name.length() - 1) continue;
                if (scope == Scope.GAME && !name.substring(5, separator).equals(title)) continue;
                name = name.substring(separator + 1);
            } else if (scope != Scope.PROFILE) continue;
            if (all || section.contains(name)) {
                Object value = entry.getValue();
                selected.put(entry.getKey(), value instanceof Set<?> set ? Set.copyOf(set) : value);
                labels.add(label(name));
            }
        }
        return new SettingsResetPlan(Map.copyOf(selected), List.copyOf(labels));
    }

    boolean canUndo(Map<String, ?> current) {
        return values.keySet().stream().noneMatch(current::containsKey);
    }

    private static String label(String name) {
        return switch (name) {
            case "driver_uri" -> "GPU driver";
            case "fps_overlay" -> "FPS overlay";
            case "lsfg" -> "Frame generation engine";
            case "ratio_w", "ratio_h" -> "Aspect ratio";
            case "output_w", "output_h" -> "Output resolution";
            default -> {
                String words = name.replaceFirst("^runtime[.]", "").replace('_', ' ').replace('.', ' ');
                yield words.isEmpty() ? "Setting" : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
            }
        };
    }
}
