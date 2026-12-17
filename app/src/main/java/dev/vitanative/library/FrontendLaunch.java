package dev.vitanative.library;

import java.util.Locale;
import java.util.regex.Pattern;

/** A shortcut identifies a title, never a profile, save, game file, or custom patch. */
final class FrontendLaunch {
    private static final Pattern TITLE = Pattern.compile("PCS[A-I]-?[0-9]{5}", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTENSION = Pattern.compile("\\.(psvita|vita|vitanative)$", Pattern.CASE_INSENSITIVE);

    enum Route { WAIT_FOR_CATALOG, CATALOG_UNAVAILABLE, UNSUPPORTED, OPEN }
    private FrontendLaunch() {}

    static String titleId(String supplied) {
        return supplied != null && TITLE.matcher(supplied).matches()
                ? supplied.replace("-", "").toUpperCase(Locale.ROOT) : null;
    }

    static String markerTitle(String path) {
        if (path == null) return null;
        String name = path.substring(path.lastIndexOf('/') + 1);
        return titleId(EXTENSION.matcher(name).replaceFirst(""));
    }

    static Route route(boolean installed, boolean catalogLoaded, boolean catalogFailed, boolean buildPath) {
        if (installed) return Route.OPEN;
        if (!catalogLoaded) return catalogFailed ? Route.CATALOG_UNAVAILABLE : Route.WAIT_FOR_CATALOG;
        return buildPath ? Route.OPEN : Route.UNSUPPORTED;
    }

    record Shortcut(String id) {
        Shortcut {
            if (id == null || !id.equals(titleId(id))) throw new IllegalArgumentException("Invalid title ID.");
        }
        String link() { return "vitanative://play/" + id; }
        String fileName(boolean daijisho) { return id + (daijisho ? ".dpt" : ".psvita"); }
        String contents(boolean daijisho) {
            return daijisho ? "# Daijishou Player Template\n[vita_game_id] " + id + "\n" : link() + "\n";
        }
    }
}
