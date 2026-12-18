package dev.vitanative.library;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.regex.Pattern;

/** Reserved for the patched runtime; no launcher entry until all native mounts are isolated. */
final class PatchLaunchRoute implements AutoCloseable {
    private static final String APP_STAGE = ".app0-stage-";
    private static final Pattern APP_STAGE_NAME = Pattern.compile(Pattern.quote(APP_STAGE) + "[0-9]{1,20}");
    private final FileChannel titleSession;
    private final Path artifact, saveData, stockApp;
    private final String app0Digest;

    private PatchLaunchRoute(FileChannel titleSession, Path artifact, Path saveData, Path stockApp, String app0Digest) {
        this.titleSession = titleSession;
        this.artifact = artifact;
        this.saveData = saveData;
        this.stockApp = stockApp;
        this.app0Digest = app0Digest;
    }

    record Fingerprint(String artifactKey, String app0Digest) {}
    @FunctionalInterface
    interface CurrentInputs {
        // Reverify stock, firmware, toolkit and selected-plan bytes under the title lock.
        Fingerprint read() throws IOException, InterruptedException;
    }

    static PatchLaunchRoute open(Path files, String profile, String title, String selection,
                                 String wantedArtifact, String module, CurrentInputs current,
                                 PatchArtifacts.Checkpoint checkpoint) throws IOException, InterruptedException {
        if (profile == null || !profile.matches("[a-z0-9-]{1,64}") ||
                title == null || !PatchPlans.TITLE.matcher(title).matches() ||
                !digest(selection) || wantedArtifact != null && !digest(wantedArtifact) ||
                !("libvitanative_" + title.toLowerCase(java.util.Locale.ROOT) + ".so").equals(module)) {
            throw new IOException("Invalid patched launch identity.");
        }
        Path base = files.toRealPath();
        var stock = new HostedSaves(base.toFile(), title);
        Path stockRoot = privatePath(base, "games", title);
        privatePath(stockRoot, "fs");
        privatePath(stockRoot, "save.lock");
        FileChannel lock = stock.openPatchBuildSession();
        boolean handedOff = false;
        try {
            privatePath(base, "patch-plans", profile, title);
            var selected = new PatchPlanStore(base, profile, title);
            selected.withSelection(selection, () -> {});
            Fingerprint verified = current.read();
            if (verified == null || !digest(verified.artifactKey()) || (wantedArtifact != null && !wantedArtifact.equals(verified.artifactKey())) || !digest(verified.app0Digest())) {
                throw new IOException("Stock inputs or selected patches changed. Build the exact mix before playing.");
            }
            String exactKey = verified.artifactKey();
            Path artifact = privatePath(base, "patch-artifacts", profile, title, exactKey);
            if (!PatchArtifacts.exact(artifact, exactKey, module, checkpoint)) {
                throw new IOException("Build the exact mix before playing.");
            }
            selected.withSelection(selection, () -> {});
            Path saveData = privatePath(base, "patch-sessions", profile, title, exactKey, "fs", "savedata0");
            // Guard never creates/migrates backups, saves, trophies or runtime files.
            var route = new PatchLaunchRoute(lock, artifact, saveData, privatePath(stockRoot, "fs", "app0"), verified.app0Digest());
            handedOff = true;
            return route;
        } finally {
            if (!handedOff) lock.close();
        }
    }

    PatchLaunchSpec prepare(PatchArtifacts.Checkpoint checkpoint) throws IOException, InterruptedException {
        if (!titleSession.isOpen()) throw new IOException("No valid patched session.");
        Path privateData = saveData.getParent().getParent();
        PatchLaunchSpec spec = PatchLaunchSpec.read(artifact, privateData,
                stockApp.getParent().getParent().getFileName().toString());
        if (!privateData.equals(stageAppData(checkpoint))) throw new IOException("Patched session storage mismatch.");
        checkpoint.check();
        return spec;
    }

    /** Read-only stock access; stage an independently verified private app0 before native startup. */
    Path stageAppData(PatchArtifacts.Checkpoint checkpoint)
            throws IOException, InterruptedException {
        if (!titleSession.isOpen()) throw new IOException("No valid patched session.");
        Path fs = saveData.getParent();
        ensurePrivateDirectories(fs);
        Path data = fs.resolve("app0");
        if (Files.exists(data, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (!app0Digest.equals(PatchArtifacts.inputTree(data, checkpoint))) {
                throw new IOException("The isolated game copy no longer matches stock; it was not overwritten.");
            }
            return fs.getParent();
        }
        // This copy runs synchronously under the title lock before native startup. If
        // its process died, there cannot still be a writer using a prior staging folder.
        try (var abandoned = Files.newDirectoryStream(fs, APP_STAGE + "*")) {
            for (Path candidate : abandoned) {
                if (!APP_STAGE_NAME.matcher(candidate.getFileName().toString()).matches()
                        || !Files.isDirectory(candidate, LinkOption.NOFOLLOW_LINKS)) continue;
                checkpoint.check();
                removeStage(candidate);
            }
        } catch (IOException failed) {
            throw new IOException("Could not clear an interrupted patched game copy. Try again.", failed);
        }
        Path stage = Files.createTempDirectory(fs, APP_STAGE);
        try {
            PatchArtifacts.copyInputTree(stockApp, stage, checkpoint);
            if (!app0Digest.equals(PatchArtifacts.inputTree(stage, checkpoint))) {
                throw new IOException("The copied game does not match the verified source.");
            }
            checkpoint.check();
            Files.move(stage, data, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return fs.getParent();
        } finally {
            if (Files.exists(stage, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                removeStage(stage);
            }
        }
    }

    private static void removeStage(Path stage) throws IOException {
        // Default traversal does not follow symbolic links.
        Files.walkFileTree(stage, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void ensurePrivateDirectories(Path directory) throws IOException {
        var link = java.nio.file.LinkOption.NOFOLLOW_LINKS;
        if (Files.isDirectory(directory, link)) return;
        if (Files.exists(directory, link) || directory.getParent() == null) {
            throw new IOException("Patched session directory is blocked.");
        }
        ensurePrivateDirectories(directory.getParent());
        Files.createDirectory(directory);
    }

    private static boolean digest(String value) {
        return value != null && value.matches("[a-f0-9]{64}");
    }

    private static Path privatePath(Path base, String... segments) throws IOException {
        Path path = base;
        for (String name : segments) {
            path = path.resolve(name);
            if (Files.isSymbolicLink(path)) throw new IOException("Private patched session contains a link.");
        }
        return path;
    }

    Path artifact() { return artifact; }
    Path saveData() { return saveData; }

    @Override public void close() throws IOException { titleSession.close(); }
}
