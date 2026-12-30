package dev.vitanative.library;

/** A UI readiness gate. The service still validates the full inputs under the title lock. */
final class BuildPreflight {
    static final long REQUIRED_SPACE_BYTES = BuildWorkspaceFiles.REQUIRED_SPACE_BYTES;
    enum Input { MISSING, CHECKING, NEEDS_ATTENTION, READY }
    enum Firmware { MISSING, PREPARING, CHECKING, UNREADABLE, READY }
    enum Destination { CHECKING, RECONNECT, READY }

    enum Blocker {
        BUILDER("This install cannot build the selected title."),
        GAME("Choose or fix the game input below."),
        FIRMWARE("This build needs Vita system modules. Install verified firmware in Advanced Setup before building."),
        CHECKING_FIRMWARE("Checking the saved firmware package."),
        UNREADABLE_FIRMWARE("The saved firmware package could not be verified. Use Change saved firmware."),
        SPACE("Free at least 2.0 GB of internal space."),
        CHECKING_FOLDER("Checking access to the build folder."),
        RECONNECT("Reconnect the drive or check access in Settings > Library > Folders."),
        NONE("");

        final String hint;

        Blocker(String hint) { this.hint = hint; }
    }

    private BuildPreflight() {}

    // A ready build can be reused without taking scratch space. Rechecks are
    // deliberately per job: one missing input never blocks a later queue item.
    static BuildFeedback.Cause queued(boolean supported, boolean readyReuse, boolean destinationAvailable,
                                      boolean firmwareReady, long freeBytes, boolean inputAvailable,
                                      boolean updateAvailable) {
        if (!destinationAvailable) return BuildFeedback.Cause.DRIVE;
        if (!supported) return BuildFeedback.Cause.PROFILE;
        if (!firmwareReady) return BuildFeedback.Cause.FIRMWARE;
        if (readyReuse) return null;
        if (freeBytes < REQUIRED_SPACE_BYTES) return BuildFeedback.Cause.STORAGE;
        if (!inputAvailable) return BuildFeedback.Cause.MISSING_SOURCE;
        if (!updateAvailable) return BuildFeedback.Cause.UPDATE_SOURCE;
        return null;
    }

    // An advisory estimate only; unknown provider space is never low by itself.
    static boolean estimateLow(long needed, long free) {
        return needed >= 0 && free >= 0 && needed > free;
    }

    static Firmware firmware(boolean preparing, boolean saved, boolean checking, boolean verified) {
        if (preparing) return Firmware.PREPARING;
        if (!saved) return Firmware.MISSING;
        if (checking) return Firmware.CHECKING;
        return verified ? Firmware.READY : Firmware.UNREADABLE;
    }

    static Blocker first(boolean supported, Input input, Firmware firmware, Destination destination, long freeBytes) {
        if (!supported) return Blocker.BUILDER;
        if (input != Input.READY) return Blocker.GAME;
        switch (firmware) {
            case MISSING, PREPARING: return Blocker.FIRMWARE;
            case CHECKING: return Blocker.CHECKING_FIRMWARE;
            case UNREADABLE: return Blocker.UNREADABLE_FIRMWARE;
            case READY: break;
        }
        if (freeBytes < REQUIRED_SPACE_BYTES) return Blocker.SPACE;
        return switch (destination) {
            case CHECKING -> Blocker.CHECKING_FOLDER;
            case RECONNECT -> Blocker.RECONNECT;
            case READY -> Blocker.NONE;
        };
    }
}
