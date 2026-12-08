package dev.vitanative.library;

import java.util.List;

record Game(String titleId, String name, String version) {
    static final List<Game> SUPPORTED = List.of(
            new Game("PCSE00240", "Muramasa Rebirth", "1.00"),
            new Game("PCSF00024", "Gravity Rush", "1.00"),
            new Game("PCSA00011", "Gravity Rush", "1.00"));

    String nativePackage() {
        return "local.nativ." + titleId.toLowerCase(java.util.Locale.ROOT);
    }

    String shortcutFileName() {
        return name + ".psvita";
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
        if (supported != null) return supported;
        return new Game(titleId, name == null || name.isBlank() ? titleId : name, version == null ? "" : version);
    }
}
