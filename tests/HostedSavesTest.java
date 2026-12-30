package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class HostedSavesTest {
    private static final String TITLE = "PCSE00240";
    private static final String SAVE = "NinPri_PSV.dat";

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("vita-saves-test-");
        try {
            if (args.length == 1 && args[0].equals("existing")) {
                oversizedExistingSave(root);
                return;
            }
            if (args.length == 1 && args[0].equals("staged")) {
                stagedTreeLimits(root);
                return;
            }
            HostedSaves saves = new HostedSaves(root.toFile(), TITLE);
            Path location = saves.location();
            expectFailure(saves::backup);
            Files.createDirectories(location);
            FixtureFiles.write(location.resolve(SAVE), "original");
            FixtureFiles.write(location.resolve(".slot0"), "slot metadata");
            String backup = saves.backup();
            try (var game = saves.openSession()) {
                expectFailure(saves::backup);
                expectFailure(saves::delete);
            }
            saves.importSaves(zip(Map.of("fs/savedata0/" + SAVE, "imported")));
            check(FixtureFiles.read(location.resolve(SAVE)).equals("imported"), "raw import");
            check(!Files.exists(location.resolve(".slot0")), "import replaces the entire save");
            check(saves.backups().stream().anyMatch(name -> name.contains("_before-import_")), "import backup");

            int backupsBeforeRejection = saves.backups().size();
            expectFailure(() -> saves.importSaves(zip(Map.of("vita-native-title.txt", "PCSE99999",
                    "savedata0/" + SAVE, "wrong game"))));
            expectFailure(() -> saves.importSaves(zip(Map.of("savedata0/" + SAVE, "untrusted",
                    "savedata0/../escape", "outside save"))));
            expectFailure(() -> saves.importSaves(zip(Map.of("other-game.dat", "wrong game"))));
            expectFailure(() -> saves.importSaves(new ByteArrayInputStream(new byte[]{1, 2, 3})));
            check(FixtureFiles.read(location.resolve(SAVE)).equals("imported"), "rejected imports preserve the current save");
            check(saves.backups().size() == backupsBeforeRejection, "rejected imports create no backup");

            Files.move(location, location.resolveSibling(".savedata-recovery"));
            try (var game = saves.openSession()) {
                check(FixtureFiles.read(location.resolve(SAVE)).equals("imported"), "recover interrupted replacement");
            }
            saves.restore(backup);
            check(FixtureFiles.read(location.resolve(".slot0")).equals("slot metadata"), "dotfile round trip");
            check(FixtureFiles.read(location.resolve(SAVE)).equals("original"), "restore original save");
            check(saves.backups().stream().anyMatch(name -> name.contains("_before-restore_")), "restore backup");
            saves.delete();
            check(!Files.exists(location), "delete current save");
            String beforeDelete = saves.backups().stream().filter(name -> name.contains("_before-delete_"))
                    .findFirst().orElseThrow();
            saves.restore(beforeDelete);
            check(FixtureFiles.read(location.resolve(SAVE)).equals("original"), "restore after deletion");

            HostedSaves secondTitle = new HostedSaves(root.toFile(), "PCSF00024");
            secondTitle.importSaves(zip(Map.of("savedata/PCSF00024/.slot0", "second title")));
            expectFailure(() -> secondTitle.importSaves(zip(Map.of("savedata/PCSE00240/.slot0", "different title"))));
            check(FixtureFiles.read(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "title-scoped import preserves the second title's save");
            check(FixtureFiles.read(location.resolve(SAVE)).equals("original"), "title-scoped import preserves Muramasa");

            expectFailure(() -> secondTitle.importFolder((stage, bytes, entries) -> {}));
            expectFailure(() -> secondTitle.importFolder((stage, bytes, entries) -> {
                FixtureFiles.write(stage.resolve(".slot0"), "partial");
                throw new IOException("Source disconnected");
            }));
            check(FixtureFiles.read(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "failed folder imports preserve the current save");
            secondTitle.importFolder((stage, bytes, entries) ->
                    FixtureFiles.write(stage.resolve(".slot0"), "copied Vita3K save"));
            check(FixtureFiles.read(secondTitle.location().resolve(".slot0")).equals("copied Vita3K save"),
                    "folder import copies the selected save");
            String previous = secondTitle.backups().stream().filter(name -> name.contains("_before-import_"))
                    .findFirst().orElseThrow();
            secondTitle.restore(previous);
            check(FixtureFiles.read(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "folder import backs up the previous save");

            HostedSaves meatBoy = new HostedSaves(root.toFile(), "PCSE00769");
            String slot = "slot metadata" + "\0".repeat(844 - "slot metadata".length());
            meatBoy.importSaves(zip(Map.of("PCSE00769/", "", "PCSE00769/SAVEBLOCK_00.DAT", "game data",
                    "PCSE00769/SlotParam_0.bin", slot, "PCSE00769/sce_sys/param.sfo", "metadata")));
            check(FixtureFiles.read(meatBoy.location().resolve("SAVEBLOCK_00.DAT")).equals("game data"),
                    "top-level title ZIP unpacks directly into the save directory");
            check(FixtureFiles.read(meatBoy.location().resolve(".slot0")).equals(slot), "Vita3K slot converted");
            expectFailure(() -> meatBoy.importSaves(zip(Map.of(
                    "PCSE00769/SAVEBLOCK_00.DAT", "wrong data", "PCSE99999/save.dat", "other title"))));
            check(FixtureFiles.read(meatBoy.location().resolve("SAVEBLOCK_00.DAT")).equals("game data"),
                    "mixed-title ZIP preserves the current save");
            check(!meatBoy.importFolderIfMissing((stage, bytes, entries) -> {
                throw new AssertionError("automatic import opened a save with existing progress");
            }), "automatic import skips existing saves");

            HostedSaves futureBuild = new HostedSaves(root.toFile(), "PCSE00756");
            check(futureBuild.importFolderIfMissing((stage, bytes, entries) -> {
                FixtureFiles.write(stage.resolve("save.dat"), "before build");
                FixtureFiles.write(stage.resolve("SlotParam_1.bin"), slot);
                FixtureFiles.write(stage.resolve(".slot1"), "native slot");
            }), "automatic import stages a save before the title is built");
            check(FixtureFiles.read(futureBuild.location().resolve(".slot1")).equals("native slot"),
                    "automatic import preserves a supplied native slot");
            buildSafetyBackup(root);
            linkedSessionLockRejected(root);
            automaticRetention(root);
            automaticBackupStatus(root);
            reviewedRestore(root);
            reviewedDamageRecovery(root);
            reviewedImport(root);
            verifiedExport(root);
            oversizedExistingSave(root);
            stagedTreeLimits(root);
            System.out.println("Hosted save tests passed.");
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).collect(StreamLists.immutable())) Files.delete(path);
            }
        }
    }

    private static void reviewedImport(Path root) throws Exception {
        var saves = new HostedSaves(root.resolve("reviewed-import").toFile(), TITLE);
        Path live = Files.createDirectories(saves.location()).resolve(SAVE);
        FixtureFiles.write(live, "old save");
        FixtureFiles.write(saves.location().resolve(".slot0"), "old slot");
        byte[] archive = FixtureFiles.bytes(zip(Map.of("vita-native-title.txt", TITLE, "savedata0/" + SAVE, "new progress")));
        var source = saves.zipImportSource(() -> new ByteArrayInputStream(archive));
        var preview = saves.previewImport(source);
        check(preview.hasConflict() && preview.replaced() == 1 && preview.removed() == 1
                && preview.currentBytes() == 16 && preview.incomingBytes() == 12
                && preview.incomingDate() != null, "compare exact files, sizes and reported ZIP timestamp");
        check(saves.backups().isEmpty() && FixtureFiles.read(live).equals("old save"), "preview is read-only");
        saves.applyImport(source, preview, HostedSaves.ImportChoice.KEEP_EXISTING, false);
        check(saves.backups().isEmpty() && FixtureFiles.read(live).equals("old save"), "keep existing");
        expectFailure(() -> saves.applyImport(source, preview, HostedSaves.ImportChoice.REPLACE, false));
        check(saves.backups().isEmpty(), "separate overwrite confirmation is enforced");
        var both = saves.applyImport(source, preview, HostedSaves.ImportChoice.KEEP_BOTH, false);
        check(!both.changed() && both.backupName().contains("_imported-copy_")
                && FixtureFiles.read(live).equals("old save") && Files.exists(saves.location().resolve(".slot0")),
                "keep both stores an incoming restore point without changing the active save");
        check(saves.previewRestore(both.backupName()).replaced() == 1, "incoming copy is a valid restorable backup");
        FixtureFiles.write(live, "newer local progress");
        expectFailure(() -> saves.applyImport(source, preview, HostedSaves.ImportChoice.REPLACE, true));
        check(FixtureFiles.read(live).equals("newer local progress") && saves.backups().size() == 1,
                "stale local preview cannot overwrite newer progress");
        var fresh = saves.previewImport(source);
        byte[] changed = FixtureFiles.bytes(zip(Map.of("vita-native-title.txt", TITLE, "savedata0/" + SAVE, "other progress")));
        var changedSource = saves.zipImportSource(() -> new ByteArrayInputStream(changed));
        expectFailure(() -> saves.applyImport(changedSource, fresh, HostedSaves.ImportChoice.REPLACE, true));
        check(saves.backups().size() == 1, "changed incoming source rejected before backup or replacement");
        var other = new HostedSaves(root.resolve("reviewed-import").toFile(), TITLE,
                "00000000-0000-0000-0000-000000000001");
        expectFailure(() -> other.applyImport(source, fresh, HostedSaves.ImportChoice.REPLACE, true));
        var applied = saves.applyImport(source, fresh, HostedSaves.ImportChoice.REPLACE, true);
        check(applied.changed() && applied.backupName().contains("_before-import_")
                && FixtureFiles.read(live).equals("new progress") && !Files.exists(saves.location().resolve(".slot0")),
                "replace publishes only the reviewed save after preserving the verified original");
        check(saves.previewRestore(applied.backupName()).replaced() == 1,
                "verified original remains available for recovery");
        var identical = saves.previewImport(source);
        check(identical.identical() && !saves.applyImport(source, identical,
                HostedSaves.ImportChoice.REPLACE, false).changed(), "identical save is not rewritten");
        var empty = new HostedSaves(root.resolve("reviewed-empty").toFile(), TITLE);
        Files.createDirectories(empty.location().getParent());
        var incoming = empty.previewImport(source);
        check(!incoming.hasExisting() && !Files.exists(empty.location()), "empty preview creates no live save");
        check(empty.applyImport(source, incoming, HostedSaves.ImportChoice.REPLACE, false).changed(),
                "new save needs no overwrite approval");
        var folderSource = saves.folderImportSource((stage, bytes, entries) -> {
            FixtureFiles.write(stage.resolve(SAVE), "folder progress");
            return java.time.Instant.parse("2025-02-01T00:00:00Z");
        });
        var folderReview = saves.previewImport(folderSource);
        check(folderReview.incomingDate().equals(java.time.Instant.parse("2025-02-01T00:00:00Z")),
                "reported folder date used rather than staging time");
        var failed = new HostedSaves(root.resolve("reviewed-backup-blocked").toFile(), TITLE);
        Path failedLive = Files.createDirectories(failed.location()).resolve(SAVE);
        FixtureFiles.write(failedLive, "must survive");
        Path backups = failed.backupFile("fixture.zip").getParent();
        FixtureFiles.write(backups, "not a directory");
        var failedPreview = failed.previewImport(source);
        expectFailure(() -> failed.applyImport(source, failedPreview, HostedSaves.ImportChoice.REPLACE, true));
        check(FixtureFiles.read(failedLive).equals("must survive"), "failed safety backup prevents replacement");
    }

    private static void verifiedExport(Path root) throws Exception {
        var saves = new HostedSaves(root.resolve("before-transfer").toFile(), TITLE);
        Path live = Files.createDirectories(saves.location()).resolve(SAVE);
        FixtureFiles.write(live, "exact saved progress");
        String name = saves.backup();
        byte[] local = Files.readAllBytes(saves.backupFile(name));
        var sink = new ByteArrayOutputStream();
        saves.exportBackup(name, new VerifiedSaveExport.Destination() {
            public java.io.OutputStream openForWrite() { return sink; }
            public java.io.InputStream reopenForRead() { return new ByteArrayInputStream(sink.toByteArray()); }
        });
        check(java.util.Arrays.equals(local, sink.toByteArray()), "successful export is the exact local archive");
        var disposable = new HostedSaves(root.resolve("after-transfer").toFile(), TITLE);
        disposable.importSaves(new ByteArrayInputStream(sink.toByteArray()));
        check(FixtureFiles.same(live, disposable.location().resolve(SAVE)), "verified export restores exact bytes");

        byte[] altered = local.clone();
        altered[altered.length / 2] ^= 1;
        for (byte[] offered : new byte[][]{altered, java.util.Arrays.copyOf(local, local.length - 1),
                java.util.Arrays.copyOf(local, local.length + 1), null}) {
            try {
                saves.exportBackup(name, new VerifiedSaveExport.Destination() {
                    public java.io.OutputStream openForWrite() { return new ByteArrayOutputStream(); }
                    public java.io.InputStream reopenForRead() {
                        return offered == null ? null : new ByteArrayInputStream(offered);
                    }
                });
                throw new AssertionError("Incorrect readback must not be marked as verified");
            } catch (IOException expected) {
                check(expected.getMessage().contains("Couldn't verify"), "readback failure is reported separately");
            }
        }
        try {
            saves.exportBackup(name, new VerifiedSaveExport.Destination() {
                public java.io.OutputStream openForWrite() throws IOException {
                    throw new IOException("No space remaining");
                }
                public java.io.InputStream reopenForRead() { throw new AssertionError("Failed write cannot verify"); }
            });
            throw new AssertionError("Incomplete write must fail");
        } catch (IOException expected) {
            check(expected.getMessage().contains("Couldn't finish writing"), "write failure is not a successful export");
        }
        check(java.util.Arrays.equals(local, Files.readAllBytes(saves.backupFile(name))), "source archive was not changed");
        check(FixtureFiles.read(live).equals("exact saved progress"), "live save was not changed");
    }

    private static void linkedSessionLockRejected(Path root) throws Exception {
        Path base = Files.createDirectory(root.resolve("linked-session-lock"));
        var saves = new HostedSaves(base.toFile(), TITLE);
        Files.createDirectories(saves.location());
        Path sentinel = base.resolve("outside-lock");
        Files.writeString(sentinel, "unrelated file");
        Path lock = base.resolve("games").resolve(TITLE).resolve("save.lock");
        try { Files.createSymbolicLink(lock, sentinel); }
        catch (IOException | UnsupportedOperationException denied) {
            System.out.println("Save lock symlink fixture unavailable on this host."); return;
        }
        expectFailure(() -> { try (var ignored = saves.openPatchBuildSession()) {} });
        expectFailure(saves::backup);
        check(Files.isSymbolicLink(lock) && Files.readString(sentinel).equals("unrelated file"),
                "shared lock refuses a symlink without touching its target");
    }

    private static void buildSafetyBackup(Path root) throws Exception {
        var data = Files.createDirectories(root.resolve("build-safety"));
        String profile = "12345678-1234-1234-1234-123456789abc";
        var saves = new HostedSaves(data.toFile(), TITLE, profile);
        var other = new HostedSaves(data.toFile(), TITLE);
        Files.createDirectories(saves.location());
        Files.createDirectories(other.location());
        FixtureFiles.write(other.location().resolve("default"), "untouched");
        try (var lock = saves.openPatchBuildSession()) {
            check(saves.backupBeforeBuildLocked() == null && saves.buildBackupPlanningBytes() == 0,
                    "empty save does not create a safety backup");
            FixtureFiles.write(saves.location().resolve(SAVE), "protected progress");
            String name = saves.backupBeforeBuildLocked();
            check(saves.buildBackupPlanningBytes() > 0 && saves.backups().size() == 1
                    && name.equals(saves.backupBeforeBuildLocked()), "exact unchanged backup reused");
            check(FixtureFiles.read(saves.location().resolve(SAVE)).equals("protected progress"), "live save unchanged");
            FixtureFiles.write(saves.location().resolve(SAVE), "new progress bytes");
            String next = saves.backupBeforeBuildLocked();
            check(!name.equals(next) && saves.backups().size() == 2 && Files.exists(saves.backupFile(name)),
                    "changed save gets distinct backup; previous retained");
            byte[] corrupt = new byte[]{1,2,3};
            Files.write(saves.backupFile(next), corrupt);
            expectFailure(saves::backupBeforeBuildLocked);
            check(java.util.Arrays.equals(corrupt, Files.readAllBytes(saves.backupFile(next)))
                    && FixtureFiles.read(saves.location().resolve(SAVE)).equals("new progress bytes"),
                    "damaged same-ID archive blocks without overwrite or save mutation");
            check(other.backups().isEmpty()
                    && FixtureFiles.read(other.location().resolve("default")).equals("untouched"), "other profile unchanged");
            expectFailure(saves::backup); // helper cannot bypass the held title lock for manual operations
        }
        var legacy = new HostedSaves(root.resolve("build-safety-legacy").toFile(), TITLE);
        var legacyFolder = Files.createDirectories(legacy.location().resolveSibling("savedata0"));
        FixtureFiles.write(legacyFolder.resolve(SAVE), "legacy progress");
        try (var lock = legacy.openPatchBuildSession()) {
            check(legacy.backupBeforeBuildLocked() != null && Files.exists(legacyFolder.resolve(SAVE))
                    && Files.notExists(legacy.location()), "legacy default backed up without migration");
        }
    }

    private static void automaticRetention(Path root) throws Exception {
        var now=java.time.Instant.parse("2026-12-17T00:00:00Z");
        var saves=new HostedSaves(root.resolve("retention").toFile(),TITLE);
        Path live=Files.createDirectories(saves.location()).resolve(SAVE);
        FixtureFiles.write(live,"first");
        String manual=saves.backup();
        Path manualFile=saves.backupFile(manual),local=manualFile.getParent();
        Path legacy=local.resolve("2024-12-01_00-00-00_"+TITLE+"_automatic_aabb2233.zip");
        Files.copy(manualFile,legacy);
        Path forged=local.resolve("2024-12-01_00-00-00_"+TITLE
                +"_automatic_v1-1733011200000-12345678-1234-1234-1234-123456789abc.zip");
        Files.copy(manualFile,forged);
        saves.requestAutomaticBackup();saves.finishAutomaticBackup(now);
        String first=saves.backups().stream().filter(n->n.contains("_automatic_v1-"+now.toEpochMilli())).findFirst().orElseThrow();
        var original=saves.backups();
        saves.requestAutomaticBackup();saves.finishAutomaticBackup(now.plusSeconds(1));
        check(original.equals(saves.backups()),"unchanged save creates no new archive");
        FixtureFiles.write(live,"changed");
        saves.requestAutomaticBackup();
        expectFailure(()->saves.finishAutomaticBackup(now.plusSeconds(2),3500,(name,previous)->{
            check(Files.exists(saves.backupFile(first))&&previous.contains(first),"old verified backup held before mirror");
            check(Files.isRegularFile(saves.backupFile(name)),"new archive published locally");
            throw new IOException("Selected folder disconnected");
        }));
        check(saves.automaticBackupStatus().pending()&&Files.exists(saves.backupFile(first)),
                "failed mirror retains old archive and pending flag");
        String changed=saves.backups().stream().filter(n->n.contains("_automatic_v1-"+now.plusSeconds(2).toEpochMilli())).findFirst().orElseThrow();
        saves.finishAutomaticBackup(now.plusSeconds(3),3500,(name,previous)->{
            check(name.equals(changed)&&Files.exists(saves.backupFile(first)),"retry reuses verified matching snapshot before rotation");
        });
        check(Files.notExists(saves.backupFile(first))&&Files.exists(saves.backupFile(changed)),"successful mirror rotates only older verified auto");
        check(Files.exists(manualFile)&&Files.exists(legacy)&&Files.exists(forged),"manual, legacy and ambiguous archives preserved");
        check(!saves.automaticBackupStatus().pending(),"pending clears after verified publication");
        FixtureFiles.write(saves.backupFile(changed),"damaged archive");
        FixtureFiles.write(live,"new progress");saves.requestAutomaticBackup();saves.finishAutomaticBackup(now.plusSeconds(4));
        check(Files.exists(saves.backupFile(changed)),"damaged archive preserved rather than rotated");
        check(FixtureFiles.read(live).equals("new progress"),"live save never modified");
    }

    private static void automaticBackupStatus(Path root) throws Exception {
        var files = root.resolve("backup-status");
        var saves = new HostedSaves(files.toFile(), TITLE);
        var never = saves.automaticBackupStatus();
        check(never.latest() == null && !never.pending(), "fresh title reports no automatic backup");
        check(Files.notExists(files), "reading status does not create folders or take a save lock");
        var old = java.time.Instant.parse("2026-12-01T00:00:00Z");
        var recent = old.plusSeconds(100);
        try (var game = saves.openSession()) {
            saves.requestAutomaticBackup();
            var queued = saves.automaticBackupStatus();
            check(queued.latest() == null && queued.pending(), "pending is visible without the game's lock");
        }
        saves.finishAutomaticBackup(old);
        check(!saves.automaticBackupStatus().pending() && saves.automaticBackupStatus().latest() == null,
                "no save data clears the request without inventing a successful backup");
        Path live = Files.createDirectories(saves.location()).resolve(SAVE);
        FixtureFiles.write(live, "unchanged");
        saves.requestAutomaticBackup();
        saves.finishAutomaticBackup(old);
        saves.backup(); // A newer manual backup is not an automatic success.
        saves.requestAutomaticBackup();
        var queuedAgain = saves.automaticBackupStatus();
        check(old.equals(queuedAgain.latest()) && queuedAgain.pending(),
                "show the previous completed backup alongside a pending request");
        saves.finishAutomaticBackup(recent);
        var complete = saves.automaticBackupStatus();
        check(old.equals(complete.latest()) && !complete.pending(),
                "unchanged save retains previous confirmed timestamp");
        String newest = saves.backups().stream().filter(name -> name.contains("automatic_v1-" + old.toEpochMilli()))
                .findFirst().orElseThrow();
        FixtureFiles.write(saves.backupFile(newest), "damaged archive");
        check(saves.automaticBackupStatus().latest()==null, "damaged newest archive is not reported");
        check(FixtureFiles.read(live).equals("unchanged"), "status leaves the live save unchanged");
        var other = new HostedSaves(files.toFile(), "PCSF00016").automaticBackupStatus();
        check(other.latest() == null && !other.pending(), "status is scoped to the selected title");
    }

    private static void reviewedDamageRecovery(Path root) throws Exception {
        var saves=new HostedSaves(root.resolve("damage-recovery").toFile(),TITLE);
        Path folder=Files.createDirectories(saves.location());
        FixtureFiles.write(folder.resolve(SAVE),"verified");
        String name=saves.backup();
        Files.move(folder,folder.resolveSibling("fixture-old"));
        FixtureFiles.write(folder,"damaged root");
        check(!saves.inspectHealth().readable(),"invalid root detected without deleting it");
        var source=saves.recoveryBackup(name);
        var preview=saves.previewRecovery(source);
        expectFailure(()->saves.applyRecovery(source,preview,false));
        check(FixtureFiles.read(folder).equals("damaged root"),"unconfirmed recovery preserves affected root");
        saves.applyRecovery(source,preview,true);
        check(FixtureFiles.read(folder.resolve(SAVE)).equals("verified"),"confirmed recovery installs verified source");
        try(var entries=Files.list(folder.getParent())){
            Path kept=entries.filter(e->e.getFileName().toString().startsWith(".savedata-preserved-"))
                    .findFirst().orElseThrow();
            check(FixtureFiles.read(kept).equals("damaged root"),"damaged original retained exactly");
        }
    }

    private static void reviewedRestore(Path fixtures) throws Exception {
        Path files = fixtures.resolve("reviewed-restore");
        var saves = new HostedSaves(files.toFile(), TITLE);
        Path folder = Files.createDirectories(saves.location());
        Path stable = FixtureFiles.write(folder.resolve("same"), "stable");
        Path altered = FixtureFiles.write(folder.resolve("changed"), "old");
        Path incoming = FixtureFiles.write(folder.resolve("added"), "addition");
        String original = saves.backup();
        Files.delete(incoming);
        Path removed = FixtureFiles.write(folder.resolve("removed"), "keep before restore");
        FixtureFiles.write(altered, "new");
        var before = saves.backups();
        try (var lock = saves.openSession()) {
            expectFailure(() -> saves.previewRestore(original));
        }

        var preview = saves.previewRestore(original);
        check(preview.added() == 1 && preview.replaced() == 1 && preview.removed() == 1
                && preview.unchanged() == 1, "restore preview distinguishes all four effects");
        check(FixtureFiles.read(altered).equals("new") && Files.exists(removed)
                && Files.notExists(incoming) && saves.backups().equals(before),
                "dismissing a preview leaves saves and backups unchanged");
        // A same-size change, even with unchanged filesystem mtime, invalidates approval.
        var date = Files.getLastModifiedTime(altered);
        FixtureFiles.write(altered, "now");
        Files.setLastModifiedTime(altered, date);
        expectFailure(() -> saves.restoreReviewed(preview));
        check(FixtureFiles.read(altered).equals("now") && saves.backups().equals(before),
                "stale live save cannot be overwritten or trigger a safety copy");
        var fresh = saves.previewRestore(original);
        String different = saves.backup();
        Path backup = saves.backupFile(original);
        byte[] originalZip = Files.readAllBytes(backup);
        Files.copy(saves.backupFile(different), backup, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        expectFailure(() -> saves.restoreReviewed(fresh));
        check(FixtureFiles.read(altered).equals("now") && Files.exists(removed), "changed ZIP invalidates preview");
        Files.write(backup, originalZip);
        byte[] safetyValue = Files.readAllBytes(altered);
        saves.restoreReviewed(saves.previewRestore(original));
        check(FixtureFiles.read(stable).equals("stable") && FixtureFiles.read(altered).equals("old")
                && Files.exists(incoming) && Files.notExists(removed), "reviewed restore installs exactly the previewed files");
        String safety = saves.backups().stream().filter(n -> n.contains("_before-restore_")).findFirst().orElseThrow();
        try (var zip = new java.util.zip.ZipFile(saves.backupFile(safety).toFile());
             var stream = zip.getInputStream(zip.getEntry("savedata0/changed"))) {
            check(java.util.Arrays.equals(FixtureFiles.bytes(stream), safetyValue), "safety archive kept previous live bytes");
        }
        Files.write(backup, new byte[]{1, 2, 3});
        expectFailure(() -> saves.previewRestore(original));
        check(FixtureFiles.read(altered).equals("old"), "damaged ZIP preview preserves the save");
        try (var paths = Files.list(folder.getParent().getParent())) {
            check(paths.noneMatch(path -> path.getFileName().toString().startsWith(".save-restore-preview-")),
                    "completed and failed previews leave no staging folder");
        }
        // A local backup can be previewed even after the live save parent is absent.
        var missing = new HostedSaves(fixtures.resolve("reviewed-restore-no-live").toFile(), TITLE);
        Path target = missing.backupFile(different);
        Files.createDirectories(target.getParent());
        Files.copy(saves.backupFile(different), target);
        var empty = missing.previewRestore(different);
        check(empty.added() == 3 && empty.removed() == 0 && Files.notExists(missing.location().getParent()),
                "previewing an absent save does not create a live save folder");
        missing.restoreReviewed(empty);
        check(FixtureFiles.read(missing.location().resolve("changed")).equals("now"),
                "confirmed restore can create a missing live save");
    }

    private static void oversizedExistingSave(Path root) throws Exception {
        HostedSaves saves = new HostedSaves(root.resolve("oversized").toFile(), TITLE);
        Path location = saves.location();
        Files.createDirectories(location);
        Path seed = FixtureFiles.write(location.resolve(SAVE), "previous snapshot");
        String backup = saves.backup();
        Files.delete(seed);
        for (int i = 0; i < 4097; i++) Files.createDirectory(location.resolve("dir" + i));
        // Put the data after the truncated walk without relying on directory enumeration order.
        Path last;
        try (var paths = Files.walk(location)) {
            last = paths.reduce((a, b) -> b).orElseThrow();
        }
        Path original = FixtureFiles.write(last.resolve("original.dat"), "keep every byte");
        var backups = saves.backups();
        expectFailure(() -> saves.restore(backup));
        check(FixtureFiles.read(original).equals("keep every byte"), "oversized old save survives restore");
        saves.requestAutomaticBackup();
        expectFailure(saves::finishAutomaticBackup);
        check(Files.exists(location.getParent().getParent().resolve(".auto-pending")), "failed backup stays pending");
        check(saves.backups().equals(backups), "no incomplete safety backup is published");
    }

    private static void stagedTreeLimits(Path root) throws Exception {
        HostedSaves saves = new HostedSaves(root.toFile(), "PCSF00016");
        var entries = new java.util.LinkedHashMap<String, String>();
        entries.put("vita-native-title.txt", "PCSF00016");
        for (int i = 0; i < 2048; i++) entries.put("savedata0/dir" + i + "/data", "slot" + i);
        saves.importSaves(zip(entries)); // 2048 files + 2048 implicit directories.
        String backup = saves.backup();
        saves.restore(backup);
        for (int i = 0; i < 2048; i++) check(
                FixtureFiles.read(saves.location().resolve("dir" + i + "/data")).equals("slot" + i),
                "limit-size save bytes survive import, backup and restore");
        entries.put("savedata0/extra.dat", "one too many");
        var backups = saves.backups();
        expectFailure(() -> saves.importSaves(zip(entries)));
        check(!Files.exists(saves.location().resolve("extra.dat")), "4097 descendants not installed");
        expectFailure(() -> saves.importFolder((stage, bytes, limit) -> {
            for (int i = 0; i < 4096; i++) Files.createDirectory(stage.resolve("empty" + i));
            FixtureFiles.write(stage.resolve("save.dat"), "one too many");
        }));
        check(FixtureFiles.read(saves.location().resolve("dir0/data")).equals("slot0"),
                "oversized staged folder preserves the original save");
        check(saves.backups().equals(backups), "rejected staging leaves backups unchanged");
    }

    private static ByteArrayInputStream zip(Map<String, String> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new ByteArrayInputStream(bytes.toByteArray());
    }

    private static void expectFailure(SaveOperation work) throws Exception {
        try {
            work.run();
            throw new AssertionError("Expected the save operation to fail");
        } catch (IOException expected) {
            // An invalid archive or a locked save must fail before it touches the current save.
        }
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }

    private interface SaveOperation {
        void run() throws Exception;
    }
}
