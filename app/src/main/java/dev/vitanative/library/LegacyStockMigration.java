package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;

/** Narrow public-v0.12 stock migration contract. These are historical metadata
 * and plain input hashes, never old module launch authority or a decryption path. */
final class LegacyStockMigration {
    static final String DATA_ID = "2e356e127299753aca3521faf66a0c0b";
    static final long DATA_BYTES = 477228096L;
    static final String VERSION = "01.00";
    static final String MAIN = "0302e49c64eaf0cff6fe1e0e1c0b2e73dd839ac43c28751c5532dc513e36b05a";
    static final long MAIN_BYTES = 2810836L;
    private static final LinkOption LOCAL = LinkOption.NOFOLLOW_LINKS;
    private static final List<PlainStartupSelection.Row> ROWS = List.of(
            row("libc", PlainStartupSelection.Origin.GAME, "3689dad1a200c53abb5b946dd5007768dfdf20555a05660ce7050553168f1058"),
            row("libgxm_es4", PlainStartupSelection.Origin.FIRMWARE, "2af77400b18f6b2b29989ad52c9503ef1542cf1e19c977ed2c852faafeabd293"),
            row("libgpu_es4", PlainStartupSelection.Origin.FIRMWARE, "30ca3f547edfa5e26eb9600c2645fbb922497b1fd48803106554bd74cac11843"),
            row("libfios2", PlainStartupSelection.Origin.GAME, "a469bbf1999a647de28dd155cfbfd29b5b0dbbee9992e971ee83f4d5b3f67f7c"));
    private LegacyStockMigration() {}

    private static PlainStartupSelection.Row row(String name, PlainStartupSelection.Origin origin, String sha) {
        return new PlainStartupSelection.Row(new PlainStartupSelection.Pick(name, origin), sha);
    }
    static List<PlainStartupSelection.Pick> picks() { return ROWS.stream().map(PlainStartupSelection.Row::pick).collect(StreamLists.immutable()); }
    static boolean exactSelection(PlainStartupSelection.Selection selection) {
        return selection != null && MAIN.equals(selection.mainSha256()) && ROWS.equals(selection.rows());
    }
    static PlainStartupSelection.Selection select(PlainStartupSelection.Inventory inventory) throws IOException {
        var selection = inventory.select(picks());
        if (!exactSelection(selection)) throw new IOException("The original stock executable or startup modules do not match the supported edition.");
        return selection;
    }

