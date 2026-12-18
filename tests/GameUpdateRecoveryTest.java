package dev.vitanative.library;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Covers prefixes of the on-disk install sequence with synthetic game/build/save data. */
public final class GameUpdateRecoveryTest {
    public static void main(String[] args) throws Exception {
        for (boolean hadModule : new boolean[]{false, true}) {
            for (int done = 0; done <= 6; done++) verify(hadModule, done, false);
            verify(hadModule, 6, true);
        }
        System.out.println("Game update recovery: 16 journal scenarios passed");
    }

    private static void verify(boolean hadModule, int done, boolean commit) throws Exception {
        Path root = Files.createTempDirectory("vn-update-recovery-");
        try {
            Path fs = Files.createDirectory(root.resolve("fs"));
            Path data = Files.createDirectory(fs.resolve("app0"));
            Path identity = fs.resolve("app0.id");
            Path modules = root.resolve("modules");
            Path save = fs.resolve("save-sentinel");
            write(data.resolve("eboot.bin"), "old executable");
            write(identity, "old identity");
            write(save, "save must not change");
            if (hadModule) createModule(modules, "old");
            var update = GameUpdate.begin(root);
            Path nextData = update.copy(ignored -> {});
            write(nextData.resolve("eboot.bin"), "new executable");
            Path work = Files.createDirectory(root.resolve(".build-test"));
            Path nextModules = work.resolve("modules");
            createModule(nextModules, "new");
            Path nextIdentity = work.resolve("app0.id");
            write(nextIdentity, "new identity");
            Path journal = root.resolve(".update");
            Path previous = data.resolveSibling(".previous-" + Files.readString(journal.resolve("id")));

            if (commit) {
                update.install(nextModules, nextIdentity);
            } else {
                // Simulate a stop after a prefix of install(), prior to its commit marker.
                if (done >= 1) {
                    if (hadModule) HostedBuild.move(modules, journal.resolve("modules"));
                    else Files.createFile(journal.resolve("no-modules"));
                }
                if (done >= 2) HostedBuild.move(identity, journal.resolve("stamp"));
                if (done >= 3) HostedBuild.move(data, previous);
                if (done >= 4) HostedBuild.move(nextData, data);
                if (done >= 5) HostedBuild.move(nextModules, modules);
                if (done >= 6) HostedBuild.move(nextIdentity, identity);
            }

            if (!commit && done == 4) {
                Path detached = root.resolve("unavailable");
                HostedBuild.move(fs, detached);
                try {
                    GameUpdate.recover(root);
                    throw new AssertionError("Recovery proceeded while game files were unavailable");
                } catch (java.io.IOException expected) {
                    if (!expected.getMessage().contains("Reconnect")) throw expected;
                    expect(detached.resolve("save-sentinel"), "save must not change");
                    if (!Files.exists(journal.resolve("id"))) throw new AssertionError("Lost the recovery journal");
                }
                HostedBuild.move(detached, fs);
            }
            String expected = commit ? "new" : "old";
            for (int reopen = 0; reopen < 2; reopen++) {
                GameUpdate.recover(root);
                expect(data.resolve("eboot.bin"), expected + " executable");
                expect(identity, expected + " identity");
                expect(save, "save must not change");
                if (commit || hadModule) {
                    for (String name : List.of("guest.so", "game.img"))
                        expect(modules.resolve(name), expected + " " + name);
                } else if (Files.exists(modules)) {
                    throw new AssertionError("Uncommitted update exposed a partial build");
                }
                for (Path residue : List.of(journal, previous, nextData))
                    if (Files.exists(residue)) throw new AssertionError("Recovery left a transaction artifact");
            }
        } finally {
            HostedBuild.remove(root);
        }
    }

    private static void createModule(Path dir, String label) throws Exception {
        Files.createDirectory(dir);
        for (String name : List.of("guest.so", "game.img")) write(dir.resolve(name), label + " " + name);
    }

    private static void write(Path path, String value) throws Exception {
        Files.writeString(path, value);
    }

    private static void expect(Path path, String value) throws Exception {
        if (!Files.readString(path).equals(value)) throw new AssertionError("Unexpected " + path.getFileName());
    }
}
