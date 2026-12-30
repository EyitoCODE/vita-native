package dev.vitanative.library;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/** App-private evidence scoped to the latest stock runtime launch. */
public final class RuntimeFirstStop {
    private static final String MARKER = "runtime-launch.id";
    private static final int RECORD_LIMIT = 192;

    private RuntimeFirstStop() {}

    /** Call once when a stock launch starts; do not reuse an identifier on failure. */
    public static String begin(File files, String title) throws IOException {
        if ("PCSE00293".equals(title)) return null; // Its engine diagnostics are separate.
        Path dir = directory(files, title);
        Path marker = dir.resolve(MARKER);
        // Fail closed if writing the replacement is interrupted.
        Files.deleteIfExists(marker);
        String id = UUID.randomUUID().toString().replace("-", "");
        Path pending = Files.createTempFile(dir, ".runtime-launch-", ".tmp");
        try {
            Files.write(pending, (id + "\n").getBytes(StandardCharsets.US_ASCII));
            Files.move(pending, marker, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
        return id;
    }

    static String read(File files, String title) throws IOException {
        Path dir = directory(files, title);
        Path marker = dir.resolve(MARKER);
        Path record = dir.resolve("runtime-first-stop.log");
        String id = bounded(marker, 33);
        if (!id.matches("[0-9a-f]{32}\\n")) throw unavailable();
        id = id.strip();
        String line = bounded(record, RECORD_LIMIT);
        if (!line.matches(title + " pid=[1-9][0-9]{0,9} time=[1-9][0-9]{0,11}"
                + " (missing-call|unsupported-instruction)"
                + " pc=0x[0-9a-f]{8} thumb_bit=[01] lr=0x[0-9a-f]{8} launch=" + id + "\\n")
                || !bounded(marker, 33).equals(id + "\n")) throw unavailable();
        return line.substring(0, line.lastIndexOf(" launch="));
    }

    private static Path directory(File files, String title) throws IOException {
        if (title == null || !title.matches("PCS[A-I][0-9]{5}") || "PCSE00293".equals(title))
            throw unavailable();
        Path games = files.toPath().resolve("games");
        Path game = games.resolve(title);
        if (!Files.isDirectory(games, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(game, LinkOption.NOFOLLOW_LINKS)) throw unavailable();
        return game;
    }

    private static String bounded(Path path, int limit) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw unavailable();
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = StreamReads.read(in, limit + 1);
            if (bytes.length > limit) throw unavailable();
            return new String(bytes, StandardCharsets.US_ASCII);
        }
    }

    private static IOException unavailable() {
        return new IOException("No readable runtime fault has been recorded for the latest launch.");
    }
}
