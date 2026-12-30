package dev.vitanative.library;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** Optional, bounded fallback for a successfully decoded installed icon.
 * One app-cache file per exact title ID; its header binds the revision.
 * Never stores a custom/online cover or authorizes a game launch. */
final class CatalogInstalledIconCache {
    private static final LinkOption NO_LINK = LinkOption.NOFOLLOW_LINKS;
    private static final int MAGIC = 0x56494331; // VIC1
    static final int MAX_BYTES = CatalogIconCache.MAX_ENCODED;
    private static final int MAX_ENTRIES = 256;
    private static final long MAX_TOTAL_BYTES = 64L << 20;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

    private CatalogInstalledIconCache() {}

    static boolean png(byte[] bytes) {
        if (bytes == null || bytes.length < PNG.length) return false;
        for (int i = 0; i < PNG.length; i++) if (bytes[i] != PNG[i]) return false;
        return true;
    }

    private static Path file(Path directory, Game game) {
        if (!HostedBuild.validTitle(game.titleId()) || !PreparedPlay.validVersion(game.version()))
            return null;
        return directory.resolve(game.titleId() + "-embedded-icon-v1.bin");
    }

    private static byte[] digest(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static byte[] read(Path directory, Game game) throws IOException {
        Path file = file(directory, game);
        if (file == null || !Files.isDirectory(directory, NO_LINK)
                || !Files.isRegularFile(file, NO_LINK) || Files.size(file) > MAX_BYTES + 256) return null;
        try (var input = new DataInputStream(Files.newInputStream(file, NO_LINK))) {
            if (input.readInt() != MAGIC || !game.titleId().equals(input.readUTF())
                    || !game.version().equals(input.readUTF())) return null;
            int size = input.readInt();
            if (size < PNG.length || size > MAX_BYTES) return null;
            byte[] hash = new byte[32], bytes = new byte[size];
            input.readFully(hash);
            input.readFully(bytes);
            return input.read() == -1 && png(bytes) && MessageDigest.isEqual(hash, digest(bytes)) ? bytes : null;
        } catch (IOException invalidCache) {
            // A torn/corrupt cache is never an art source; a fresh verified
            // installed icon can replace it during the current scan.
            return null;
        }
    }

    static void remember(Path directory, Game game, byte[] bytes) throws IOException {
        remember(directory, game, bytes, MAX_ENTRIES, MAX_TOTAL_BYTES);
    }

    /** Admission only, no eviction. Catalog scans use the launcher process;
     * serialize changed writes within that process. Check only the exact
     * cache-owned namespace; never count, alter or delete manual art. */
    static synchronized void remember(Path directory, Game game, byte[] bytes,
                                      int entryLimit, long byteLimit) throws IOException {
        Path file = file(directory, game);
        if (file == null || !png(bytes) || bytes.length > MAX_BYTES
                || !Files.isDirectory(directory, NO_LINK) || Files.isSymbolicLink(file)) return;
        if (Arrays.equals(bytes, read(directory, game))) return;
        if (!admits(directory, file, bytes.length + 256L, entryLimit, byteLimit)) return;
        Path staged = Files.createTempFile(directory, "vn-embedded-icon-", ".tmp");
        try {
            try (var out = new DataOutputStream(Files.newOutputStream(staged, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING, NO_LINK))) {
                out.writeInt(MAGIC);
                out.writeUTF(game.titleId());
                out.writeUTF(game.version());
                out.writeInt(bytes.length);
                out.write(digest(bytes));
                out.write(bytes);
            }
            // Optional cache only. If the filesystem cannot replace atomically,
            // reject the write: existing verified data stays intact.
            try { Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unavailable) { /* Keep old cache. */ }
        } finally {
            Files.deleteIfExists(staged); // this call owns only its unique temporary file
        }
    }

    private static boolean admits(Path directory, Path replacing, long encodedUpper,
                                  int entryLimit, long byteLimit) throws IOException {
        if (entryLimit < 1 || byteLimit < encodedUpper) return false;
        int count = 1; // proposed new or replacement file
        long total = encodedUpper;
        try (var files = Files.newDirectoryStream(directory, "PCS*-embedded-icon-v1.bin")) {
            for (Path owned : files) {
                if (!owned.getFileName().toString().matches("PCS[A-I][0-9]{5}-embedded-icon-v1[.]bin")) continue;
                if (!Files.isRegularFile(owned, NO_LINK)) return false;
                if (owned.equals(replacing)) continue;
                if (++count > entryLimit) return false;
                long size = Files.size(owned);
                if (size < 0 || size > byteLimit - total) return false;
                total += size;
            }
        }
        return true;
    }
}
