package dev.vitanative.library;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** An in-memory snapshot of exactly the selected preferences, not an app-data reset. */
record SettingsResetPlan(Map<String, Object> values, List<String> labels) {
    enum Scope { PROFILE, GAME, ALL_GAMES, PROFILE_AND_GAMES }

    static SettingsResetPlan capture(Map<String, ?> current, Scope scope, String title,
                                     boolean all, Collection<String> section) {
        var selected = new java.util.HashMap<String, Object>();
        var labels = new TreeSet<String>();
        for (var entry : current.entrySet()) {
            String name = entry.getKey();
            // Retain user-created collections and ordering when resetting
            // display settings. Profile deletion still removes the preference file.
            if (LibraryFavourites.IDS.equals(name) || LibraryManualOrder.KEY.equals(name)
                    || LibraryDetailsOptions.isScreenshotKey(name)
                    || name.startsWith("graphics_preset_v1.")) continue;
            if (name.startsWith("game.")) {
                if (scope == Scope.PROFILE) continue;
                int separator = name.indexOf('.', 5);
                if (separator <= 5 || separator == name.length() - 1) continue;
                String gameId = name.substring(5, separator);
                if (!gameId.matches("PCS[A-I][0-9]{5}")) continue;
                if (scope == Scope.GAME && !gameId.equals(title)) continue;
                name = name.substring(separator + 1);
            } else if (scope != Scope.PROFILE && scope != Scope.PROFILE_AND_GAMES) continue;
            // Even a full reset takes the explicit caller's allowlist. Never
            // implicitly erase keys added by a different feature/version.
            if (section.contains(name)) {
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

    static List<String> related(String name) {
        return switch (name) {
            case "ratio_w", "ratio_h" -> List.of("ratio_w", "ratio_h");
            case "output_w", "output_h" -> List.of("output_w", "output_h");
            case "render_w", "render_h" -> List.of("render_w", "render_h");
            case "dynamic_min", "dynamic_max" -> List.of("dynamic_min", "dynamic_max");
            case "dynamic_scale", "dynamic_custom_fps" -> List.of("dynamic_scale", "dynamic_custom_fps");
            default -> List.of(name);
        };
    }

    static String label(String name) {
        return switch (name) {
            case "driver_uri" -> "GPU driver";
            case "fps_overlay" -> "FPS overlay";
            case "lsfg" -> "Frame generation engine";
            case "ratio_w", "ratio_h" -> "Aspect ratio";
            case "output_w", "output_h" -> "Output resolution";
            case "render_w", "render_h" -> "Exact render target";
            case "dynamic_min", "dynamic_max" -> "Dynamic resolution bounds";
            case "dynamic_scale", "dynamic_custom_fps" -> "Dynamic resolution target";
            default -> {
                String words = name.replaceFirst("^runtime[.]", "").replace('_', ' ').replace('.', ' ');
                yield words.isEmpty() ? "Setting" : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
            }
        };
    }
}
