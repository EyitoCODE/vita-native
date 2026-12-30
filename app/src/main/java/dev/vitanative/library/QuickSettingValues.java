package dev.vitanative.library;

import java.util.LinkedHashMap;
import java.util.Map;

/** Whitelist and launch policy for the Android in-game settings panel. */
final class QuickSettingValues {
    record Option(String tab, String key, String label, String fallback, boolean restart,
                  String... choices) {
        boolean alsoRuntime() { return key.startsWith("runtime."); }
        boolean stringPreference(){return alsoRuntime()||OrientationPolicy.GAMEPLAY.equals(key)||"driver_uri".equals(key);}
        boolean rebuild(){return java.util.Set.of("guest_lto","guest_profile","shader_build").contains(key);}
        boolean hudOnly(){return key.equals("fps_overlay")||key.startsWith("hud_");}
        boolean accepts(String value) {
            if (value == null) return false;
            if (isCap(key)) {
                if (!value.matches("0|[1-9][0-9]{0,2}")) return false;
                return FrameLimitPolicy.validCap(Integer.parseInt(value));
            }
            if (RenderResolution.TARGET_OPTION.equals(key)) return RenderResolution.parseTrialTarget(value) != null;
            if ("output_resolution".equals(key)) return validOutput(value);
            if ("screen_ratio".equals(key)) {
                if ("0x0".equals(value))return true;
                if(!value.matches("[1-9][0-9]{0,3}x[1-9][0-9]{0,3}"))return false;
                String[] dims=value.split("x");
                return ScreenFit.validRatio(Integer.parseInt(dims[0]),Integer.parseInt(dims[1]));
            }
            if ("cpu_mask".equals(key)) {
                if (!value.matches("0|[1-9][0-9]{0,9}"))return false;
                try{return Integer.parseInt(value)>=0;}catch(NumberFormatException invalid){return false;}
            }
            if ("hud_mask".equals(key)) {
                if (!value.matches("[1-9][0-9]{0,7}")) return false;
                int n=Integer.parseInt(value);
                return (n&HudMetrics.VERSION)!=0&&HudMetrics.validStored(n);
            }
            for (int i = 0; i < choices.length; i += 2)
                if (choices[i].equals(value)) return true;
            return false;
        }
    }

    static final Option[] OPTIONS = {
        new Option("Display", "render_scale", "Internal render scale", "1", true,
                RenderResolution.quickChoices()),
        new Option("Display", "output_resolution", "Output resolution", "0x0", true,
                "0x0", "Window size", "960x544", "960 × 544", "1280x720", "1280 × 720",
                "1920x1080", "1920 × 1080", "2560x1440", "2560 × 1440", "3840x2160", "3840 × 2160"),
        new Option("Display", "runtime.aspect", "Screen fit", "fit", true,
                "fit", "Fit", "fill", "Fill", "stretch", "Stretch"),
        new Option("Display", "fps_overlay", "On-screen stats", "1", false,
                "1", "Off", "4", "FPS only", "2", "Basic", "3", "Full"),
        new Option("Display", "hud_mask", "Full overlay metrics", Integer.toString(HudMetrics.MAX_STORED), false),
        new Option("Display", "hud_position", "Overlay corner", "1", true,
                "1", "Top left", "2", "Top right", "3", "Bottom left", "4", "Bottom right"),
        new Option("Display", "hud_size", "Overlay size", "2", true,
                "1", "Small", "2", "Medium", "3", "Large"),
        new Option("Display", "hud_opacity", "Overlay opacity", "2", true,
                "1", "55%", "2", "85%", "3", "100%"),
        new Option("Display", "hud_color", "Overlay colour", "1", true,
                "1", "Vita blue", "2", "Monochrome", "3", "Amber", "4", "Green", "5", "Violet"),
        new Option("Game", "runtime.game_lang", "Game language", "auto", true,
                "auto", "System", "en_us", "English (US)", "en_gb", "English (UK)",
                "de", "German", "fr", "French", "es", "Spanish", "it", "Italian",
                "nl", "Dutch", "pt", "Portuguese", "pt_br", "Portuguese (Brazil)",
                "pl", "Polish", "fi", "Finnish", "sv", "Swedish", "da", "Danish",
                "no", "Norwegian", "tr", "Turkish", "ru", "Russian", "ja", "Japanese",
                "ko", "Korean", "zh_hans", "Chinese (Simplified)", "zh_hant", "Chinese (Traditional)"),
        new Option("Controls", "runtime.input_mode", "Play with", "auto", true,
                "auto", "Automatic", "touch", "Touch", "pad", "Controller", "kbm", "Keyboard and mouse"),
        new Option("Controls", "runtime.shoulder_buttons", "Vita L/R buttons", "bumpers", true,
                "bumpers", "L1/R1 (bumpers)", "triggers", "L2/R2 (triggers)"),
        new Option("Performance", "runtime.frame_rate", "Game timing mode", "0", true,
                "0", "Original timing", "30", "30 FPS", "60", "60 FPS", "90", "90 FPS", "120", "120 FPS"),
        new Option("Performance", "frame_cap_fps", "Guest FPS limit", "0", true,
                "0", "Game default", "15", "15 FPS", "20", "20 FPS", "30", "30 FPS", "40", "40 FPS",
                "45", "45 FPS", "60", "60 FPS", "90", "90 FPS", "120", "120 FPS",
                "144", "144 FPS", "165", "165 FPS", "240", "240 FPS"),
        new Option("Performance", "lsfg", "Frame generation", "1", true,
                "1", "Off", "3", "ZeroFG", "2", "Lossless Scaling"),
        new Option("Performance", "fg_multiplier", "Frame generation multiplier", "1", true,
                "1", "2×", "2", "3×", "3", "4×"),
        new Option("Performance", "fg_output_cap", "Frame generation output limit", "0", true,
                "0", "Automatic", "30", "30 FPS", "40", "40 FPS", "45", "45 FPS", "60", "60 FPS",
                "90", "90 FPS", "120", "120 FPS", "144", "144 FPS", "165", "165 FPS", "240", "240 FPS"),
    };

    static Option exactRenderOption() {
        return new Option("Display", RenderResolution.TARGET_OPTION, RenderResolution.TRIAL_NAME,
                RenderResolution.LEGACY_TARGET, true, RenderResolution.targetChoices());
    }
    private QuickSettingValues() {}
    static boolean isCap(String key) {return "frame_cap_fps".equals(key)||"fg_output_cap".equals(key);}
    static boolean validOutput(String value) {
        if(value==null||!value.matches("0x0|[1-9][0-9]{0,3}x[1-9][0-9]{0,3}"))return false;
        if(value.equals("0x0"))return true;
        String[] dims=value.split("x");
        return GraphicsPolicy.valid(Integer.parseInt(dims[0]),Integer.parseInt(dims[1]));
    }

    static Option option(String key) {
        for (var option : OPTIONS) if (option.key().equals(key)) return option;
        return null;
    }

    static Map<String, String> changes(Map<String, String> saved, Map<String, String> draft) {
        return changes(java.util.List.of(OPTIONS),saved,draft);
    }
    static Map<String,String> changes(java.util.List<Option> options,Map<String,String> saved,Map<String,String> draft){
        var changes = new LinkedHashMap<String, String>();
        for (var option : options) {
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
