package dev.vitanative.library;

import java.util.regex.Pattern;

/** View-only classifications for exact Vita title IDs. Never used as a game or save key. */
enum LibraryRegion {
    ALL("All regions"), NORTH_AMERICA("North America"), EUROPE("Europe"), JAPAN("Japan"),
    ASIA("Asia"), UNKNOWN("Unknown region");

    private static final Pattern TITLE = Pattern.compile("PCS[A-I][0-9]{5}");
    final String defaultLabel;

    LibraryRegion(String defaultLabel) { this.defaultLabel = defaultLabel; }

    static LibraryRegion forTitle(String title) {
        if (title == null || !TITLE.matcher(title).matches()) return UNKNOWN;
        return switch (title.charAt(3)) {
            case 'A', 'E' -> NORTH_AMERICA;
            case 'B', 'F' -> EUROPE;
            case 'C', 'G' -> JAPAN;
            case 'D', 'H' -> ASIA;
            default -> UNKNOWN;
        };
    }

    static LibraryRegion restore(String saved) {
        if (saved != null) for (var region : values()) if (region.name().equals(saved)) return region;
        return ALL;
    }

    boolean matches(String title) { return this == ALL || this == forTitle(title); }
}
