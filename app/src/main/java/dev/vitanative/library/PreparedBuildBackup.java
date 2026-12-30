package dev.vitanative.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import javax.crypto.Mac;

/** Manual module-only backups for the same installation. Never accepts an external launch identity. */
final class PreparedBuildBackup {
    private static final LinkOption NO_LINK = LinkOption.NOFOLLOW_LINKS;

    private PreparedBuildBackup() {}

    private static String marker(Path path) throws IOException {
        if (Files.notExists(path, NO_LINK)) return "-";
        if (!Files.isRegularFile(path, NO_LINK)) throw new IOException("Unreadable build checksum.");
        try (var in = Files.newInputStream(path, NO_LINK)) {
            byte[] digest = StreamReads.read(in, 33);
            if (digest.length != 32) throw new IOException("Invalid build checksum.");
            return Base64.getEncoder().encodeToString(digest);
        }
    }

    /** Compatibility preflight for the transfer UI only; a launch-only prior is not a
     * restorable build. Missing module files are intentionally not part of this check.
     * The locked worker still validates the edition, review and archive independently. */
    static boolean transferEligible(Path root, PreparedPlay.Edition edition, long updated, String compatibility) {
        return edition != null && PreparedPlay.validSelector(root)
                && edition.equals(PreparedPlay.recordedEdition(root, edition.title()))
                && PreparedPlay.matchesInstall(edition, updated, compatibility);
    }

    // This snapshot is also checked under the title lock after the Android picker returns.
    static String review(Path root, PreparedPlay.Edition edition, boolean restore) throws IOException {
        if (!PreparedPlay.validSelector(root) || edition == null || !edition.equals(PreparedPlay.recordedEdition(root, edition.title())))
            throw new IOException("The active prepared edition changed.");
        Path slot = PreparedPlay.slot(root, false);
        var code = marker(slot.resolve("modules.sha256"));
        if (restore) {
            if (code.equals("-") || !Files.notExists(slot.resolve("modules"), NO_LINK))
                throw new IOException("Restore requires the original checksum and an empty module location.");
        } else PreparedPlay.verify(slot.resolve("modules"), edition);
        return PreparedCheckpoint.digest("review", edition.toString(), slot.getFileName().toString(),
                Boolean.toString(restore), code, marker(slot.resolve("app0.sha256")));
    }

    private static void check() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Build transfer interrupted.");
    }

    static String identity(Path root, PreparedPlay.Edition edition, boolean restore) throws IOException {
        review(root, edition, restore);
        Path slot = PreparedPlay.slot(root, false);
        String dataHash = "-";
        if (Files.exists(slot.resolve("requires-app0"), NO_LINK)) {
            Path data = root.resolve("fs/app0");
            if (Files.isSymbolicLink(data)) data = BuildStorageReview.mountedGamePath(data, edition.title());
            dataHash = Base64.getEncoder().encodeToString(PreparedDataMatch.fingerprint(data, PreparedBuildBackup::check));
            var stored = marker(slot.resolve("app0.sha256"));
            if (!stored.equals("-") && !stored.equals(dataHash))
                throw new IOException("Installed game data differs from the prepared build.");
        }
        if (!restore && !PreparedDataMatch.verifyModules(slot, PreparedBuildBackup::check)) {
            // Older installations have no module stamp. Record their current, structurally
            // checked bytes as the restore target. Never overwrite an existing checksum.
            byte[] hash = PreparedDataMatch.fingerprint(slot.resolve("modules"), PreparedBuildBackup::check);
            Path pending = Files.createTempFile(slot, ".checksum-", ".tmp");
            try {
                Files.write(pending, hash, StandardOpenOption.WRITE);
                Files.move(pending, slot.resolve("modules.sha256"));
            } finally { Files.deleteIfExists(pending); }
        }
        String code = marker(slot.resolve("modules.sha256"));
        if (code.equals("-")) throw new IOException("The compiled checksum is missing.");
        return "prepared-v1/" + PreparedCheckpoint.digest(edition.title(), edition.version(),
                Long.toString(edition.packageUpdated()), String.valueOf(edition.compatibility()), dataHash, code);
    }

    /** Caller holds the title lock. Only the freshly created private scratch tree is disposable. */
    static void restore(InputStream source, Path root, PreparedPlay.Edition edition, String identity,
                        Mac mac, PreparedBuildRequest.Checkpoint current) throws IOException {
        Path slot = PreparedPlay.slot(root, false);
        String reviewed = review(root, edition, true);
        Path work = Files.createTempDirectory(slot, ".backup-read-");
        try {
            Path modules = Files.createDirectory(work.resolve("modules"));
            long free = Math.max(0, work.toFile().getUsableSpace() - (512L << 20));
            HostedBuildArchive.readPrepared(source, modules, identity, mac, free);
            PreparedPlay.verify(modules, edition);
            String actual = Base64.getEncoder().encodeToString(PreparedDataMatch.fingerprint(modules, PreparedBuildBackup::check));
            if (!actual.equals(marker(slot.resolve("modules.sha256"))))
                throw new IOException("This backup does not match the original compiled files.");
            current.check();
            if (!reviewed.equals(review(root, edition, true))) throw new IOException("The prepared slot changed.");
            // A same-filesystem move with no replace option protects newly occupied destinations.
            Files.move(modules, slot.resolve("modules"));
        } finally { BuildWorkspaceFiles.remove(work); }
    }
}
