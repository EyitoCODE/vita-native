package dev.vitanative.library;

import java.util.HashMap;
import java.util.Map;

/** One scan's directory availability. Keys identify locations only in memory. */
final class LibraryFolderHealth {
    enum Listing { COMPLETE, PENDING, UNAVAILABLE }
    enum Empty { LOADING, REFRESH_FAILED, LOCATIONS_UNAVAILABLE, PROVIDER_LOADING, MY_GAMES, FILTER }

    record Counts(int unavailable, int pending) {}
    private final Map<String, Listing> incomplete = new HashMap<>();

    static Listing listing(boolean loading, boolean providerError) {
        return providerError ? Listing.UNAVAILABLE : loading ? Listing.PENDING : Listing.COMPLETE;
    }

    void observe(String location, Listing status) {
        if (status == Listing.COMPLETE) return;
        incomplete.merge(location, status, (a, b) -> a == Listing.UNAVAILABLE ? a : b);
    }

    Counts counts() {
        int unavailable = (int) incomplete.values().stream().filter(s -> s == Listing.UNAVAILABLE).count();
        return new Counts(unavailable, incomplete.size() - unavailable);
    }

    static Empty empty(boolean loaded, boolean failed, Counts counts, boolean myGames, boolean filtered) {
        if (failed) return Empty.REFRESH_FAILED;
        if (!loaded) return Empty.LOADING;
        if (counts.unavailable() > 0) return Empty.LOCATIONS_UNAVAILABLE;
        if (counts.pending() > 0) return Empty.PROVIDER_LOADING;
        return myGames && !filtered ? Empty.MY_GAMES : Empty.FILTER;
    }
}
