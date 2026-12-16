package dev.vitanative.library;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reserved for the patched runtime; no launcher entry until all native mounts are isolated. */
record PatchLaunchRoute(FileChannel titleSession, Path artifact, Path saveData) implements AutoCloseable {
    @FunctionalInterface
    interface CurrentInputs {
        // Reverify stock, firmware, toolkit and selected-plan bytes under the title lock.
        String artifactKey() throws IOException, InterruptedException;
    }

    static PatchLaunchRoute open(Path files, String profile, String title, String selection,
                                 String wantedArtifact, String module, CurrentInputs current,
                                 PatchArtifacts.Checkpoint checkpoint) throws IOException, InterruptedException {
        if (profile == null || !profile.matches("[a-z0-9-]{1,64}") ||
                title == null || !PatchPlans.TITLE.matcher(title).matches() ||
                !digest(selection) || !digest(wantedArtifact) ||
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
            if (!wantedArtifact.equals(current.artifactKey())) {
                throw new IOException("Stock inputs or selected patches changed. Build the exact mix before playing.");
            }
            Path artifact = privatePath(base, "patch-artifacts", profile, title, wantedArtifact);
            if (!PatchArtifacts.exact(artifact, wantedArtifact, module, checkpoint)) {
                throw new IOException("Build the exact mix before playing.");
            }
            selected.withSelection(selection, () -> {});
            Path saveData = privatePath(base, "patch-sessions", profile, title, wantedArtifact, "fs", "savedata0");
            // Guard never creates/migrates backups, saves, trophies or runtime files.
            var route = new PatchLaunchRoute(lock, artifact, saveData);
            handedOff = true;
            return route;
        } finally {
            if (!handedOff) lock.close();
        }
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

    @Override public void close() throws IOException { titleSession.close(); }
}
