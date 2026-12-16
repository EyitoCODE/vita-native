package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Existing local profile location; never creates a title, mounts trophies, or changes default migration. */
final class SetupTrophyTarget {
    static <T> T unique(java.util.List<T> candidates) {
        return candidates.size() == 1 ? candidates.get(0) : null;
    }

    static boolean matchesTitle(String expected, byte[] sfo, java.util.function.Function<byte[], String> title) {
        return sfo.length <= 65536 && expected != null && expected.matches("PCS[A-I][0-9]{5}")
                && expected.equals(title.apply(sfo));
    }
    /** Make only the private ordinary title lock/data parent, not app0, modules, or an installed marker. */
    static Path ensureTrophyOnlyRoot(Path appFiles, String title) throws IOException {
        if (title == null || !title.matches("PCS[A-I][0-9]{5}")) throw new IOException("Invalid title.");
        Path games = directory(appFiles.toRealPath(), "games");
        Path root = directory(games, title);
        if (Files.isSymbolicLink(root.resolve("save.lock")) ||
                Files.exists(root.resolve(".update"), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Title is busy.");
        directory(root, "fs");
        return root;
    }

    private static Path directory(Path parent, String name) throws IOException {
        Path path = parent.resolve(name);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            try { Files.createDirectory(path); } catch (java.nio.file.FileAlreadyExistsException raced) { /* check below */ }
        }
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unexpected private title path.");
        return path;
    }

    static Path destination(Path fs, String profile, String set) throws IOException {
        var local = LinkOption.NOFOLLOW_LINKS;
        if (!profile.matches("default|[0-9a-f-]{36}") || !set.matches(Vita3kTrophyMerge.SET))
            throw new IOException("Invalid setup trophy scope.");
        if (!Files.isDirectory(fs, local)) throw new IOException("Waiting for an installed local title.");
        Path dir = fs.resolve("trophy-" + profile), legacy = fs.resolve("trophy");
        if ("default".equals(profile) && Files.isDirectory(legacy, local)) {
            if (Files.exists(dir, local)) throw new IOException("Two default trophy locations were preserved.");
            dir = legacy;
        }
        if (Files.exists(dir, local) && !Files.isDirectory(dir, local)) throw new IOException("Invalid trophy folder.");
        return dir.resolve(set + ".dat");
    }
}
