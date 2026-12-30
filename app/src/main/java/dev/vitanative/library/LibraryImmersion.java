package dev.vitanative.library;

/** A window-local bar policy: browse fullscreen, leave administrative screens normal. */
final class LibraryImmersion {
    enum Command { KEEP, HIDE, SHOW }
    private LibraryImmersion() {}

    static boolean requested(boolean setup, boolean libraryOrDetails) {
        return !setup && libraryOrDetails;
    }

    /** Restore on a real mode transition or foreground/focus return, never on an ordinary redraw. */
    static Command command(Boolean applied, boolean requested, boolean regainedFocus) {
        if (requested) return !Boolean.TRUE.equals(applied) || regainedFocus ? Command.HIDE : Command.KEEP;
        return !Boolean.FALSE.equals(applied) ? Command.SHOW : Command.KEEP;
    }
}
