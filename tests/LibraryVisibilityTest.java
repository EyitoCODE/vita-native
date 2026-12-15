package dev.vitanative.library;

public final class LibraryVisibilityTest {
    public static void main(String[] args) {
        check(false, false, false, false, false, false, "catalog-only / empty folder");
        check(true, false, false, false, false, true, "linked folder or PKG");
        check(false, true, false, false, false, true, "prepared game or native build");
        check(false, false, true, false, false, true, "standalone APK with no app-private data");
        check(false, false, false, true, false, true, "queued or active build");
        check(false, false, false, false, true, true, "disconnected but managed game storage");
        System.out.println("Library visibility tests passed.");
    }

    private static void check(boolean linked, boolean prepared, boolean standalone, boolean pending,
                              boolean disconnected, boolean expected, String scenario) {
        if (LibraryVisibility.isMyGame(linked, prepared, standalone, pending, disconnected) != expected)
            throw new AssertionError(scenario);
    }
}