    // The old stock importer permits its already-plain eboot.bin.elf sidecar.
    // A raw wrapper is never decoded here; only one exact existing plain file is read.
    static Path oldPlainMain(Path root) throws IOException {
        Path app0 = root.resolve("fs/app0");
        if (!Files.isDirectory(app0, LOCAL) || !app0.toRealPath().equals(root.toRealPath().resolve("fs/app0"))) return null;
        return plainMain(app0);
    }
    private static Path plainMain(Path app0) throws IOException {
        if (!Files.isDirectory(app0, LOCAL)) return null;
        Path sidecar = app0.resolve("eboot.bin.elf"), main = app0.resolve("eboot.bin");
        Path selected = Files.notExists(sidecar, LOCAL) ? main : sidecar;
        return Files.isRegularFile(selected, LOCAL) && Files.size(selected) == MAIN_BYTES ? selected : null;
    }
    static boolean exactOldMain(Path root) throws IOException {
        return exactMain(oldPlainMain(root));
    }
    private static boolean exactMain(Path main) throws IOException {
        if (main == null) return false;
        PreparedBuildRequest.validateStagedElf(main);
        // Exact bounded input extent before and during hashing; never follow a link.
        try (var input = Files.newInputStream(main, LOCAL)) {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            long count = 0;
            for (int n; (n = input.read(buffer)) != -1;) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                if (n > MAIN_BYTES - count) return false;
                hash.update(buffer, 0, n); count += n;
            }
            return count == MAIN_BYTES && MAIN.equals(String.format(java.util.Locale.ROOT,"%064x", new java.math.BigInteger(1,hash.digest())));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static boolean originalStockModules(Path root) throws IOException {
        Path modules = root.resolve("modules");
        if (!Files.isDirectory(modules, LOCAL) || !modules.toRealPath().equals(root.toRealPath().resolve("modules"))) return false;
        var names = new java.util.ArrayList<>(HostedBuild.IMAGES);
        names.add(HostedBuild.MODULE);
        for (String name : names) {
            Path file = modules.resolve(name);
            if (!Files.isRegularFile(file, LOCAL) || Files.size(file) <= 0) return false;
        }
        return true;
    }

    private static boolean exactBaseMetadata(Path app0) throws IOException {
        Path sfo = app0.resolve("sce_sys/param.sfo");
        if (!Files.isDirectory(sfo.getParent(), LOCAL) || !Files.isRegularFile(sfo, LOCAL)
                || Files.size(sfo) > 64 * 1024) return false;
        try (var input = Files.newInputStream(sfo, LOCAL)) {
            byte[] metadata = StreamReads.read(input, 64 * 1024 + 1);
            String category = LibraryFiles.readSfoString(metadata, "CATEGORY");
            return metadata.length <= 64 * 1024 && HostedBuild.TITLE.equals(LibraryFiles.readSfoTitleId(metadata))
                    && VERSION.equals(LibraryFiles.readSfoString(metadata, "APP_VER"))
                    && !"gp".equals(category) && !"ac".equals(category);
        }
    }

    /** Cheap exact archived-lineage and active slot check. No whole game hashing
     * on the UI thread. The full source and stored payload proofs are checked
     * asynchronously and again under the title lock before replacement. */
    static boolean preparedCandidate(Path root, PreparedPlay.Edition previous) {
        try {
            if (previous == null || !HostedBuild.TITLE.equals(previous.title()) || !VERSION.equals(previous.version())
                    || previous.compatibility() == null || !HostedBuild.TITLE.equals(root.getFileName().toString())
                    || !Files.isDirectory(root, LOCAL) || !Files.isDirectory(root.getParent(), LOCAL)
                    || !root.toRealPath().equals(root.getParent().toRealPath().resolve(HostedBuild.TITLE))
                    || !PreparedPlay.validSelector(root) || !previous.equals(PreparedPlay.recordedEdition(root, previous.title()))
                    || PreparedPlay.pendingUpgrade(root) || LegacyPkgPublication.pendingPlain(root)) return false;
            Path app0 = root.resolve("fs/app0"), fs = root.resolve("fs"), stamp = fs.resolve("app0.id");
            if (!Files.isDirectory(fs, LOCAL) || !Files.isDirectory(app0, LOCAL)
                    || !app0.toRealPath().equals(root.toRealPath().resolve("fs/app0")) || !exactBaseMetadata(app0)
                    || !Files.isRegularFile(stamp, LOCAL) || Files.size(stamp) > 80) return false;
            try (var input = Files.newInputStream(stamp, LOCAL)) {
                if (!DATA_ID.equals(new String(StreamReads.read(input, 81), java.nio.charset.StandardCharsets.UTF_8).trim())) return false;
            }
            Path original = LegacyPkgPublication.committedPlainOriginal(root);
            Path active = PreparedPlay.slot(root, false);
            if (!originalStockModules(root) || original == null || !exactBaseMetadata(original) || plainMain(original) == null
                    || !Files.isRegularFile(active.resolve("requires-app0"), LOCAL)
                    || !Files.isRegularFile(active.resolve("modules.sha256"), LOCAL) || Files.size(active.resolve("modules.sha256")) != 32
                    || !Files.isRegularFile(active.resolve("app0.sha256"), LOCAL) || Files.size(active.resolve("app0.sha256")) != 32
                    || !PreparedDataMatch.verifyInput(active, MAIN)) return false;
            PreparedPlay.verifyStartup(active.resolve("modules"), previous, picks().stream()
                    .map(PlainStartupSelection.Pick::name).collect(StreamLists.immutable()));
            return true;
        } catch (IOException | RuntimeException invalid) { return false; }
    }

    static boolean preparedCandidate(HostedBuild build, PreparedPlay.Edition previous) {
        return build.exactStockMigrationProfile() && preparedCandidate(build.root, previous);
    }

    /** Compare the already-streamed current review fingerprint with the exact
     * recorded app0 checksum, independent of whether folder or ZIP supplied it. */
    static void verifySelectedSource(Path root, PreparedPlay.Edition previous, byte[] fingerprint,
                                     PreparedDataMatch.InputIdentity input) throws IOException {
        StringBuilder compiler = new StringBuilder(MAIN);
        for (var row : ROWS) compiler.append('|').append(row.pick().name()).append('=').append(row.sha256());
        if (!preparedCandidate(root, previous) || fingerprint == null || fingerprint.length != 32
                || input == null || !MAIN.equals(input.game()) || !compiler.toString().equals(input.compiler())
                || !PreparedDataMatch.verifyInput(PreparedPlay.slot(root, false), input))
            throw new IOException("The reviewed stock executable or prepared title changed.");
        Path marker = PreparedPlay.slot(root, false).resolve("app0.sha256");
        if (!Files.isRegularFile(marker, LOCAL)) throw new IOException("The installed stock game checksum is missing.");
        try (var stream = Files.newInputStream(marker, LOCAL)) {
            if (!java.security.MessageDigest.isEqual(fingerprint, StreamReads.read(stream, 33)))
                throw new IOException("The selected stock game data differs from the installed prepared edition. Choose the same normalized source.");
        }
    }

    /** Verify original migration evidence and the exact currently selected prepared
     * payload, not a prior-token launch permission or prior folder/ZIP source digest. */
    static void verifyPrepared(Path root, PreparedPlay.Edition previous, PreparedBuildRequest.Checkpoint check) throws IOException {
        check.check();
        if (!preparedCandidate(root, previous)) throw new IOException("The earlier stock migration record changed or is incomplete.");
        Path original = LegacyPkgPublication.committedPlainOriginal(root), active = PreparedPlay.slot(root, false);
        if (original == null || !exactMain(plainMain(original)) || !PreparedDataMatch.verifyModules(active, check)
                || !PreparedDataMatch.verifyData(active, root.resolve("fs/app0"), check))
            throw new IOException("The earlier stock source or installed prepared checksums could not be verified.");
        check.check();
        if (!preparedCandidate(root, previous)) throw new IOException("The reviewed stock build changed.");
    }

    static boolean possible(HostedBuild build) {
        try {
            if (!build.exactStockMigrationProfile()) return false;
            var classic = LegacyClassic.inspectStock(build.root, HostedBuild.TITLE, DATA_ID, HostedBuild.MODULE);
            Game metadata = LegacyClassic.metadata(build.root, HostedBuild.TITLE, classic);
            return classic.present() && classic.dataAvailable() && classic.compiledFiles()
                    && metadata != null && VERSION.equals(metadata.version())
                    && oldPlainMain(build.root) != null && LegacyPkgPublication.reviewToken(build.root) != null;
        } catch (IOException | RuntimeException invalid) { return false; }
    }
}
