package dev.vitanative.library;

/** Saved setup counts are cumulative, including records written by earlier app builds. */
final class SetupTrophyStatus {
    private static final String LEGACY_SUMMARY_PREFIX = "Trophies: ";

    /** Counts reflect saved checkpoints, not a re-scan of every previously handled set. */
    static String checked(int setsSeen, int setsHandled, int addedBefore, int duplicatesBefore,
                          int addedTotal, int duplicatesTotal, int deferred, int rejected) {
        String totals = "Trophy setup totals (across runs): " + addedTotal + " imported, "
                + duplicatesTotal + " already unlocked when checked, " + setsHandled + " sets handled.";
        if (setsSeen == 0) {
            String empty = "No Vita3K trophy sets found in the selected user folder.";
            return setsHandled == 0 ? empty : empty + "\n" + totals;
        }
        return "Latest trophy check: " + (addedTotal - addedBefore) + " newly imported, "
                + (duplicatesTotal - duplicatesBefore) + " already unlocked among newly checked sets."
                + "\n" + totals
                + "\nSets not imported on this check: " + deferred + " waiting for a local match or access, "
                + rejected + " could not be imported.";
    }

    static String display(String saved) {
        return saved.startsWith(LEGACY_SUMMARY_PREFIX)
                ? "Trophy setup totals (across runs): " + saved.substring(LEGACY_SUMMARY_PREFIX.length())
                : saved;
    }
}
