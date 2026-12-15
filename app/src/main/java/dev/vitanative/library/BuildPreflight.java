package dev.vitanative.library;

/** A UI readiness gate. The service still validates the full inputs under the title lock. */
final class BuildPreflight {
    static final long REQUIRED_SPACE_BYTES = 2L * 1024 * 1024 * 1024;
    enum Input { MISSING, CHECKING, NEEDS_ATTENTION, READY }
    enum Firmware { MISSING, PREPARING, READY }
    enum Destination { CHECKING, RECONNECT, READY }

    enum Blocker {
        BUILDER("This install cannot build the selected title."),
        GAME("Choose or fix the game input below."),
        FIRMWARE("Set up firmware before starting the build."),
        SPACE("Free at least 2.0 GB of internal space."),
        CHECKING_FOLDER("Checking access to the build folder."),
        RECONNECT("Reconnect the drive or check access in Settings > Library > Folders."),
        NONE("");

        final String hint;

        Blocker(String hint) { this.hint = hint; }
    }

    private BuildPreflight() {}

    static Blocker first(boolean supported, Input input, Firmware firmware, Destination destination, long freeBytes) {
        if (!supported) return Blocker.BUILDER;
        if (input != Input.READY) return Blocker.GAME;
        if (firmware != Firmware.READY) return Blocker.FIRMWARE;
        if (freeBytes < REQUIRED_SPACE_BYTES) return Blocker.SPACE;
        return switch (destination) {
            case CHECKING -> Blocker.CHECKING_FOLDER;
            case RECONNECT -> Blocker.RECONNECT;
            case READY -> Blocker.NONE;
        };
    }
}
