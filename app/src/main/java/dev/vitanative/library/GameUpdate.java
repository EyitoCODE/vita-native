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

    enum InstallStep {
        MODULES_WITHDRAWN, STAMP_WITHDRAWN, DATA_WITHDRAWN, DATA_INSTALLED,
        MODULES_INSTALLED, STAMP_INSTALLED, COMMITTED
    }

    @FunctionalInterface
    interface InstallCheckpoint { void after(InstallStep step) throws IOException; }

    void install(Path module, Path stamp) throws IOException {
        install(module, stamp, ignored -> {});
    }

    // Test seam: an exception leaves the real journal as-is for the next recovery.
    void install(Path module, Path stamp, InstallCheckpoint checkpoint) throws IOException {
        Path modules = root.resolve("modules"), identity = root.resolve("fs/app0.id");
        // Each rename stays on its own volume. An incomplete swap restores all old entries.
        if (Files.exists(modules, LOCAL)) HostedBuild.move(modules, journal.resolve("modules"));
        else Files.createFile(journal.resolve("no-modules"));
        checkpoint.after(InstallStep.MODULES_WITHDRAWN);
        HostedBuild.move(identity, journal.resolve("stamp"));
        checkpoint.after(InstallStep.STAMP_WITHDRAWN);
        HostedBuild.move(data, previous);
        checkpoint.after(InstallStep.DATA_WITHDRAWN);
        HostedBuild.move(stage, data);
        checkpoint.after(InstallStep.DATA_INSTALLED);
        HostedBuild.move(module, modules);
        checkpoint.after(InstallStep.MODULES_INSTALLED);
        HostedBuild.move(stamp, identity);
        checkpoint.after(InstallStep.STAMP_INSTALLED);
        Files.createFile(journal.resolve("committed"));
        checkpoint.after(InstallStep.COMMITTED);
    }

    enum RecoveryStep {
        COMMITTED_DATA_DISCARDED, COMMITTED_MODULES_DISCARDED, COMMITTED_STAMP_DISCARDED,
        NEW_DATA_WITHDRAWN, OLD_DATA_RESTORED, NEW_STAMP_DISCARDED, OLD_STAMP_RESTORED,
        NEW_MODULES_DISCARDED, OLD_MODULES_RESTORED, STAGE_DISCARDED,
        NO_MODULES_MARKER_DISCARDED, COMMIT_MARKER_DISCARDED, ID_DISCARDED
    }

    @FunctionalInterface
    interface RecoveryCheckpoint { void after(RecoveryStep step) throws IOException; }

    /** Recompile settings against the same installed app0. The old ready
     * modules stay playable until a complete replacement is checked, and
     * share the existing title recovery journal/lock. */
    static void replaceModules(Path root,Path staged) throws IOException {
        Path modules=root.resolve("modules"),journal=root.resolve(".update");
        if(!Files.isDirectory(modules,LOCAL)||!Files.isDirectory(staged,LOCAL))
            throw new IOException("The reviewed compiled build is unavailable.");
        Files.createDirectory(journal);
        Files.createFile(journal.resolve("modules-only"));
        try {
            HostedBuild.move(modules,journal.resolve("modules"));
            HostedBuild.move(staged,modules);
            Files.createFile(journal.resolve("committed"));
        }finally{recover(root);}
    }

    private static void recoverModulesOnly(Path root,Path journal)throws IOException {
        Path modules=root.resolve("modules"),old=journal.resolve("modules"),discard=journal.resolve("new-modules");
        if(Files.exists(journal.resolve("committed"),LOCAL)&&Files.isDirectory(modules,LOCAL)){
            // Only after verified publication may the previous compiled
            // modules be retired; the installed app0 and saves are untouched.
            HostedBuild.remove(old);
        }else if(Files.isDirectory(old,LOCAL)){
            if(Files.exists(modules,LOCAL))HostedBuild.move(modules,discard);
            HostedBuild.move(old,modules);
        }else if(!Files.isDirectory(modules,LOCAL)){
            throw new IOException("Finish the pending module rebuild recovery.");
        }
        HostedBuild.remove(discard);
        Files.deleteIfExists(journal.resolve("committed"));
        Files.deleteIfExists(journal.resolve("modules-only"));
        Files.delete(journal);
    }

    static void recover(Path root) throws IOException {
        recover(root, ignored -> {});
    }

    static void recover(Path root, RecoveryCheckpoint checkpoint) throws IOException {
        Path journal = root.resolve(".update");
        if (!Files.isDirectory(journal, LOCAL)) return;
        if (LegacyPkgPublication.pending(root)) {
            LegacyPkgPublication.recover(root, journal);
            return;
        }
        if(Files.isRegularFile(journal.resolve("modules-only"),LOCAL)){
            recoverModulesOnly(root,journal);
            return;
        }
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
            checkpoint.after(RecoveryStep.COMMITTED_DATA_DISCARDED);
            HostedBuild.remove(journal.resolve("modules"));
            checkpoint.after(RecoveryStep.COMMITTED_MODULES_DISCARDED);
            Files.deleteIfExists(journal.resolve("stamp"));
            checkpoint.after(RecoveryStep.COMMITTED_STAMP_DISCARDED);
        } else {
            if (!Files.isDirectory(job.previous, LOCAL) && !Files.isDirectory(job.data, LOCAL))
                throw new IOException("Reconnect the original game storage to restore the update.");
            if (Files.isDirectory(job.previous, LOCAL)) {
                if (Files.exists(job.data, LOCAL)) {
                    HostedBuild.move(job.data, job.stage);
                    checkpoint.after(RecoveryStep.NEW_DATA_WITHDRAWN);
                }
                HostedBuild.move(job.previous, job.data);
                checkpoint.after(RecoveryStep.OLD_DATA_RESTORED);
            }
            if (Files.exists(journal.resolve("stamp"))) {
                Files.deleteIfExists(root.resolve("fs/app0.id"));
                checkpoint.after(RecoveryStep.NEW_STAMP_DISCARDED);
                HostedBuild.move(journal.resolve("stamp"), root.resolve("fs/app0.id"));
                checkpoint.after(RecoveryStep.OLD_STAMP_RESTORED);
            }
            if (Files.exists(journal.resolve("modules")) || Files.exists(journal.resolve("no-modules"))) {
                HostedBuild.remove(root.resolve("modules"));
                checkpoint.after(RecoveryStep.NEW_MODULES_DISCARDED);
            }
            if (Files.exists(journal.resolve("modules"))) {
                HostedBuild.move(journal.resolve("modules"), root.resolve("modules"));
                checkpoint.after(RecoveryStep.OLD_MODULES_RESTORED);
            }
        }
        HostedBuild.remove(job.stage);
        checkpoint.after(RecoveryStep.STAGE_DISCARDED);
        Files.deleteIfExists(journal.resolve("no-modules"));
        checkpoint.after(RecoveryStep.NO_MODULES_MARKER_DISCARDED);
        Files.deleteIfExists(journal.resolve("committed"));
        checkpoint.after(RecoveryStep.COMMIT_MARKER_DISCARDED);
        Files.delete(id);
        checkpoint.after(RecoveryStep.ID_DISCARDED);
        Files.delete(journal);
    }
}
