package dev.vitanative.library;

/** Evidence of user data, not the presence of a title directory, artwork, or catalog metadata. */
final class LibraryVisibility {
    private LibraryVisibility() {}

    static boolean showEntry(boolean myGamesOnly, java.util.function.BooleanSupplier actualEvidence) {
        return !myGamesOnly || actualEvidence.getAsBoolean();
    }

    static boolean includeHostedExperiment(boolean prepared, boolean disconnected,
                                           boolean stamped, boolean completeBuild) {
        return prepared || disconnected && (stamped || completeBuild);
    }

    static boolean isMyGame(boolean linkedSource, boolean preparedData, boolean standalone,
                            boolean pendingBuild, boolean disconnectedManagedData) {
        return linkedSource || preparedData || standalone || pendingBuild || disconnectedManagedData;
    }
}
