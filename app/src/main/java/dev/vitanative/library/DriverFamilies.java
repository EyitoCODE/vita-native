package dev.vitanative.library;

import java.util.Arrays;
import java.util.Locale;
import java.util.List;

/** UI hints derived from package metadata; the runtime still verifies the actual GPU and driver. */
final class DriverFamilies {
    private DriverFamilies() {}

    enum Family {
        UNKNOWN("Unknown GPU"), ADRENO("Qualcomm Adreno"), MALI("Arm Mali"), XCLIPSE("Samsung Xclipse");
        final String label;
        Family(String label) { this.label = label; }
    }

    static Family stored(String value) {
        for (Family family : Family.values()) if (family.name().equals(value)) return family;
        return Family.UNKNOWN;
    }

    static Family declared(String library, String name) {
        Family family = named(library);
        return family == Family.UNKNOWN ? named(name) : family;
    }

    static Family device(boolean qualcomm, String descriptor) {
        Family explicit = named(descriptor);
        return explicit == Family.UNKNOWN && qualcomm ? Family.ADRENO : explicit;
    }

    static boolean mismatch(Family driver, Family device) {
        return driver != Family.UNKNOWN && device != Family.UNKNOWN && driver != device;
    }

    private static Family named(String value) {
        List<String> words = Arrays.asList(value.toLowerCase(Locale.ROOT).split("[^a-z]+"));
        if (has(words, "panfrost", "panvk", "mali", "immortalis")) return Family.MALI;
        if (has(words, "radv", "radeon", "xclipse")) return Family.XCLIPSE;
        if (has(words, "freedreno", "turnip", "adreno", "qualcomm")) return Family.ADRENO;
        return Family.UNKNOWN;
    }

    private static boolean has(List<String> words, String... names) {
        for (String name : names) if (words.contains(name)) return true;
        return false;
    }
}
