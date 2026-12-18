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
            Files.writeString(location.resolve(SAVE), "original");
            Files.writeString(location.resolve(".slot0"), "slot metadata");
            String backup = saves.backup();
            try (var game = saves.openSession()) {
                expectFailure(saves::backup);
                expectFailure(saves::delete);
            }
            saves.importSaves(zip(Map.of("fs/savedata0/" + SAVE, "imported")));
            check(Files.readString(location.resolve(SAVE)).equals("imported"), "raw import");
            check(!Files.exists(location.resolve(".slot0")), "import replaces the entire save");
            check(saves.backups().stream().anyMatch(name -> name.contains("_before-import_")), "import backup");

            int backupsBeforeRejection = saves.backups().size();
            expectFailure(() -> saves.importSaves(zip(Map.of("vita-native-title.txt", "PCSE99999",
                    "savedata0/" + SAVE, "wrong game"))));
            expectFailure(() -> saves.importSaves(zip(Map.of("savedata0/" + SAVE, "untrusted",
                    "savedata0/../escape", "outside save"))));
            expectFailure(() -> saves.importSaves(zip(Map.of("other-game.dat", "wrong game"))));
            expectFailure(() -> saves.importSaves(new ByteArrayInputStream(new byte[]{1, 2, 3})));
            check(Files.readString(location.resolve(SAVE)).equals("imported"), "rejected imports preserve the current save");
            check(saves.backups().size() == backupsBeforeRejection, "rejected imports create no backup");

            Files.move(location, location.resolveSibling(".savedata-recovery"));
            try (var game = saves.openSession()) {
                check(Files.readString(location.resolve(SAVE)).equals("imported"), "recover interrupted replacement");
            }
            saves.restore(backup);
            check(Files.readString(location.resolve(".slot0")).equals("slot metadata"), "dotfile round trip");
            check(Files.readString(location.resolve(SAVE)).equals("original"), "restore original save");
            check(saves.backups().stream().anyMatch(name -> name.contains("_before-restore_")), "restore backup");
            saves.delete();
            check(!Files.exists(location), "delete current save");
            String beforeDelete = saves.backups().stream().filter(name -> name.contains("_before-delete_"))
                    .findFirst().orElseThrow();
            saves.restore(beforeDelete);
            check(Files.readString(location.resolve(SAVE)).equals("original"), "restore after deletion");

            HostedSaves secondTitle = new HostedSaves(root.toFile(), "PCSF00024");
            secondTitle.importSaves(zip(Map.of("savedata/PCSF00024/.slot0", "second title")));
            expectFailure(() -> secondTitle.importSaves(zip(Map.of("savedata/PCSE00240/.slot0", "different title"))));
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "title-scoped import preserves the second title's save");
            check(Files.readString(location.resolve(SAVE)).equals("original"), "title-scoped import preserves Muramasa");

            expectFailure(() -> secondTitle.importFolder((stage, bytes, entries) -> {}));
            expectFailure(() -> secondTitle.importFolder((stage, bytes, entries) -> {
                Files.writeString(stage.resolve(".slot0"), "partial");
                throw new IOException("Source disconnected");
            }));
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "failed folder imports preserve the current save");
            secondTitle.importFolder((stage, bytes, entries) ->
                    Files.writeString(stage.resolve(".slot0"), "copied Vita3K save"));
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("copied Vita3K save"),
                    "folder import copies the selected save");
            String previous = secondTitle.backups().stream().filter(name -> name.contains("_before-import_"))
                    .findFirst().orElseThrow();
            secondTitle.restore(previous);
            check(Files.readString(secondTitle.location().resolve(".slot0")).equals("second title"),
                    "folder import backs up the previous save");

            HostedSaves meatBoy = new HostedSaves(root.toFile(), "PCSE00769");
            String slot = "slot metadata" + "\0".repeat(844 - "slot metadata".length());
            meatBoy.importSaves(zip(Map.of("PCSE00769/", "", "PCSE00769/SAVEBLOCK_00.DAT", "game data",
                    "PCSE00769/SlotParam_0.bin", slot, "PCSE00769/sce_sys/param.sfo", "metadata")));
            check(Files.readString(meatBoy.location().resolve("SAVEBLOCK_00.DAT")).equals("game data"),
                    "top-level title ZIP unpacks directly into the save directory");
            check(Files.readString(meatBoy.location().resolve(".slot0")).equals(slot), "Vita3K slot converted");
            expectFailure(() -> meatBoy.importSaves(zip(Map.of(
                    "PCSE00769/SAVEBLOCK_00.DAT", "wrong data", "PCSE99999/save.dat", "other title"))));
            check(Files.readString(meatBoy.location().resolve("SAVEBLOCK_00.DAT")).equals("game data"),
                    "mixed-title ZIP preserves the current save");
            check(!meatBoy.importFolderIfMissing((stage, bytes, entries) -> {
                throw new AssertionError("automatic import opened a save with existing progress");
            }), "automatic import skips existing saves");

            HostedSaves futureBuild = new HostedSaves(root.toFile(), "PCSE00756");
            check(futureBuild.importFolderIfMissing((stage, bytes, entries) -> {
                Files.writeString(stage.resolve("save.dat"), "before build");
                Files.writeString(stage.resolve("SlotParam_1.bin"), slot);
                Files.writeString(stage.resolve(".slot1"), "native slot");
            }), "automatic import stages a save before the title is built");
            check(Files.readString(futureBuild.location().resolve(".slot1")).equals("native slot"),
                    "automatic import preserves a supplied native slot");
            automaticRetention(root);
            automaticBackupStatus(root);
            reviewedRestore(root);
            verifiedExport(root);
            oversizedExistingSave(root);
            stagedTreeLimits(root);
            System.out.println("Hosted save tests passed.");
        } finally {
            try (var files = Files.walk(root)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void verifiedExport(Path root) throws Exception {
        var saves = new HostedSaves(root.resolve("before-transfer").toFile(), TITLE);
        Path live = Files.createDirectories(saves.location()).resolve(SAVE);
        Files.writeString(live, "exact saved progress");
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
        check(Files.mismatch(live, disposable.location().resolve(SAVE)) == -1, "verified export restores exact bytes");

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
        check(Files.readString(live).equals("exact saved progress"), "live save was not changed");
    }

    private static void automaticRetention(Path root) throws Exception {
        var now = java.time.Instant.parse("2026-12-17T00:00:00Z");
        var saves = new HostedSaves(root.resolve("retention").toFile(), TITLE);
        Path live = Files.createDirectories(saves.location()).resolve(SAVE);
        Files.writeString(live, "live");
        check(saves.reviewAutomaticBackups(now).isEmpty(), "no backup folder, no cleanup");
        String manual = saves.backup();
        Path manualFile = saves.backupFile(manual);
        Path local = manualFile.getParent();
        Path legacy = local.resolve("2024-12-01_00-00-00_" + TITLE + "_automatic_aabb2233.zip");
        Files.copy(manualFile, legacy);
        Path forged = local.resolve("2024-12-01_00-00-00_" + TITLE
                + "_automatic_v1-1733011200000-12345678-1234-1234-1234-123456789abc.zip");
        Files.copy(manualFile, forged); // A filename alone is never enough.
        var automatic = new java.util.ArrayList<String>();
        for (int age : new int[]{90, 89, 88, 87, 86, 85, 84, 5}) {
            saves.requestAutomaticBackup();
            var created = now.minus(age, java.time.temporal.ChronoUnit.DAYS);
            saves.finishAutomaticBackup(created);
            String name = saves.backups().stream().filter(file -> file.contains("_automatic_v1-" + created.toEpochMilli()))
                    .findFirst().orElseThrow();
            automatic.add(name);
            Files.setLastModifiedTime(saves.backupFile(name), java.nio.file.attribute.FileTime.from(created));
            if (automatic.size() <= 5)
                check(saves.reviewAutomaticBackups(now).isEmpty(), "five or fewer backups must not be offered");
        }
        check(saves.backups().containsAll(automatic), "automatic snapshot creation never prunes");
        var preview = saves.reviewAutomaticBackups(now);
        check(preview.size() == 3, "only three older marked snapshots are eligible");
        check(preview.stream().allMatch(item -> Files.exists(local.resolve(item.name()))), "review does not delete");
        Path first = saves.backupFile(automatic.get(0));
        Path second = saves.backupFile(automatic.get(1));
        Path mirror = Files.copy(first, root.resolve("external-copy.zip"));
        byte[] externalBytes = Files.readAllBytes(mirror);
        Files.setLastModifiedTime(second, java.nio.file.attribute.FileTime.from(now));
        try (var busy = saves.openSession()) {
            expectFailure(() -> saves.removeReviewedAutomaticBackups(preview, now));
        }
        var result = saves.removeReviewedAutomaticBackups(preview, now);
        check(result.removed() == 2 && result.skipped() == 1, "only unchanged approved items removed");
        check(Files.notExists(first) && Files.exists(second), "leave changed backup intact");
        check(Files.exists(manualFile) && Files.exists(legacy) && Files.exists(forged), "manual, legacy, ambiguous kept");
        check(java.util.Arrays.equals(Files.readAllBytes(mirror), externalBytes), "external copied backup is unchanged");
        check(Files.readString(live).equals("live"), "live save untouched");
        check(automatic.subList(3, 8).stream().allMatch(savesFile -> Files.exists(local.resolve(savesFile))),
                "keep five newest marked backups");
        saves.restore(automatic.get(7));
        check(Files.readString(live).equals("live"), "marked backups still restore through the normal ZIP path");
        check(saves.backups().stream().anyMatch(name -> name.contains("_before-restore_")),
                "safety backup from restoring remains available");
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
        Files.writeString(live, "unchanged");
        saves.requestAutomaticBackup();
        saves.finishAutomaticBackup(old);
        saves.backup(); // A newer manual backup is not an automatic success.
        saves.requestAutomaticBackup();
        var queuedAgain = saves.automaticBackupStatus();
        check(old.equals(queuedAgain.latest()) && queuedAgain.pending(),
                "show the previous completed backup alongside a pending request");
        saves.finishAutomaticBackup(recent);
        var complete = saves.automaticBackupStatus();
        check(recent.equals(complete.latest()) && !complete.pending(),
                "last completed automatic backup uses its recorded timestamp");
        String newest = saves.backups().stream().filter(name -> name.contains("automatic_v1-" + recent.toEpochMilli()))
                .findFirst().orElseThrow();
        Files.writeString(saves.backupFile(newest), "damaged archive");
        check(old.equals(saves.automaticBackupStatus().latest()), "unrecognized newest archive is not reported");
        check(Files.readString(live).equals("unchanged"), "status leaves the live save unchanged");
        var other = new HostedSaves(files.toFile(), "PCSF00016").automaticBackupStatus();
        check(other.latest() == null && !other.pending(), "status is scoped to the selected title");
    }

    private static void reviewedRestore(Path fixtures) throws Exception {
        Path files = fixtures.resolve("reviewed-restore");
        var saves = new HostedSaves(files.toFile(), TITLE);
        Path folder = Files.createDirectories(saves.location());
        Path stable = Files.writeString(folder.resolve("same"), "stable");
        Path altered = Files.writeString(folder.resolve("changed"), "old");
        Path incoming = Files.writeString(folder.resolve("added"), "addition");
        String original = saves.backup();
        Files.delete(incoming);
        Path removed = Files.writeString(folder.resolve("removed"), "keep before restore");
        Files.writeString(altered, "new");
        var before = saves.backups();
        try (var lock = saves.openSession()) {
            expectFailure(() -> saves.previewRestore(original));
        }

        var preview = saves.previewRestore(original);
        check(preview.added() == 1 && preview.replaced() == 1 && preview.removed() == 1
                && preview.unchanged() == 1, "restore preview distinguishes all four effects");
        check(Files.readString(altered).equals("new") && Files.exists(removed)
                && Files.notExists(incoming) && saves.backups().equals(before),
                "dismissing a preview leaves saves and backups unchanged");
        // A same-size change, even with unchanged filesystem mtime, invalidates approval.
        var date = Files.getLastModifiedTime(altered);
        Files.writeString(altered, "now");
        Files.setLastModifiedTime(altered, date);
        expectFailure(() -> saves.restoreReviewed(preview));
        check(Files.readString(altered).equals("now") && saves.backups().equals(before),
                "stale live save cannot be overwritten or trigger a safety copy");
        var fresh = saves.previewRestore(original);
        String different = saves.backup();
        Path backup = saves.backupFile(original);
        byte[] originalZip = Files.readAllBytes(backup);
        Files.copy(saves.backupFile(different), backup, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        expectFailure(() -> saves.restoreReviewed(fresh));
        check(Files.readString(altered).equals("now") && Files.exists(removed), "changed ZIP invalidates preview");
        Files.write(backup, originalZip);
        byte[] safetyValue = Files.readAllBytes(altered);
        saves.restoreReviewed(saves.previewRestore(original));
        check(Files.readString(stable).equals("stable") && Files.readString(altered).equals("old")
                && Files.exists(incoming) && Files.notExists(removed), "reviewed restore installs exactly the previewed files");
        String safety = saves.backups().stream().filter(n -> n.contains("_before-restore_")).findFirst().orElseThrow();
        try (var zip = new java.util.zip.ZipFile(saves.backupFile(safety).toFile());
             var stream = zip.getInputStream(zip.getEntry("savedata0/changed"))) {
            check(java.util.Arrays.equals(stream.readAllBytes(), safetyValue), "safety archive kept previous live bytes");
        }
        Files.write(backup, new byte[]{1, 2, 3});
        expectFailure(() -> saves.previewRestore(original));
        check(Files.readString(altered).equals("old"), "damaged ZIP preview preserves the save");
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
        check(Files.readString(missing.location().resolve("changed")).equals("now"),
                "confirmed restore can create a missing live save");
    }

    private static void oversizedExistingSave(Path root) throws Exception {
        HostedSaves saves = new HostedSaves(root.resolve("oversized").toFile(), TITLE);
        Path location = saves.location();
        Files.createDirectories(location);
        Path seed = Files.writeString(location.resolve(SAVE), "previous snapshot");
        String backup = saves.backup();
        Files.delete(seed);
        for (int i = 0; i < 4097; i++) Files.createDirectory(location.resolve("dir" + i));
        // Put the data after the truncated walk without relying on directory enumeration order.
        Path last;
        try (var paths = Files.walk(location)) {
            last = paths.reduce((a, b) -> b).orElseThrow();
        }
        Path original = Files.writeString(last.resolve("original.dat"), "keep every byte");
        var backups = saves.backups();
        expectFailure(() -> saves.restore(backup));
        check(Files.readString(original).equals("keep every byte"), "oversized old save survives restore");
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
                Files.readString(saves.location().resolve("dir" + i + "/data")).equals("slot" + i),
                "limit-size save bytes survive import, backup and restore");
        entries.put("savedata0/extra.dat", "one too many");
        var backups = saves.backups();
        expectFailure(() -> saves.importSaves(zip(entries)));
        check(!Files.exists(saves.location().resolve("extra.dat")), "4097 descendants not installed");
        expectFailure(() -> saves.importFolder((stage, bytes, limit) -> {
            for (int i = 0; i < 4096; i++) Files.createDirectory(stage.resolve("empty" + i));
            Files.writeString(stage.resolve("save.dat"), "one too many");
        }));
        check(Files.readString(saves.location().resolve("dir0/data")).equals("slot0"),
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
