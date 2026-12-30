package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;

/** Upgrade a legacy/save-only title in place. Only app0 and the new prepared slot
 * are switched; the prior app0 (including any external link) is retained.
 * Caller holds the title/save lock. GameUpdate recovers an interrupted switch. */
final class LegacyPkgPublication {
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;
    static final String MARKER = "licensed-pkg", PLAIN = "plain-classic";
    private LegacyPkgPublication() {}
    private static boolean absent(Path p) { return Files.notExists(p, LOCAL); }
    private static void move(Path from, Path to) throws IOException {
        if (!absent(to)) throw new IOException("An existing game-data destination is occupied.");
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
    }
    private static String identity(Path p) throws IOException {
        if (absent(p)) return "absent";
        var a = Files.readAttributes(p, BasicFileAttributes.class, LOCAL);
        String key = a.fileKey() != null ? a.fileKey().toString() : a.creationTime().toString();
        return a.isSymbolicLink() ? "link:" + key + ":" + Files.readSymbolicLink(p)
                : key + ":" + (a.isDirectory() ? "dir" : "file");
    }
    static String reviewToken(Path root) {
        try {
            if (!Files.isDirectory(root, LOCAL) || !Files.isDirectory(root.getParent(), LOCAL)
                    || !absent(root.resolve(".update")) || PreparedPlay.ownsSlot(root)
                    || !absent(PreparedPlay.slot(root, true))) return null;
            Path fs = root.resolve("fs"), app0 = fs.resolve("app0");
            if (!absent(fs) && !Files.isDirectory(fs, LOCAL)) return null;
            if (!absent(app0) && !Files.isDirectory(app0, LOCAL) && !Files.isSymbolicLink(app0)) return null;
            return PreparedCheckpoint.digest("legacy-pkg-v1", identity(root), identity(fs), identity(app0));
        } catch (IOException | SecurityException invalid) { return null; }
    }
    static boolean matches(Path root, String reviewed) {
        return reviewed != null && reviewed.equals(reviewToken(root));
    }
    static boolean pending(Path root) {
        return Files.isRegularFile(root.resolve(".update").resolve(MARKER), LOCAL) || pendingPlain(root);
    }

    static boolean pendingPlain(Path root) {
        Path journal = root.resolve(".update");
        if (Files.isSymbolicLink(journal)) return true;
        return !absent(journal.resolve(PLAIN));
    }

    /** Exact installed edition, local mount and reviewed title identity. Unlike
     * generic licensed PKG review, a plain migration cannot select a new edition. */
    static String plainReviewToken(Path root, String title, String version) {
        try {
            boolean stock = HostedBuild.TITLE.equals(title);
            var classic = stock ? LegacyClassic.inspectStock(root, title, LegacyStockMigration.DATA_ID, HostedBuild.MODULE)
                    : LegacyClassic.inspect(root, title);
            if ((!stock && !PreparedBuildRequest.supportsTarget(title, false)) || !PreparedPlay.validVersion(version)
                    || !classic.dataAvailable() || stock && (!classic.compiledFiles() || !LegacyStockMigration.VERSION.equals(version))
                    || !Files.isDirectory(root.resolve("fs/app0"), LOCAL)
                    || !root.toRealPath().equals(root.getParent().toRealPath().resolve(title))
                    || !root.resolve("fs/app0").toRealPath().equals(root.toRealPath().resolve("fs/app0"))) return null;
            String old = reviewToken(root);
            if (old == null) return null;
            Path sfo = root.resolve("fs/app0/sce_sys/param.sfo");
            if (!Files.isDirectory(sfo.getParent(), LOCAL) || !Files.isRegularFile(sfo, LOCAL)
                    || Files.size(sfo) > 64 * 1024) return null;
            byte[] metadata;
            try (var input = Files.newInputStream(sfo, LOCAL)) {
                metadata = StreamReads.read(input, 64 * 1024 + 1);
            }
            Game game = BuildSourceInfo.identify(metadata);
            String category = LibraryFiles.readSfoString(metadata, "CATEGORY");
            if (metadata.length > 64 * 1024 || !title.equals(game.titleId()) || !version.equals(game.version())
                    || "gp".equals(category) || "ac".equals(category)) return null;
            if (stock && !LegacyStockMigration.exactOldMain(root)) return null;
            return PreparedCheckpoint.digest(stock ? "legacy-stock-plain-v1" : "legacy-plain-v1", old, title, version,
                    java.util.Base64.getEncoder().encodeToString(metadata),
                    identity(root.resolve("fs/app0.id")), identity(root.resolve("modules")));
        } catch (IOException | RuntimeException invalid) { return null; }
    }

