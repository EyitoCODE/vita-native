package dev.vitanative.library;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Catalog identity for one title ID and version. A different regional title ID has its own build and saves. */
record Game(String titleId, String name, String version) {
    static final List<Game> SUPPORTED = List.of(
            new Game("PCSE00240", "Muramasa Rebirth", "1.00"),
            new Game("PCSF00024", "Gravity Rush", "1.00"),
            new Game("PCSA00011", "Gravity Rush", "1.00"));
    // Add exact title IDs and versions here after maintainer validation.
    private static final Map<String, Set<String>> FULLY_PLAYABLE = Map.of();

    boolean verifiedPlayable() {
        return FULLY_PLAYABLE.getOrDefault(titleId, Set.of()).contains(version);
    }

    String region() {
        return switch (titleId.charAt(3)) {
            case 'A', 'E' -> "North America";
            case 'B', 'F' -> "Europe";
            case 'C', 'G' -> "Japan";
            case 'D', 'H' -> "Asia";
            default -> "Unknown region";
        };
    }

    String nativePackage() {
        return "local.nativ." + titleId.toLowerCase(java.util.Locale.ROOT);
    }

    static Game find(String titleId) {
        for (Game game : SUPPORTED) {
            if (game.titleId().equals(titleId)) return game;
        }
        return null;
    }

    static Game restore(String titleId, String name, String version) {
        if (titleId == null || !titleId.matches("PCS[A-I][0-9]{5}")) return null;
        Game supported = find(titleId);
        String fallbackName = supported == null ? RegionalEditions.name(titleId,titleId) : supported.name();
        String fallbackVersion = supported == null ? "" : supported.version();
        return new Game(titleId, name == null || name.trim().isEmpty() ? fallbackName : name,
                version == null || version.trim().isEmpty() ? fallbackVersion : version);
    }
}
