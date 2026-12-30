package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;

/** Rebuilding code must not change, relocate or combine the title's existing runtime data. */
final class PreparedDataMatch {
    private PreparedDataMatch() {}

    private static final String STAMP = "app0.sha256";

    // Bind names and content, independent of traversal order. No paths leave the device.
    static byte[] fingerprint(Path root, PreparedBuildRequest.Checkpoint check) throws IOException {
        return fingerprint(root, Map.of(), check);
    }

    // Review only. Large assets were streamed into hashes instead of a second full copy.
    static byte[] fingerprint(Path root, Map<Path,String> streamed, PreparedBuildRequest.Checkpoint check) throws IOException {
        return fingerprintFiles(new java.util.TreeMap<>(inventory(root, streamed, check)), check);
    }

    // The pending proof binds every other entry, and is independently parsed/validated.
    static byte[] upgradeFingerprint(Path root, PreparedBuildRequest.Checkpoint check) throws IOException {
        var files = new java.util.TreeMap<>(inventory(root, check));
        files.remove(PreparedPlay.UPGRADE_PROOF);
        files.remove(PreparedPlay.CANDIDATE_PROOF);
        return fingerprintFiles(files, check);
    }

    private static byte[] fingerprintFiles(java.util.SortedMap<String,String> files, PreparedBuildRequest.Checkpoint check) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var entry : files.entrySet()) {
                check.check();
                for (String field : java.util.List.of(entry.getKey(), entry.getValue())) {
                    byte[] bytes = field.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                    digest.update(bytes);
                }
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    static void stamp(Path slot, byte[] fingerprint) throws IOException {
        Files.write(slot.resolve(STAMP), fingerprint, java.nio.file.StandardOpenOption.CREATE_NEW);
    }

    static boolean verifyData(Path slot, Path data, PreparedBuildRequest.Checkpoint check) throws IOException {
        return verifyStamp(slot.resolve(STAMP), data, check, "Game data");
    }

    // Game identity must survive a compiler/runtime upgrade. Compiler identity also
    // binds every selected startup module for checkpoint reuse.
    record InputIdentity(String game, String compiler) {}

    static InputIdentity gameIdentity(java.util.List<Path> arguments) throws IOException {
        String game = arguments.get(1).toString();
        var compiler = new StringBuilder(game);
        for (int i = 0; i + 1 < arguments.size(); i++) {
            if (!arguments.get(i).toString().equals("--module")) continue;
            String[] module = arguments.get(++i).toString().split("=", 3);
            if (module.length != 3) throw new IOException("Invalid startup module identity.");
            compiler.append('|').append(module[0]).append('=').append(module[1]);
        }
        return new InputIdentity(game, compiler.toString());
    }

    private static final String INPUT = "input.sha256";

    static void stampInput(Path attempt, Path slot, String executables) throws IOException {
        var bytes = PreparedCheckpoint.digest("prepared-input-v1", executables)
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        Path stamp = Files.write(attempt.resolve(INPUT), bytes, java.nio.file.StandardOpenOption.CREATE_NEW);
        Files.move(stamp, slot.resolve(INPUT), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    static boolean verifyInput(Path slot, String executables) throws IOException {
        return verifyInput(slot, new InputIdentity(executables, executables));
    }

    // Build 67 briefly stamped the full compiler identity. Accept that stamp
    // only on an exact match, never merely because a module selection changed.
    static boolean verifyInput(Path slot, InputIdentity identity) throws IOException {
        Path marker = slot.resolve(INPUT);
        if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return false;
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unreadable source checksum.");
        try (var stream = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
            var expected = PreparedCheckpoint.digest("prepared-input-v1", identity.game())
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            var legacy = PreparedCheckpoint.digest("prepared-input-v1", identity.compiler())
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            byte[] actual = StreamReads.read(stream, 65);
            if (!MessageDigest.isEqual(actual, expected) && !MessageDigest.isEqual(actual, legacy))
                throw new IOException("The original executable or module selection differs from this build.");
        }
        return true;
    }

    static void verifySlot(Path root, String title, boolean other, PreparedBuildRequest.Checkpoint check) throws IOException {
        Path slot = PreparedPlay.slot(root, other);
        verifyModules(slot, check);
        Path data = root.resolve("fs/app0");
        if (Files.isSymbolicLink(data)) data = BuildStorageReview.mountedGamePath(data, title);
        verifyData(slot, data, check);
    }

    static boolean verifyModules(Path slot, PreparedBuildRequest.Checkpoint check) throws IOException {
        return verifyStamp(slot.resolve("modules.sha256"), slot.resolve("modules"), check, "Compiled code");
    }

    private static boolean verifyStamp(Path marker, Path data, PreparedBuildRequest.Checkpoint check,
                                       String label) throws IOException {
        if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return false; // Older installations.
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS))
            throw new IOException(label + " checksum is unreadable.");
        try (var file = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
            byte[] expected = StreamReads.read(file, 33);
            if (expected.length != 32 || !MessageDigest.isEqual(expected, fingerprint(data, check)))
                throw new IOException(label + " is missing or differs from this build. Verify the source before rebuilding.");
        }
        return true;
    }

    static void requireSame(Path installed, Path staged, PreparedBuildRequest.Checkpoint check) throws IOException {
        if (!inventory(installed, check).equals(inventory(staged, check)))
            throw new IOException("The selected game data differs from the installed revision. Both were left unchanged.");
    }

    private static Map<String,String> inventory(Path root, PreparedBuildRequest.Checkpoint check) throws IOException {
        return inventory(root, Map.of(), check);
    }

    private static Map<String,String> inventory(Path root, Map<Path,String> streamed,
                                               PreparedBuildRequest.Checkpoint check) throws IOException {
        var result = new HashMap<String,String>();
        // PKG games can exceed the smaller plain folder/ZIP staging cap.
        long left = LicensedPkgInput.MAX_PACKAGE_BYTES;
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Rebuilding needs a local game data folder.");
        try (var paths = Files.walk(root, 18)) {
            var it = paths.iterator();
            byte[] block = new byte[65536];
            var hash = MessageDigest.getInstance("SHA-256");
            while (it.hasNext()) {
                check.check();
                Path file = it.next();
                String name = root.relativize(file).toString();
                if (result.size() > 8192 || root.relativize(file).getNameCount() >= 18)
                    throw new IOException("Game data is too large to compare.");
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    result.put(name, "dir");
                    continue;
                }
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("Linked or special game data cannot be compared.");
                String reviewed = streamed.get(file);
                if (reviewed != null) {
                    if (Files.size(file) != 0) throw new IOException("Review scratch changed.");
                    result.put(name, reviewed);
                    continue;
                }
                try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    for (int n; (n = in.read(block)) != -1;) {
                        check.check();
                        if (n == 0 || (left -= n) < 0) throw new IOException("Game data exceeds comparison limits.");
                        hash.update(block, 0, n);
                    }
                }
                result.put(name, java.util.Base64.getEncoder().encodeToString(hash.digest()));
            }
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        catch (java.io.UncheckedIOException e) { throw e.getCause(); }
        return result;
    }
}
