package dev.vitanative.library;

import java.util.HashSet;
import java.util.Set;

/** Native timing overrides are not the same as an optional upper frame cap. */
final class FrameLimitPolicy {
    static final int MIN_CAP = 15, MAX_CAP = 240;
    private FrameLimitPolicy() {}
    static boolean validCap(int fps) { return fps == 0 || fps >= MIN_CAP && fps <= MAX_CAP; }
    static boolean nativeTiming(String rate) { return "30".equals(rate) || "60".equals(rate) || "120".equals(rate); }

    static Set<String> nativeTimingRates(String declaration) {
        if (declaration == null || declaration.isBlank()) return Set.of("30", "60");
        var rates = new HashSet<String>();
        rates.add("30"); // Native fr_allowed always preserves the original 60 Hz grid mode.
        for (String value : declaration.split("[,\\s]+")) if (nativeTiming(value)) rates.add(value);
        return Set.copyOf(rates);
    }

    static boolean compatibleCap(String safe, String devices, String model,
                                 String actualTitle, String actualVersion, String requestedTitle, String requestedVersion) {
        if (!"1".equals(safe) || devices == null || model == null || requestedTitle == null
                || !requestedTitle.matches("PCS[A-I][0-9]{5}") || requestedVersion == null
                || !requestedVersion.matches("[0-9]{1,4}\\.[0-9]{1,2}")
                || !requestedTitle.equals(actualTitle) || !requestedVersion.equals(actualVersion)) return false;
        for (String device : devices.split("\\|")) if (!device.isBlank() && model.equalsIgnoreCase(device.trim())) return true;
        return false;
    }

    // Round up so the limiter cannot exceed the requested upper rate through integer truncation.
    static long periodUs(int fps) { return validCap(fps) && fps > 0 ? (1000000L + fps - 1) / fps : 0; }
}
