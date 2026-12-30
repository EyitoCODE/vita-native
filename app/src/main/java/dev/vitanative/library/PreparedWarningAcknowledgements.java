package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Tiny private, process-independent consent records. Reads never cache, scan
 * or write; failed/tampered records deny launch and never get overwritten. */
final class PreparedWarningAcknowledgements {
    private static final String DIRECTORY = "older-prepared-acknowledgements-v1";
    private static final int MAX_ENTRIES = 2048;
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;
    private PreparedWarningAcknowledgements() {}

    private static boolean valid(String key) { return key != null && key.matches("[0-9a-f]{64}"); }
    private static byte[] body(String key) { return ("1\n" + key + "\n").getBytes(StandardCharsets.US_ASCII); }

    static boolean contains(Path files, String key) {
        if (!valid(key)) return false;
        try {
            Path dir = files.resolve(DIRECTORY), record = dir.resolve(key);
            if (!Files.isDirectory(files, LOCAL) || !Files.isDirectory(dir, LOCAL)
                    || !Files.isRegularFile(record, LOCAL) || Files.size(record) != 67) return false;
            try (var input = Files.newInputStream(record, LOCAL)) {
                return Arrays.equals(body(key), StreamReads.read(input, 68));
            }
        } catch (IOException | RuntimeException unavailable) { return false; }
    }

    /** Verified library UI is the only writer. Existing records stay intact.
     * Same-directory atomic rename prevents partial records across processes.
     * A lost write on power failure merely requires reconfirmation. */
    static boolean record(Path files, String key) {
        if (!valid(key) || !Files.isDirectory(files, LOCAL)) return false;
        Path dir = files.resolve(DIRECTORY), dest = dir.resolve(key), temporary = null;
        try {
            try { Files.createDirectory(dir); }
            catch (java.nio.file.FileAlreadyExistsException existing) { /* never replace */ }
            if (!Files.isDirectory(dir, LOCAL)) return false;
            // Serialize the bounded inventory and publish operation without using
            // app-private SharedPreferences cache in either process.
            try (var channel = FileChannel.open(dir.resolve(".write.lock"), StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE, LOCAL); var lock = channel.tryLock()) {
                if (lock == null) return false;
                if (!Files.notExists(dest, LOCAL)) return contains(files, key);
                try (var entries = Files.list(dir)) {
                    if (entries.limit(MAX_ENTRIES).count() >= MAX_ENTRIES) return false;
                }
                temporary = Files.createTempFile(dir, ".pending-", ".part");
                try (var output = FileChannel.open(temporary, StandardOpenOption.WRITE, LOCAL)) {
                    ByteBuffer bytes = ByteBuffer.wrap(body(key));
                    while (bytes.hasRemaining()) output.write(bytes);
                    output.force(true);
                }
                if (!Files.notExists(dest, LOCAL)) return contains(files, key);
                Files.move(temporary, dest, StandardCopyOption.ATOMIC_MOVE);
                temporary = null;
                return contains(files, key);
            }
        } catch (IOException | RuntimeException unavailable) { return false; }
        finally {
            if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) {}
        }
    }
}
