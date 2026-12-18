package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

/** Synthetic APK bytes and a persisted pointer; no Android installer or feed. */
public final class UpdateCachePublicationTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("vn-update-cache-");
        Path previous = root.resolve("old.apk");
        Path verified = root.resolve("new.apk");
        Path pending = root.resolve("pending.apk");
        var pointer = new AtomicReference<>(previous);
        try {
            Files.writeString(previous, "old");
            try {
                UpdateCachePublication.publish(pending, verified, previous, () -> {
                    throw new AssertionError("Pointer written before APK publication");
                });
                throw new AssertionError("Missing staged APK accepted");
            } catch (IOException expected) { }
            Files.writeString(pending, "new");
            try {
                UpdateCachePublication.publish(pending, verified, previous, () -> false);
                throw new AssertionError("Failed pointer commit reported success");
            } catch (IOException expected) {
                if (!expected.getMessage().contains("record")) throw expected;
                expect(pointer.get(), "old");
                expect(verified, "new");
            }
            Files.writeString(pending, "new");
            UpdateCachePublication.publish(pending, verified, previous, () -> {
                if (!Files.isRegularFile(previous) || !Files.isRegularFile(verified))
                    throw new AssertionError("A verified APK was missing at the pointer switch");
                pointer.set(verified);
                return true;
            });
            expect(pointer.get(), "new");
            if (Files.exists(previous)) throw new AssertionError("Retired APK not cleaned up");
            Files.writeString(pending, "new");
            UpdateCachePublication.publish(pending, verified, verified, () -> true);
            expect(verified, "new");
            System.out.println("Update cache: failed move, failed commit, successful switch and same digest passed");
        } finally {
            for (Path path : new Path[]{pending, verified, previous, root}) Files.deleteIfExists(path);
        }
    }

    private static void expect(Path path, String value) throws IOException {
        if (!value.equals(Files.readString(path))) throw new AssertionError("Incorrect cached bytes");
    }
}
