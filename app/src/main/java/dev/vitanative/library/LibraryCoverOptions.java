package dev.vitanative.library;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** View-only settings shared by all library layouts, independent of game state. */
record LibraryCoverOptions(Set<Indicator> enabled) {
    enum Indicator {
        TITLE("library_cover_title"), REGION("library_cover_region"),
        COMPATIBILITY("library_cover_compatibility"), BUILD("library_cover_build"),
        FAVOURITE(LibraryFavourites.STAR), PLAYTIME("library_cover_playtime"),
        UPDATE("library_cover_update");
        final String key;
        Indicator(String key) { this.key = key; }
    }

    LibraryCoverOptions { enabled = Set.copyOf(enabled); }

    static LibraryCoverOptions restore(Map<String, ?> preferences) {
        var choices = EnumSet.noneOf(Indicator.class);
        for (var item : Indicator.values()) if (Boolean.TRUE.equals(preferences.get(item.key))) choices.add(item);
        return new LibraryCoverOptions(choices);
    }

    static List<String> keys() {
        return java.util.Arrays.stream(Indicator.values()).map(item -> item.key).collect(StreamLists.immutable());
    }

    boolean shows(Indicator item) { return enabled.contains(item); }

    // A linked update is only a candidate, never permission or verification of installability.
    static boolean newerLinkedUpdate(String base, String update) {
        long current = GameUpdateReview.number(base), candidate = GameUpdateReview.number(update);
        return current >= 0 && candidate > current;
    }
}
