package dev.vitanative.library;

/** Evidence of user data, not the presence of a title directory, artwork, or catalog metadata. */
final class LibraryVisibility {
    private LibraryVisibility() {}

    static boolean keepBuiltIn(boolean builtIn, boolean foundSource, boolean readyBuild, boolean standaloneInstalled) {
        return !builtIn || foundSource || readyBuild || standaloneInstalled;
    }

    static boolean isMyGame(boolean linkedSource, boolean preparedData, boolean standalone,
                            boolean pendingBuild, boolean disconnectedManagedData) {
        return linkedSource || preparedData || standalone || pendingBuild || disconnectedManagedData;
    }
}
