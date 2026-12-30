package dev.vitanative.library;

import java.util.Map;

/** Launcher-only, per-profile preferences. No Android system or game settings are changed. */
record LibraryAccessibility(boolean highContrast, int textPercent, boolean reducedMotion, int focusWidth,
                            boolean colourblind, boolean reducedTransparency) {
    static final String CONTRAST = "library_accessibility_contrast";
    static final String TEXT_SIZE = "library_accessibility_text";
    static final String MOTION = "library_accessibility_motion";
    static final String FOCUS_WIDTH = "library_accessibility_focus_width";
    static final String COLOURBLIND = "library_accessibility_colourblind";
    static final String TRANSPARENCY = "library_accessibility_reduce_transparency";
    static final LibraryAccessibility DEFAULT = new LibraryAccessibility(false, 100, false, 0, false, false);

    static java.util.List<String> keys() {
        return java.util.List.of(CONTRAST, TEXT_SIZE, MOTION, FOCUS_WIDTH, COLOURBLIND, TRANSPARENCY, LibraryOneHanded.KEY, LibraryNoticeDuration.KEY);
    }

    LibraryAccessibility {
        if (textPercent != 115 && textPercent != 130 && textPercent != 150) textPercent = 100;
        if (focusWidth != 2 && focusWidth != 5 && focusWidth != 7) focusWidth = 0;
    }

    static LibraryAccessibility restore(Map<String, ?> settings) {
        return new LibraryAccessibility(Boolean.TRUE.equals(settings.get(CONTRAST)),
                value(settings, TEXT_SIZE, 100), Boolean.TRUE.equals(settings.get(MOTION)),
                value(settings, FOCUS_WIDTH, 0), Boolean.TRUE.equals(settings.get(COLOURBLIND)),
                Boolean.TRUE.equals(settings.get(TRANSPARENCY)));
    }

    private static int value(Map<String, ?> preferences, String key, int fallback) {
        return preferences.get(key) instanceof Integer i ? i : fallback;
    }

    // setTextSize receives sp, so Android applies its own scaling exactly once.
    float textSp(float baseSp) { return baseSp * textPercent / 100f; }
    float effectiveFontScale(float systemScale) { return systemScale * textPercent / 100f; }
    int focusDp(int defaultWidth) { return focusWidth == 0 ? defaultWidth : focusWidth; }

    boolean opaqueSurfaces() { return highContrast || reducedTransparency; }

    int panelColor(LibraryTheme theme, int semantic, boolean systemDark) {
        if (highContrast) return color(semantic);
        return reducedTransparency ? theme.color(semantic, systemDark) : theme.panel(semantic, systemDark);
    }

    int color(int original) {
        if (!highContrast) return original;
        return switch (original) {
            case BrandColors.BACKGROUND, BrandColors.DEEP -> 0xff000000;
            case BrandColors.PANEL -> 0xff101010;
            case BrandColors.SURFACE -> 0xff202020;
            case BrandColors.OUTLINE, BrandColors.CONTROL_OUTLINE -> 0xffbcbcbc;
            case BrandColors.ACCENT, BrandColors.ACTIVE -> 0xff163e61;
            case BrandColors.HIGHLIGHT, BrandColors.PRIMARY -> 0xffffe066;
            case BrandColors.ON_PRIMARY -> 0xff000000;
            case BrandColors.TEXT, BrandColors.SUBTLE -> 0xffffffff;
            default -> original; // Preserve status colours, artwork, and transparency.
        };
    }
}
