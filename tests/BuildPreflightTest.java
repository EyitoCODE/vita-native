package dev.vitanative.library;

import static dev.vitanative.library.BuildPreflight.Input;
import static dev.vitanative.library.BuildPreflight.Firmware;
import static dev.vitanative.library.BuildPreflight.Destination;
import static dev.vitanative.library.BuildPreflight.Blocker;

/** Confirms the same readiness policy is used for status and submission. */
public final class BuildPreflightTest {
    private static final long ENOUGH = BuildPreflight.REQUIRED_SPACE_BYTES;

    public static void main(String[] args) {
        clean(true, Input.READY, Firmware.READY, Destination.READY, ENOUGH, Blocker.NONE);
        clean(false, Input.READY, Firmware.READY, Destination.READY, ENOUGH, Blocker.BUILDER);
        for (var input : Input.values()) {
            if (input != Input.READY) clean(true, input, Firmware.MISSING, Destination.RECONNECT, 0, Blocker.GAME);
        }
        clean(true, Input.READY, Firmware.MISSING, Destination.READY, ENOUGH, Blocker.FIRMWARE);
        clean(true, Input.READY, Firmware.PREPARING, Destination.READY, ENOUGH, Blocker.FIRMWARE);
        clean(true, Input.READY, Firmware.READY, Destination.READY, ENOUGH - 1, Blocker.SPACE);
        clean(true, Input.READY, Firmware.READY, Destination.CHECKING, ENOUGH, Blocker.CHECKING_FOLDER);
        clean(true, Input.READY, Firmware.READY, Destination.RECONNECT, ENOUGH, Blocker.RECONNECT);
        System.out.println("Build readiness policy tests passed.");
    }

    private static void clean(boolean supported, Input input, Firmware firmware, Destination folder, long bytes,
                              Blocker expected) {
        Blocker actual = BuildPreflight.first(supported, input, firmware, folder, bytes);
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
