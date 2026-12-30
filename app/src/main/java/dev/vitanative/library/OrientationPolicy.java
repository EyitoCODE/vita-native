package dev.vitanative.library;

import java.util.Locale;
import java.util.Map;

/** Independent, portable orientation preferences. Android constants stay in the adapter. */
public final class OrientationPolicy {
    public static final String LIBRARY = "library_orientation";
    public static final String GAMEPLAY = "gameplay_orientation";
    public enum Mode { LANDSCAPE, PORTRAIT, AUTOMATIC, REVERSE_LANDSCAPE }

    private OrientationPolicy() {}

    static Mode parse(Object stored) {
        if (stored instanceof String name) try { return Mode.valueOf(name); }
        catch (IllegalArgumentException invalid) { /* Fallback to device/profile default. */ }
        return null;
    }

    static Mode defaultLibrary(boolean handheld) { return handheld ? Mode.LANDSCAPE : Mode.AUTOMATIC; }

    static Mode library(Map<String, ?> settings, boolean handheld) {
        Mode stored = parse(settings.get(LIBRARY));
        return stored == null ? defaultLibrary(handheld) : stored;
    }

    static Mode gameplay(Map<String, ?> settings, String title) {
        Mode game = title != null && title.equals(FrontendLaunch.titleId(title))
                ? parse(settings.get("game." + title + "." + GAMEPLAY)) : null;
        if (game != null) return game;
        Mode profile = parse(settings.get(GAMEPLAY));
        return profile == null ? Mode.LANDSCAPE : profile;
    }

    static boolean handheld(String manufacturer, String brand, String model, boolean integratedGamepad) {
        if (integratedGamepad) return true;
        String make = normalized(manufacturer), product = normalized(brand), name = normalized(model);
        for (String vendor : new String[]{"ayn", "retroid", "anbernic", "ayaneo", "gpd"})
            if (vendor.equals(make) || vendor.equals(product) || name.startsWith(vendor + " ")) return true;
        return name.equals("g cloud") || name.startsWith("logitech g cloud");
    }

    private static String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
