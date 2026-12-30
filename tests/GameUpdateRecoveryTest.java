package dev.vitanative.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Covers prefixes of the on-disk install sequence with synthetic game/build/save data. */
public final class GameUpdateRecoveryTest {
    public static void main(String[] args) throws Exception {
        String a = GameUpdateReview.batchSlot("PCSA00011", true, null);
        String b = GameUpdateReview.batchSlot("PCSB00011", true, null);
        String dlcA = GameUpdateReview.batchSlot("PCSA00011", false, "addon1");
        String dlcB = GameUpdateReview.batchSlot("PCSA00011", false, "addon2");
        String otherRegion = GameUpdateReview.batchSlot("PCSB00011", false, "addon1");
        if (!GameUpdateReview.uniqueBatch(List.of(a, b, dlcA, dlcB, otherRegion))
                || GameUpdateReview.uniqueBatch(List.of(a, a))
                || GameUpdateReview.uniqueBatch(List.of(dlcA, dlcA))
                || GameUpdateReview.uniqueBatch(java.util.Arrays.asList(a, null))
                || GameUpdateReview.batchSlot("bad title", true, null) != null
                || GameUpdateReview.batchSlot("PCSA00011", false, "../bad") != null)
            throw new AssertionError("Content batch must distinguish distinct title/add-on slots and reject conflicting choices");
        int interruptedRecoveries = 0;
        for (boolean hadModule : new boolean[]{false, true}) {
            for (boolean external : new boolean[]{false, true}) {
                verify(hadModule, external, null, false);
                for (var step : GameUpdate.InstallStep.values()) verify(hadModule, external, step, true);
                verify(hadModule, external, null, true);
                for (var step : GameUpdate.RecoveryStep.values()) {
                    boolean common = switch (step) {
                        case STAGE_DISCARDED, NO_MODULES_MARKER_DISCARDED,
                                COMMIT_MARKER_DISCARDED, ID_DISCARDED -> true;
                        default -> false;
                    };
                    if (common || step.name().startsWith("COMMITTED_")) {
                        verify(hadModule, external, null, true, step);
                        interruptedRecoveries++;
                    }
                    if ((common || !step.name().startsWith("COMMITTED_"))
                            && (hadModule || step != GameUpdate.RecoveryStep.OLD_MODULES_RESTORED)) {
                        verify(hadModule, external, GameUpdate.InstallStep.STAMP_INSTALLED, true, step);
                        interruptedRecoveries++;
                    }
                }
            }
        }
        System.out.println("Game update recovery: 36 real-install and " + interruptedRecoveries
                + " interrupted-recovery journal scenarios passed");
    }

    private static void verify(boolean hadModule, boolean external, GameUpdate.InstallStep stop, boolean install) throws Exception {
        verify(hadModule, external, stop, install, null);
    }

    private static void verify(boolean hadModule, boolean external, GameUpdate.InstallStep stop, boolean install,
                               GameUpdate.RecoveryStep recoverStop) throws Exception {
        Path root = Files.createTempDirectory("vn-update-recovery-");
        try {
            Path title = Files.createDirectory(root.resolve("PCSE99999"));
            Path fs = Files.createDirectory(title.resolve("fs"));
            Path disk = external ? Files.createDirectories(root.resolve("drive/PCSE99999")) : fs;
            Path data = Files.createDirectory(disk.resolve("app0"));
            if (external) Files.createSymbolicLink(fs.resolve("app0"), data);
            Path identity = fs.resolve("app0.id");
            Path modules = title.resolve("modules");
            Path save = fs.resolve("save-sentinel");
            write(data.resolve("eboot.bin"), "old executable");
            write(identity, "old identity");
            write(save, "save must not change");
            if (hadModule) createModule(modules, "old");
            var update = GameUpdate.begin(title);
            Path nextData = update.copy(ignored -> {});
            write(nextData.resolve("eboot.bin"), "new executable");
            Path work = Files.createDirectory(title.resolve(".build-test"));
            Path nextModules = work.resolve("modules");
            createModule(nextModules, "new");
            Path nextIdentity = work.resolve("app0.id");
            write(nextIdentity, "new identity");
            Path journal = title.resolve(".update");
            Path previous = data.resolveSibling(".previous-" + FixtureFiles.read(journal.resolve("id")));

            IOException interruption = new IOException("Synthetic interrupted install");
            if (install && stop == null) {
                update.install(nextModules, nextIdentity);
            } else if (install) {
                try {
                    update.install(nextModules, nextIdentity, step -> {
                        if (step == stop) throw interruption;
                    });
                    throw new AssertionError("Install never reached " + stop);
                } catch (IOException caught) {
                    if (caught != interruption) throw caught;
                }
            }

            if (stop == GameUpdate.InstallStep.DATA_INSTALLED) {
                Path detached = title.resolve("unavailable");
                HostedBuild.move(disk, detached);
                try {
                    GameUpdate.recover(title);
                    throw new AssertionError("Recovery proceeded while game files were unavailable");
                } catch (IOException expected) {
                    if (!expected.getMessage().contains("Reconnect")) throw expected;
                    expect((external ? fs : detached).resolve("save-sentinel"), "save must not change");
                    if (!Files.exists(journal.resolve("id"))) throw new AssertionError("Lost the recovery journal");
                }
                HostedBuild.move(detached, disk);
            }
            boolean commit = install && (stop == null || stop == GameUpdate.InstallStep.COMMITTED);
            String expected = commit ? "new" : "old";
            if (recoverStop != null) {
                IOException stoppedRecovery = new IOException("Synthetic interrupted recovery");
                try {
                    GameUpdate.recover(title, step -> {
                        if (step == recoverStop) throw stoppedRecovery;
                    });
                    throw new AssertionError("Recovery never reached " + recoverStop);
                } catch (IOException caught) {
                    if (caught != stoppedRecovery) throw caught;
                }
                expect(save, "save must not change");
            }
            for (int reopen = 0; reopen < 2; reopen++) {
                GameUpdate.recover(title);
                expect(data.resolve("eboot.bin"), expected + " executable");
                expect(identity, expected + " identity");
                expect(save, "save must not change");
                if (external && (!Files.isSymbolicLink(fs.resolve("app0"))
                        || !Files.readSymbolicLink(fs.resolve("app0")).equals(data)))
                    throw new AssertionError("Recovery changed the external game link");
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
        FixtureFiles.write(path, value);
    }

    private static void expect(Path path, String value) throws Exception {
        if (!FixtureFiles.read(path).equals(value)) throw new AssertionError("Unexpected " + path.getFileName());
    }
}
