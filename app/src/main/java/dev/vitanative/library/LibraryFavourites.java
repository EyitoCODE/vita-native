package dev.vitanative.library;

import java.util.HashSet;
import java.util.Set;

/** Stable title IDs keep a single collection independent of naming, artwork, revision and order. */
final class LibraryFavourites {
    static final String IDS = "library_favourite_titles";
    static final String ONLY = "library_favourites_only";
    static final String STAR = "library_favourite_star";

    private LibraryFavourites() {}

    static boolean validId(String id) { return id != null && id.matches("PCS[A-I][0-9]{5}"); }

    static Set<String> clean(Set<String> saved) {
        var ids = new HashSet<String>();
        if (saved != null) for (String id : saved) if (validId(id)) ids.add(id);
        return Set.copyOf(ids);
    }

    static Set<String> change(Set<String> current, String id, boolean favourite) {
        if (!validId(id)) throw new IllegalArgumentException("Invalid Vita title ID.");
        var updated = new HashSet<>(clean(current));
        if (favourite) updated.add(id);
        else updated.remove(id);
        return Set.copyOf(updated);
    }

    static boolean matches(Set<String> favourites, String id, boolean only) {
        return !only || favourites.contains(id);
    }
}
