package dev.vitanative.library;

import static dev.vitanative.library.BuildPreflight.Input;
import static dev.vitanative.library.BuildPreflight.Firmware;
import static dev.vitanative.library.BuildPreflight.Destination;
import static dev.vitanative.library.BuildPreflight.Blocker;

/** Confirms the same readiness policy is used for status and submission. */
public final class BuildPreflightTest {
    private static final long ENOUGH = BuildPreflight.REQUIRED_SPACE_BYTES;

    public static void main(String[] args) throws Exception {
        if (BuildPreflight.estimateLow(100, -1) || BuildPreflight.estimateLow(-1, 100)
                || BuildPreflight.estimateLow(100, 100) || !BuildPreflight.estimateLow(101, 100))
            throw new AssertionError("Unknown space must remain advisory, known insufficiency detected");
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
        storageEstimates();
        System.out.println("Build readiness policy tests passed.");
    }

    private static void storageEstimates() throws Exception {
        if (BuildStorageReview.work(false, false) != BuildStorageReview.Work.NEW_COPY
                || BuildStorageReview.work(false, true) != BuildStorageReview.Work.NEW_COPY
                || BuildStorageReview.work(true, false) != BuildStorageReview.Work.REUSE
                || BuildStorageReview.work(true, true) != BuildStorageReview.Work.UPDATE_COPY)
            throw new AssertionError("Incorrect storage routing mode");
        subtotal(BuildStorageReview.Destination.INTERNAL, BuildStorageReview.Work.UPDATE_COPY, 30, 80, 110);
        subtotal(BuildStorageReview.Destination.INTERNAL, BuildStorageReview.Work.UPDATE_COPY, -1, 80, -1);
        subtotal(BuildStorageReview.Destination.INTERNAL, BuildStorageReview.Work.UPDATE_COPY, 30, -1, -1);
        subtotal(BuildStorageReview.Destination.INTERNAL, BuildStorageReview.Work.UPDATE_COPY, Long.MAX_VALUE, 1, -1);
        subtotal(BuildStorageReview.Destination.LINKED, BuildStorageReview.Work.UPDATE_COPY, 30, 80, -1);
        subtotal(BuildStorageReview.Destination.UNAVAILABLE, BuildStorageReview.Work.UPDATE_COPY, 30, 80, -1);
        subtotal(BuildStorageReview.Destination.INTERNAL, BuildStorageReview.Work.NEW_COPY, 30, 80, -1);
        var root = java.nio.file.Files.createTempDirectory("build-storage-fixture-");
        try {
            var modules = root.resolve("modules");
            if (BuildStorageReview.measureExistingModules(modules) != 0)
                throw new AssertionError("An absent native directory has no retained files");
            java.nio.file.Files.createDirectory(modules);
            java.nio.file.Files.write(modules.resolve("module.so"), new byte[11]);
            if (BuildStorageReview.measureExistingModules(modules) != 11)
                throw new AssertionError("Retained native logical size");
            var wrong = java.nio.file.Files.write(root.resolve("wrong-modules"), new byte[20]);
            if (BuildStorageReview.measureExistingModules(wrong) != BuildStorageReview.UNKNOWN)
                throw new AssertionError("Unexpected module path is unknown, not zero");

            var installed = java.nio.file.Files.createDirectory(root.resolve("installed"));
            var folder = java.nio.file.Files.createDirectory(installed.resolve("data"));
            java.nio.file.Files.write(folder.resolve("archive.bin"), new byte[7]);
            java.nio.file.Files.write(installed.resolve("boot.bin"), new byte[17]);
            if (BuildStorageReview.measureTree(installed, 3) != 24) throw new AssertionError("Existing logical bytes");
            if (BuildStorageReview.measureTree(installed, 2) != BuildStorageReview.UNKNOWN)
                throw new AssertionError("Truncated scan cannot report a partial total");
            if (BuildStorageReview.measureTree(root.resolve("missing"), 3) != BuildStorageReview.UNKNOWN)
                throw new AssertionError("Missing data must not read as empty");
            var outside = java.nio.file.Files.write(root.resolve("outside.bin"), new byte[80]);
            boolean symlink = false;
            try {
                java.nio.file.Files.createSymbolicLink(folder.resolve("outside-link"), outside);
                symlink = true;
            } catch (java.io.IOException | UnsupportedOperationException unsupported) { /* Windows can require privilege. */ }
            if (symlink && BuildStorageReview.measureTree(installed, 4) != BuildStorageReview.UNKNOWN)
                throw new AssertionError("Tree estimates must not follow an unexpected link");
        } finally {
            try (var paths = java.nio.file.Files.walk(root)) {
                for (var path : paths.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList()))
                    java.nio.file.Files.delete(path);
            }
        }
    }

    private static void subtotal(BuildStorageReview.Destination destination, BuildStorageReview.Work work,
                                 long archive, long game, long expected) {
        var estimate = new BuildStorageReview.Estimate(work, destination, "", 1_000,
                true, archive, game, 500);
        if (BuildStorageReview.internalStageSubtotal(estimate) != expected)
            throw new AssertionError("Subtotal must only include overlapping temporary files: " + estimate);
    }

    private static void clean(boolean supported, Input input, Firmware firmware, Destination folder, long bytes,
                              Blocker expected) {
        Blocker actual = BuildPreflight.first(supported, input, firmware, folder, bytes);
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
