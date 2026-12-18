package dev.vitanative.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/** Binds newly built modules to their actual guest executable, metadata and linked runtime. */
final class BuildArchiveIdentity {
    static final String MARKER = "vita-native-build-identity.txt";

    static String legacy(Path app, String titleId) throws IOException {
        MessageDigest digest = sha256();
        stream(app.resolve("eboot.bin"), digest);
        Path metadata = app.resolve("sce_sys/param.sfo");
        if (Files.isRegularFile(metadata)) {
            try (var input = Files.newInputStream(metadata)) {
                byte[] sfo = StreamReads.read(input, 128 * 1024);
                if ("gp".equals(LibraryFiles.readSfoString(sfo, "CATEGORY"))) digest.update(sfo);
            }
        }
        return titleId + "/" + Base64.getEncoder().encodeToString(digest.digest());
    }

    static String current(Path app, Path executable, Path runtime, String titleId) throws IOException {
        if (!HostedBuild.validTitle(titleId)) throw new IOException("Invalid Vita title ID.");
        MessageDigest digest = sha256();
        digest.update(titleId.getBytes(StandardCharsets.US_ASCII));
        digest.update(fileHash(executable));
        Path metadata = app.resolve("sce_sys/param.sfo");
        boolean missing = Files.notExists(metadata);
        digest.update((byte) (missing ? 0 : 1));
        if (!missing) digest.update(fileHash(metadata));
        digest.update(fileHash(runtime));
        return "v2/" + titleId + "/" + Base64.getEncoder().encodeToString(digest.digest());
    }

    static void checkMarker(Path modules, String expected) throws IOException {
        try (var input = Files.newInputStream(modules.resolve(MARKER), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            byte[] exact = (expected + "\n").getBytes(StandardCharsets.US_ASCII);
            if (MessageDigest.isEqual(exact, StreamReads.read(input, exact.length + 1))) return;
        }
        throw new IOException("This build belongs to different game files or a different runtime. Build it again before exporting.");
    }

    private static byte[] fileHash(Path path) throws IOException {
        MessageDigest digest = sha256();
        stream(path, digest);
        return digest.digest();
    }

    private static void stream(Path path, MessageDigest digest) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        try (var input = Files.newInputStream(path)) {
            for (int count; (count = input.read(buffer)) != -1;) digest.update(buffer, 0, count);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
