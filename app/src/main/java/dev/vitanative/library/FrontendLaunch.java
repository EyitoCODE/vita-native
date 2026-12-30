package dev.vitanative.library;

import java.util.Locale;
import java.util.regex.Pattern;

/** A shortcut identifies a title, never a profile, save, game file, or custom patch. */
final class FrontendLaunch {
    private static final Pattern TITLE = Pattern.compile("PCS[A-I]-?[0-9]{5}", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTENSION = Pattern.compile("\\.(psvita|vita|vitanative)$", Pattern.CASE_INSENSITIVE);

    enum Route { WAIT_FOR_CATALOG, CATALOG_UNAVAILABLE, UNSUPPORTED, OPEN }
    enum NotificationRoute { CATALOG_UNAVAILABLE, TITLE_MISSING, NOT_READY, ALREADY_READY, BUILD, PLAY }
    static final String EXTERNAL_BUILD_PROFILE = "dev.vitanative.library.external_build_profile";
    enum ExternalBuildRoute {
        MISSING_TITLE, READY, QUEUE, RECONNECT, RECORDED_UNAVAILABLE, REVIEW_PREPARED, REVIEW_FULL, UNSUPPORTED;
        boolean review() { return this == REVIEW_PREPARED || this == REVIEW_FULL; }
    }

    static boolean requiresBuildReview(boolean currentlyReady, boolean previouslyUnbuiltRequest) {
        return !currentlyReady || previouslyUnbuiltRequest;
    }

    static ExternalBuildRoute externalBuildRoute(boolean localTitle, boolean ready, boolean pending,
                                                 boolean disconnected, boolean recordedUnavailable,
                                                 boolean prepared, boolean full) {
        if (disconnected) return ExternalBuildRoute.RECONNECT;
        if (pending) return ExternalBuildRoute.QUEUE;
        if (ready) return ExternalBuildRoute.READY;
        if (!localTitle) return ExternalBuildRoute.MISSING_TITLE;
        if (recordedUnavailable) return ExternalBuildRoute.RECORDED_UNAVAILABLE;
        if (prepared) return ExternalBuildRoute.REVIEW_PREPARED;
        return full ? ExternalBuildRoute.REVIEW_FULL : ExternalBuildRoute.UNSUPPORTED;
    }

    record BuildReview(String profile, String title, String version, ExternalBuildRoute route,
                       String source, String archive, String root, boolean reuseData) {
        BuildReview {
            if (profile == null || profile.isBlank() || title == null || !title.equals(titleId(title))
                    || route == null || !route.review()) throw new IllegalArgumentException("Invalid build review");
        }
    }

    /** A Play resolved as ready must never degrade into a build or native setup. */
    record ReadyReview(String profile, String title, String version) {
        ReadyReview {
            if (profile == null || profile.isBlank() || title == null || !title.equals(titleId(title)))
                throw new IllegalArgumentException("Invalid ready review");
        }
        boolean matches(String activeProfile, String liveTitle, String liveVersion) {
            return profile.equals(activeProfile) && title.equals(liveTitle)
                    && java.util.Objects.equals(version, liveVersion);
        }
    }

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

    // Notification actions are resolved only after a fresh scan. A stale Play
    // action must not start a new build, and a stale Build Now must not launch a game.
    static NotificationRoute notificationRoute(boolean catalogAvailable, boolean titleFound,
                                                boolean installed, boolean play) {
        if (!catalogAvailable) return NotificationRoute.CATALOG_UNAVAILABLE;
        if (!titleFound) return NotificationRoute.TITLE_MISSING;
        if (play) return installed ? NotificationRoute.PLAY : NotificationRoute.NOT_READY;
        return installed ? NotificationRoute.ALREADY_READY : NotificationRoute.BUILD;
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
