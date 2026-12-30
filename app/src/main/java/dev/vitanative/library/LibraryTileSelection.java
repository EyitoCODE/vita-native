package dev.vitanative.library;

/** A tile preference never intercepts explicit Play, external launch intents or unbuilt-game review. */
final class LibraryTileSelection {
    static final String KEY = "library_tile_selection";
    enum Mode { DIRECT, DETAILS }
    enum Route { PRIMARY, OPEN_DETAILS }

    private LibraryTileSelection() {}

    static Mode restore(Object stored) {
        return Mode.DETAILS.name().equals(stored) ? Mode.DETAILS : Mode.DIRECT;
    }

    static Route route(Mode mode, boolean installed, boolean storageUnavailable) {
        return mode == Mode.DETAILS && installed && !storageUnavailable ? Route.OPEN_DETAILS : Route.PRIMARY;
    }

    static boolean sameEdition(String title, String version, String liveTitle, String liveVersion) {
        return title != null && title.equals(liveTitle) && java.util.Objects.equals(version, liveVersion);
    }
}
