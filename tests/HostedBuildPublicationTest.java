package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Exercises ordinary build publication without running a compiler or using game files. */
public final class HostedBuildPublicationTest {
    public static void main(String[] args) throws Exception {
        for (boolean hadPrevious : new boolean[]{false, true}) {
            for (int stop = -1; stop < 4; stop++) verify(hadPrevious, stop);
        }
        System.out.println("Ordinary build publication: 10 scenarios passed");
    }

    private static void verify(boolean hadPrevious, int stop) throws Exception {
        Path root = Files.createTempDirectory("vn-build-publication-");
        try {
            Path modules = root.resolve("modules");
            Path work = Files.createDirectory(root.resolve(".build-test"));
            Path old = work.resolve("previous-modules");
            Path stage = work.resolve("new-modules");
            Path stamp = root.resolve("app0.id");
            Path save = root.resolve("save-sentinel");
            FixtureFiles.write(stamp, "old identity");
            FixtureFiles.write(save, "original save");
            if (hadPrevious) createModule(modules, "old");
            if (stop != 2) createModule(stage, "new");
            try {
                HostedBuild.publishUnreadyModules(stage, modules, old, () -> {
                    if (stop == -1) throw new IOException("Cancelled");
                }, () -> {
                    if (Files.exists(modules)) throw new AssertionError("Stale module visible before data swap");
                    if (stop == 0) throw new IOException("Data install failed");
                    FixtureFiles.write(stamp, "new identity");
                    if (stop == 1) throw new IOException("Stopped after data install");
                });
                if (stop != 3) throw new AssertionError("Expected failure");
                expect(modules.resolve(HostedBuild.MODULE), "new");
                if (!HostedBuild.complete(modules)) throw new AssertionError("New build incomplete");
            } catch (IOException expected) {
                if (stop == 3) throw expected;
                if (stop == -1) {
                    if (!"Cancelled".equals(expected.getMessage())) throw expected;
                    expect(stamp, "old identity");
                    expect(save, "original save");
                    if (Files.exists(old) || (hadPrevious != Files.exists(modules)))
                        throw new AssertionError("Cancellation changed the previous build");
                    if (hadPrevious) expect(modules.resolve(HostedBuild.MODULE), "old");
                    return;
                }
                if (Files.exists(modules)) throw new AssertionError("Failed install left launchable modules");
                if (hadPrevious) expect(old.resolve(HostedBuild.MODULE), "old");
                Path retry = Files.createDirectory(root.resolve(".build-retry"));
                Path newStage = retry.resolve("modules");
                createModule(newStage, "retry");
                HostedBuild.publishUnreadyModules(newStage, modules, retry.resolve("previous-modules"),
                        () -> {}, () -> FixtureFiles.write(stamp, "new identity"));
                expect(modules.resolve(HostedBuild.MODULE), "retry");
            }
            HostedBuild.remove(work);
            expect(stamp, "new identity");
            expect(save, "original save");
            if (!HostedBuild.complete(modules)) throw new AssertionError("Completed build was lost during cleanup");
        } finally {
            HostedBuild.remove(root);
        }
    }

    private static void createModule(Path dir, String value) throws IOException {
        Files.createDirectory(dir);
        FixtureFiles.write(dir.resolve(HostedBuild.MODULE), value);
        for (String image : HostedBuild.IMAGES) FixtureFiles.write(dir.resolve(image), value);
    }

    private static void expect(Path path, String value) throws IOException {
        if (!FixtureFiles.read(path).equals(value)) throw new AssertionError("Unexpected " + path.getFileName());
    }
}
