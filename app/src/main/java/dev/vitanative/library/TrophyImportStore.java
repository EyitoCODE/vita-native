package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Caller holds the native title lock; only an explicitly reviewed exact file can be replaced. */
final class TrophyImportStore {
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;

    static byte[] read(Path path) throws IOException {
        if (Files.notExists(path, LOCAL)) return null;
        if (!Files.isRegularFile(path, LOCAL)) throw new IOException("Existing trophy data was preserved.");
        try (var source = Files.newInputStream(path, LOCAL)) {
            return StreamReads.read(source, Vita3kTrophyMerge.NATIVE_BYTES + 1);
        }
    }

    static void commit(Path target, byte[] reviewed, Vita3kTrophyMerge.Merge merged, Checkpoint check)
            throws IOException {
        if (!Arrays.equals(reviewed, read(target))) throw new IOException("Local trophies changed. Review the import again.");
        if (!merged.changed()) return;
        check.check();
        Path folder = target.getParent();
        if (Files.notExists(folder, LOCAL)) Files.createDirectory(folder);
        if (!Files.isDirectory(folder, LOCAL)) throw new IOException("The local trophy folder is unavailable.");
        Path temporary = Files.createTempFile(folder, ".import-trophies-", ".tmp");
        try {
            try (var output = FileChannel.open(temporary, StandardOpenOption.WRITE, LOCAL)) {
                ByteBuffer buffer = ByteBuffer.wrap(merged.nativeBytes());
                while (buffer.hasRemaining()) output.write(buffer);
                output.force(true);
            }
            check.check();
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    interface Checkpoint { void check() throws IOException; }
}
