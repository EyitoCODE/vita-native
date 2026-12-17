package dev.vitanative.library;

public final class LibraryVisibilityTest {
    public static void main(String[] args) {
        check(false, false, false, false, false, false, "catalog-only / empty folder");
        check(true, false, false, false, false, true, "linked folder or PKG");
        check(false, true, false, false, false, true, "prepared game or native build");
        check(false, false, true, false, false, true, "standalone APK with no app-private data");
        check(false, false, false, true, false, true, "queued or active build");
        check(false, false, false, false, true, true, "disconnected but managed game storage");
        // Keep the contributor's explicit evidence cases, but exercise the chosen view rather than
        // deleting entries from the catalog. Full catalog must never consult the ownership check.
        view(true, false, false, false, false, false, false, "hide catalog-only built-in");
        view(true, true, false, false, false, false, true, "retain discovered source, including newer unknown titles");
        view(true, false, true, false, false, false, true, "retain prepared data before a module exists");
        view(true, false, false, true, false, false, true, "retain independent standalone APK");
        view(true, false, false, false, true, false, true, "retain ZIP-only queued or active build");
        view(true, false, false, false, false, true, true, "retain disconnected managed data");
        if (!LibraryVisibility.showEntry(false, () -> { throw new AssertionError("Full catalog probed ownership"); }))
            throw new AssertionError("Full catalog must keep even a catalog-only built-in");
        hosted(false, false, false, false, false, "ignore an empty private title directory");
        hosted(true, false, false, false, true, "retain stamped local data without a module");
        hosted(false, true, true, false, true, "retain disconnected stamped data without a module");
        hosted(false, true, false, true, true, "retain disconnected older complete build");
        hosted(false, true, false, false, false, "do not trust an unverified disconnected directory");
        System.out.println("Library visibility tests passed.");
    }

    private static void check(boolean linked, boolean prepared, boolean standalone, boolean pending,
                              boolean disconnected, boolean expected, String scenario) {
        if (LibraryVisibility.isMyGame(linked, prepared, standalone, pending, disconnected) != expected)
            throw new AssertionError(scenario);
    }

    private static void view(boolean scoped, boolean linked, boolean prepared, boolean standalone,
                             boolean pending, boolean unavailable, boolean expected, String scenario) {
        boolean visible = LibraryVisibility.showEntry(scoped,
                () -> LibraryVisibility.isMyGame(linked, prepared, standalone, pending, unavailable));
        if (visible != expected) throw new AssertionError(scenario);
    }

    private static void hosted(boolean prepared, boolean disconnected, boolean stamped, boolean complete,
                               boolean expected, String scenario) {
        if (LibraryVisibility.includeHostedExperiment(prepared, disconnected, stamped, complete) != expected)
            throw new AssertionError(scenario);
    }
}
