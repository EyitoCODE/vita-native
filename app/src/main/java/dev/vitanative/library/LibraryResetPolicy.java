package dev.vitanative.library;

import java.util.LinkedHashSet;
import java.util.List;

/** Explicit launcher-only reset allowlist. Never use full-profile or game override scope here. */
final class LibraryResetPolicy {
    enum Scope { ALL, LAYOUT, THEMES, ARTWORK, PREFERENCES }
    private LibraryResetPolicy() {}

    static boolean includesArtwork(Scope scope) { return scope == Scope.ALL || scope == Scope.ARTWORK; }
    static boolean includesFilters(Scope scope) { return scope == Scope.ALL || scope == Scope.PREFERENCES; }

    static List<String> keys(Scope scope) {
        var keys = new LinkedHashSet<String>();
        if (scope == Scope.ALL || scope == Scope.LAYOUT) {
            keys.addAll(List.of("library_layout", LibraryCoverShape.KEY, LibraryCoverShape.SCALE, LibraryToolbarOptions.ORDER,
                    LibraryToolbarOptions.HIDDEN, LibraryDetailsOptions.KEY));
            keys.addAll(LibraryScaling.keys());
            keys.addAll(LibraryCoverOptions.keys());
        }
        if (scope == Scope.ALL || scope == Scope.THEMES) {
            keys.addAll(LibraryTheme.keys());
            keys.addAll(LibraryBackground.keys());
        }
        if (includesFilters(scope)) {
            keys.addAll(List.of("library_my_games_only", "library_sort", LibraryFavourites.ONLY,
                    LibraryQuickActions.KEY, LibraryTileSelection.KEY, CommunityRating.HIDE_BROKEN, LibraryNavigation.LEGACY_SHOULDERS,
                    OrientationPolicy.LIBRARY, "startup", "last_tab"));
            keys.addAll(LibraryAccessibility.keys());
            keys.addAll(LibraryNavigation.keys());
            keys.addAll(LibraryControllerPrompts.keys());
            keys.addAll(LibraryAnimations.keys());
            keys.addAll(LibraryFeedback.keys());
        }
        return List.copyOf(keys);
    }
}
