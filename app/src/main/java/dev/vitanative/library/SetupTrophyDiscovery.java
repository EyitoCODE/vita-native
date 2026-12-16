package dev.vitanative.library;

import java.io.IOException;
import java.util.Set;

/** Separates a readable save-only user from an unavailable trophy source. */
final class SetupTrophyDiscovery {
    static final class MissingFolder extends IOException {
        MissingFolder() { super("No Vita3K trophy file was found for this exact set."); }
    }
    interface Folder<T> { T child(T parent, String name) throws IOException; }
    interface ReadSets<T> { Set<String> read(T directory) throws IOException; }

    static <T> Set<String> sets(T user, Folder<T> folders, ReadSets<T> sets) throws IOException {
        T data;
        try {
            data = folders.child(folders.child(user, "trophy"), "data");
        } catch (MissingFolder missing) {
            // A confirmed absence is normal for a save-only user. Read failures still propagate.
            return Set.of();
        }
        return sets.read(data);
    }

    private SetupTrophyDiscovery() {}
}
