package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Publishes an already verified APK before changing the durable cache pointer. */
final class UpdateCachePublication {
    @FunctionalInterface
    interface PersistPointer { boolean run(); }

    static void publish(Path pending, Path verified, Path previous, PersistPointer persist) throws IOException {
        Files.move(pending, verified, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        if (!persist.run()) throw new IOException("Could not record the downloaded update.");
        // The durable pointer now names verified. Cleanup failure does not invalidate it.
        if (previous != null && !previous.equals(verified)) previous.toFile().delete();
    }
}