    static boolean matchesPlain(Path root, String title, String version, String reviewed) {
        return reviewed != null && reviewed.equals(plainReviewToken(root, title, version));
    }

    private static byte[] markerBytes(Path mark, boolean plain) throws IOException {
        try (var in = Files.newInputStream(mark, LOCAL)) {
            return StreamReads.read(in, plain ? 68 : 2);
        }
    }

    private static String plainIdentity(Path original) throws IOException {
        return PreparedCheckpoint.digest("legacy-plain-original-v1", identity(original));
    }

    private static String plainMarker(byte[] bytes) {
        String marker = new String(bytes, java.nio.charset.StandardCharsets.US_ASCII);
        return marker.matches("1\\n[0-9a-f]{64}\\n") ? marker.substring(2, 66) : null;
    }

    /** Locate the one committed original plain migration backup. An interrupted
     * rollback leaves no previous-app0 in its retained journal. Never search outside
     * the local title root or infer a migration from a backup name alone. */
    static Path committedPlainOriginal(Path root) throws IOException {
        if (!Files.isDirectory(root, LOCAL) || !Files.isDirectory(root.getParent(), LOCAL)
                || !absent(root.resolve(".update"))) return null;
        Path found = null;
        try (var entries = Files.newDirectoryStream(root, "legacy-plain-backup-*")) {
            int count = 0;
            for (Path entry : entries) {
                if (++count > 128 || !entry.getFileName().toString().matches("legacy-plain-backup-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                        || !Files.isDirectory(entry, LOCAL)) return null;
                Path old = entry.resolve("previous-app0"), mark = entry.resolve(PLAIN);
                if (absent(old)) continue; // completed rollback, not the committed original
                if (found != null || !Files.isDirectory(old, LOCAL) || !Files.isRegularFile(mark, LOCAL)
                        || !absent(entry.resolve(MARKER)) || Files.size(mark) != 67
                        || !plainIdentity(old).equals(plainMarker(markerBytes(mark, true)))
                        || !old.toRealPath().equals(root.toRealPath().resolve(entry.getFileName()).resolve("previous-app0"))) return null;
                found = old;
            }
        }
        return found;
    }

    /** Bounded review of an interrupted journal. Expensive replacement verification
     * is done during recovery while the same title lock is held. */
    static String pendingPlainReview(Path root) {
        try {
            Path j = root.resolve(".update"), mark = j.resolve(PLAIN);
            if (!Files.isDirectory(root, LOCAL) || !Files.isDirectory(root.getParent(), LOCAL)
                    || !Files.isDirectory(j, LOCAL) || !Files.isRegularFile(mark, LOCAL)
                    || !absent(j.resolve(MARKER)) || Files.size(mark) > 67) return null;
            byte[] bytes = markerBytes(mark, true);
            if (bytes.length != 0 && plainMarker(bytes) == null) return null;
            return PreparedCheckpoint.digest("legacy-plain-recovery-v1", identity(root), identity(j),
                    identity(mark), java.util.Base64.getEncoder().encodeToString(bytes),
                    identity(root.resolve("fs")), identity(root.resolve("fs/app0")),
                    identity(j.resolve("previous-app0")), identity(j.resolve("interrupted-app0")),
                    identity(PreparedPlay.slot(root, false)),
                    String.valueOf(PreparedPlay.recordedEdition(root, root.getFileName().toString())));
        } catch (IOException | RuntimeException invalid) { return null; }
    }

    @FunctionalInterface interface Step { void after(String phase) throws IOException; }

    static void publish(Path root, Path ready, PreparedPlay.Edition edition, String reviewed) throws IOException {
        publish(root, ready, edition, reviewed, ignored -> {});
    }
    // Step seams leave a real journal for crash-recovery tests.
    static void publish(Path root, Path ready, PreparedPlay.Edition edition, String reviewed, Step step) throws IOException {
        publishInternal(root, ready, edition, reviewed, step, false);
    }

    static void publishPlain(Path root, Path ready, PreparedPlay.Edition edition, String reviewed,
                             PreparedBuildRequest.Checkpoint check) throws IOException {
        publishPlain(root, ready, edition, reviewed, check, ignored -> {});
    }

    static void publishPlain(Path root, Path ready, PreparedPlay.Edition edition, String reviewed,
                             PreparedBuildRequest.Checkpoint check, Step step) throws IOException {
        if (edition.compatibility() == null || !matchesPlain(root, edition.title(), edition.version(), reviewed))
            throw new IOException("The reviewed earlier title or revision changed.");
        Path slot = PreparedPlay.slot(ready, false), data = ready.resolve("fs/app0");
        if (!PreparedDataMatch.verifyModules(slot, check) || !PreparedDataMatch.verifyData(slot, data, check))
            throw new IOException("The reviewed replacement checksums are missing.");
        if (HostedBuild.TITLE.equals(edition.title())) verifyStockReplacement(slot, edition);
        check.check();
        if (!matchesPlain(root, edition.title(), edition.version(), reviewed))
            throw new IOException("The reviewed earlier title changed during verification.");
        publishInternal(root, ready, edition, reviewToken(root), step, true);
    }

    private static void verifyStockReplacement(Path slot, PreparedPlay.Edition edition) throws IOException {
        if (!PreparedDataMatch.verifyInput(slot, LegacyStockMigration.MAIN))
            throw new IOException("The replacement stock executable identity is missing.");
        PreparedPlay.verifyStartup(slot.resolve("modules"), edition,
                LegacyStockMigration.picks().stream().map(PlainStartupSelection.Pick::name).collect(StreamLists.immutable()));
    }

    private static void publishInternal(Path root, Path ready, PreparedPlay.Edition edition,
                                        String reviewed, Step step, boolean plain) throws IOException {
        if (!matches(root, reviewed) || !edition.title().equals(root.getFileName().toString())
                || !edition.equals(PreparedPlay.recordedEdition(ready, edition.title())))
            throw new IOException("The reviewed existing game or replacement changed.");
        Path oldFs = root.resolve("fs"), app0 = oldFs.resolve("app0");
        Path incoming = ready.resolve("fs/app0"), freshSlot = PreparedPlay.slot(ready, false);
        if (!Files.isDirectory(incoming, LOCAL)) throw new IOException("Replacement game data is missing.");
        PreparedPlay.verify(freshSlot.resolve("modules"), edition);
        boolean oldData = !absent(app0);
        if (plain && !Files.isDirectory(app0, LOCAL)) throw new IOException("Original local data changed.");
        Path journal = Files.createDirectory(root.resolve(".update"));
        // No old data is touched until the journal marker has been persisted.
        // A plain journal also binds the original directory across its atomic rename.
        try (var out = new java.io.FileOutputStream(journal.resolve(plain ? PLAIN : MARKER).toFile())) {
            if (plain) out.write(("1\n" + plainIdentity(app0) + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            else out.write(oldData ? 1 : 0);
            out.getFD().sync();
        }
        step.after("journal");
        if (absent(oldFs)) Files.createDirectory(oldFs);
        if (oldData) move(app0, journal.resolve("previous-app0"));
        step.after("previous");
        move(incoming, app0);
        step.after("data");
        // The prepared slot appearing is the commit point. Saves, settings, DLC,
        // trophies and legacy modules all remain in their original directories.
        move(freshSlot, PreparedPlay.slot(root, false));
        step.after("slot");
        recover(root, journal);
    }

    /** Under the title lock, finish a committed publication or restore the old app0.
     * Never delete a game, backup, original source, or save. */
    static void recover(Path root, Path journal) throws IOException {
        boolean plain = Files.isRegularFile(journal.resolve(PLAIN), LOCAL);
        String marker = plain ? PLAIN : MARKER;
        if (!Files.isDirectory(root, LOCAL) || !Files.isDirectory(journal, LOCAL)
                || !journal.equals(root.resolve(".update")) || !Files.isRegularFile(journal.resolve(marker), LOCAL)
                || !absent(journal.resolve(plain ? MARKER : PLAIN)) || Files.size(journal.resolve(marker)) > (plain ? 67 : 1))
            throw new IOException("The earlier-build journal needs review.");
        byte[] bytes = markerBytes(journal.resolve(marker), plain);
        // An empty marker means interrupted marker creation, before any files moved.
        if (bytes.length == 0) {
            try (var entries = Files.list(journal)) {
                if (entries.count() != 1) throw new IOException("Ambiguous PKG rebuild journal; files preserved.");
            }
            Files.delete(journal.resolve(marker));
            Files.delete(journal);
            return;
        }
        String originalIdentity = plain ? plainMarker(bytes) : null;
        if (plain ? originalIdentity == null : bytes.length != 1 || bytes[0] != 0 && bytes[0] != 1)
            throw new IOException("Unknown PKG rebuild journal; files preserved.");
        Path fs = root.resolve("fs"), current = fs.resolve("app0"), old = journal.resolve("previous-app0");
        if (!absent(fs) && !Files.isDirectory(fs, LOCAL) || plain && (!absent(old) && !Files.isDirectory(old, LOCAL)
                || !absent(current) && !Files.isDirectory(current, LOCAL)
                || !absent(journal.resolve("interrupted-app0")) && !Files.isDirectory(journal.resolve("interrupted-app0"), LOCAL)))
            throw new IOException("Game data location changed during recovery.");
        if (plain) {
            Path original = absent(old) ? current : old;
            if (!Files.isDirectory(original, LOCAL) || !originalIdentity.equals(plainIdentity(original))
                    || PreparedPlay.ownsSlot(root) && absent(old))
                throw new IOException("Original game-data identity changed; all files preserved.");
        }
        if (PreparedPlay.ownsSlot(root)) {
            var edition = PreparedPlay.recordedEdition(root, root.getFileName().toString());
            if (edition == null || !Files.isDirectory(current, LOCAL))
                throw new IOException("Replacement is not fully recorded; original data preserved.");
            Path slot = PreparedPlay.slot(root, false);
            PreparedPlay.verify(slot.resolve("modules"), edition);
            if (plain && (edition.compatibility() == null
                    || !PreparedDataMatch.verifyModules(slot, () -> {})
                    || !PreparedDataMatch.verifyData(slot, current, () -> {})))
                throw new IOException("Replacement checksums could not be verified; original data preserved.");
            if (plain && HostedBuild.TITLE.equals(edition.title())) verifyStockReplacement(slot, edition);
        } else if (plain || bytes[0] == 1) {
            if (!absent(old)) {
                if (!absent(current)) move(current, journal.resolve("interrupted-app0"));
                move(old, current);
            } else if (absent(current)) {
                throw new IOException("Original game data location is ambiguous; files preserved.");
            }
        } else if (!absent(current)) {
            move(current, journal.resolve("interrupted-app0"));
        }
        // The journal itself becomes a retained backup; no destructive cleanup.
        move(journal, root.resolve((plain ? "legacy-plain-backup-" : "legacy-pkg-backup-") + UUID.randomUUID()));
    }
}
