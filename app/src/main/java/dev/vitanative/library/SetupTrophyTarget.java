package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Existing local profile location; never creates a title, mounts trophies, or changes default migration. */
final class SetupTrophyTarget {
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
