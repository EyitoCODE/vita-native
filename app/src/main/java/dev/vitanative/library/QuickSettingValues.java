package dev.vitanative.library;

import java.util.LinkedHashMap;
import java.util.Map;

/** Whitelist and launch policy for the Android in-game settings panel. */
final class QuickSettingValues {
    record Option(String tab, String key, String label, String fallback, boolean restart,
                  String... choices) {
        boolean alsoRuntime() { return key.startsWith("runtime."); }
        boolean accepts(String value) {
            for (int i = 0; i < choices.length; i += 2)
                if (choices[i].equals(value)) return true;
            return false;
        }
    }

    static final Option[] OPTIONS = {
        new Option("Display", "render_scale", "Render scale", "1", true,
                "1", "1× (native)", "2", "2×", "3", "3×", "4", "4×", "5", "5×", "6", "6×"),
        new Option("Display", "runtime.aspect", "Screen fit", "fit", true,
                "fit", "Fit", "fill", "Fill", "stretch", "Stretch"),
        new Option("Display", "fps_overlay", "On-screen stats", "1", false,
                "1", "Off", "4", "FPS only", "2", "Basic", "3", "Full"),
        new Option("Display", "hud_position", "Overlay corner", "1", true,
                "1", "Top left", "2", "Top right", "3", "Bottom left", "4", "Bottom right"),
        new Option("Display", "hud_size", "Overlay size", "2", true,
                "1", "Small", "2", "Medium", "3", "Large"),
        new Option("Display", "hud_opacity", "Overlay opacity", "2", true,
                "1", "55%", "2", "85%", "3", "100%"),
        new Option("Game", "runtime.game_lang", "Game language", "auto", true,
                "auto", "System", "en_us", "English (US)", "en_gb", "English (UK)",
                "de", "German", "fr", "French", "es", "Spanish", "it", "Italian",
                "nl", "Dutch", "pt", "Portuguese", "pt_br", "Portuguese (Brazil)",
                "pl", "Polish", "fi", "Finnish", "sv", "Swedish", "da", "Danish",
                "no", "Norwegian", "tr", "Turkish", "ru", "Russian", "ja", "Japanese",
                "ko", "Korean", "zh_hans", "Chinese (Simplified)", "zh_hant", "Chinese (Traditional)"),
        new Option("Controls", "runtime.input_mode", "Play with", "auto", true,
                "auto", "Automatic", "touch", "Touch", "pad", "Controller", "kbm", "Keyboard and mouse"),
        new Option("Controls", "runtime.shoulder_buttons", "Vita L/R buttons", "triggers", true,
                "triggers", "Triggers", "bumpers", "Bumpers"),
        new Option("Performance", "runtime.frame_rate", "Game FPS limit", "0", true,
                "0", "Original timing", "30", "30 FPS", "60", "60 FPS", "90", "90 FPS", "120", "120 FPS"),
        new Option("Performance", "lsfg", "Frame generation", "1", true,
                "1", "Off", "3", "ZeroFG", "2", "Lossless Scaling"),
        new Option("Performance", "fg_multiplier", "Frame generation multiplier", "1", true,
                "1", "2×", "2", "3×", "3", "4×"),
    };

    private QuickSettingValues() {}

    static Option option(String key) {
        for (var option : OPTIONS) if (option.key().equals(key)) return option;
        return null;
    }

    static Map<String, String> changes(Map<String, String> saved, Map<String, String> draft) {
        var changes = new LinkedHashMap<String, String>();
        for (var option : OPTIONS) {
            String value = draft.get(option.key());
            if (option.accepts(value) && !value.equals(saved.get(option.key())))
                changes.put(option.key(), value);
        }
        return changes;
    }

    static boolean needsRestart(Map<String, String> changes) {
        for (String key : changes.keySet()) {
            var option = option(key);
            if (option != null && option.restart()) return true;
        }
        return false;
    }
}
