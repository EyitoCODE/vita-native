package dev.vitanative.library;

/** Saved setup counts are cumulative, including records written by earlier app builds. */
final class SetupTrophyStatus {
    private static final String LEGACY_SUMMARY_PREFIX = "Trophies: ";

    static String display(String saved) {
        return saved.startsWith(LEGACY_SUMMARY_PREFIX)
                ? "Trophy setup totals (across runs): " + saved.substring(LEGACY_SUMMARY_PREFIX.length())
                : saved;
    }
}
