package dev.vitanative.library;

import java.util.List;

record Game(String titleId, String name, String version) {
    static final List<Game> SUPPORTED = List.of(
            new Game("PCSE00240", "Muramasa Rebirth", "1.00"));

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
}
