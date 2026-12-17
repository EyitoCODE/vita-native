package dev.vitanative.library;

public final class LibraryVisibilityTest {
    public static void main(String[] args) {
        check(false, false, false, false, false, false, "catalog-only / empty folder");
        check(true, false, false, false, false, true, "linked folder or PKG");
        check(false, true, false, false, false, true, "prepared game or native build");
        check(false, false, true, false, false, true, "standalone APK with no app-private data");
        check(false, false, false, true, false, true, "queued or active build");
        check(false, false, false, false, true, true, "disconnected but managed game storage");
        checkCatalog(true, false, false, false, false, "hide catalog-only built-in");
        checkCatalog(true, true, false, false, true, "retain discovered source");
        checkCatalog(true, false, true, false, true, "retain complete hosted build");
        checkCatalog(true, false, false, true, true, "retain installed standalone APK");
        checkCatalog(false, false, false, false, true, "retain discovered non-built-in title");
        System.out.println("Library visibility tests passed.");
    }

    private static void check(boolean linked, boolean prepared, boolean standalone, boolean pending,
                              boolean disconnected, boolean expected, String scenario) {
        if (LibraryVisibility.isMyGame(linked, prepared, standalone, pending, disconnected) != expected)
            throw new AssertionError(scenario);
    }

    private static void checkCatalog(boolean builtIn, boolean source, boolean ready, boolean standalone,
                                     boolean expected, String scenario) {
        if (LibraryVisibility.keepBuiltIn(builtIn, source, ready, standalone) != expected)
            throw new AssertionError(scenario);
    }
}
