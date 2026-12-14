package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.function.LongConsumer;

/** Held under the title session lock. Never copy saves, trophies or DLC into staging. */
final class GameUpdate {
    private static final LinkOption[] LOCAL = {LinkOption.NOFOLLOW_LINKS};
    private final Path root, data, stage, previous, journal;
    private final String token;

    private GameUpdate(Path root, String token) throws IOException {
        this.root = root;
        this.token = UUID.fromString(token).toString();
        journal = root.resolve(".update");
        Path mount = root.resolve("fs/app0");
        boolean external = Files.isSymbolicLink(mount);
        data = external ? Files.readSymbolicLink(mount) : mount;
        if (!data.isAbsolute() || data.getParent() == null || !Files.isDirectory(data.getParent(), LOCAL)
                || external && (!root.getFileName().equals(data.getParent().getFileName())
                || !data.getFileName().toString().matches("app0(?:-[a-f0-9-]{36})?")
                || !data.getParent().toRealPath().equals(data.getParent())))
            throw new IOException("Reconnect the game drive to finish the update.");
        previous = data.resolveSibling(".previous-" + this.token);
        stage = data.resolveSibling(".upgrade-" + this.token);
    }

    static GameUpdate begin(Path root) throws IOException {
        GameUpdate job = new GameUpdate(root, UUID.randomUUID().toString());
        if (!Files.isDirectory(job.data, LOCAL)) throw new IOException("Reconnect the installed game data.");
        Files.createDirectory(job.journal);
        try (var out = new java.io.FileOutputStream(job.journal.resolve("id.tmp").toFile())) {
            out.write(job.token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            out.getFD().sync();
        }
        HostedBuild.move(job.journal.resolve("id.tmp"), job.journal.resolve("id"));
        return job;
    }

    Path copy(LongConsumer progress) throws IOException {
        Files.createDirectory(stage);
        var buffer = new byte[262144];
        long total = 0;
        try (var paths = Files.walk(data)) {
            var entries = paths.iterator();
            while (entries.hasNext()) {
                Path path = entries.next();
                if (path.equals(data)) continue;
                Path dest = stage.resolve(data.relativize(path));
                if (Files.isDirectory(path, LOCAL)) {
                    Files.createDirectory(dest);
                    continue;
                }
                if (!Files.isRegularFile(path, LOCAL)) throw new IOException("Unsupported link in installed game.");
                try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
                     var out = Files.newOutputStream(dest, StandardOpenOption.CREATE_NEW)) {
                    for (int n; (n = input.read(buffer)) != -1;) {
                        out.write(buffer, 0, n);
                        progress.accept(total += n);
                    }
                }
            }
        }
        return stage;
    }

    void install(Path module, Path stamp) throws IOException {
        Path modules = root.resolve("modules"), identity = root.resolve("fs/app0.id");
        // Each rename stays on its own volume. An incomplete swap restores all old entries.
        if (Files.exists(modules, LOCAL)) HostedBuild.move(modules, journal.resolve("modules"));
        else Files.createFile(journal.resolve("no-modules"));
        HostedBuild.move(identity, journal.resolve("stamp"));
        HostedBuild.move(data, previous);
        HostedBuild.move(stage, data);
        HostedBuild.move(module, modules);
        HostedBuild.move(stamp, identity);
        Files.createFile(journal.resolve("committed"));
    }

    static void recover(Path root) throws IOException {
        Path journal = root.resolve(".update");
        if (!Files.isDirectory(journal, LOCAL)) return;
        Path id = journal.resolve("id");
        if (!Files.exists(id)) {
            Files.deleteIfExists(journal.resolve("id.tmp"));
            Files.delete(journal);
            return;
        }
        var job = new GameUpdate(root, new String(Files.readAllBytes(id), java.nio.charset.StandardCharsets.US_ASCII));
        if (Files.exists(journal.resolve("committed"))) {
            if (!Files.isDirectory(job.data, LOCAL)) throw new IOException("Reconnect updated game storage.");
            HostedBuild.remove(job.previous);
            HostedBuild.remove(journal.resolve("modules"));
            Files.deleteIfExists(journal.resolve("stamp"));
        } else {
            if (!Files.isDirectory(job.previous, LOCAL) && !Files.isDirectory(job.data, LOCAL))
                throw new IOException("Reconnect the original game storage to restore the update.");
            if (Files.isDirectory(job.previous, LOCAL)) {
                if (Files.exists(job.data, LOCAL)) HostedBuild.move(job.data, job.stage);
                HostedBuild.move(job.previous, job.data);
            }
            if (Files.exists(journal.resolve("stamp"))) {
                Files.deleteIfExists(root.resolve("fs/app0.id"));
                HostedBuild.move(journal.resolve("stamp"), root.resolve("fs/app0.id"));
            }
            if (Files.exists(journal.resolve("modules")) || Files.exists(journal.resolve("no-modules")))
                HostedBuild.remove(root.resolve("modules"));
            if (Files.exists(journal.resolve("modules")))
                HostedBuild.move(journal.resolve("modules"), root.resolve("modules"));
        }
        HostedBuild.remove(job.stage);
        Files.deleteIfExists(journal.resolve("no-modules"));
        Files.deleteIfExists(journal.resolve("committed"));
        Files.delete(id);
        Files.delete(journal);
    }
}
