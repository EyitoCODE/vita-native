package dev.vitanative.library;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** No Android context, native execution or real game data. Only the descriptor and ELF header are read. */
public final class PreparedCompilerTest {
    private static final String TITLE = "PCSE99999", TOKEN = "a".repeat(64);
    private static final PreparedPlay.Edition EDITION = new PreparedPlay.Edition(TITLE, "01.00", 1, TOKEN);

    private interface Operation { void run() throws Exception; }

    private static void reject(Operation operation) throws Exception {
        try { operation.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Unexpected acceptance");
    }

    private static void check(boolean valid) {
        if (!valid) throw new AssertionError();
    }

    private static void checkpointRecovery(Path root, Path modules) throws Exception {
        String job = java.util.UUID.randomUUID().toString();
        String token = java.util.UUID.randomUUID().toString();
        var plan = new BuildQueueRecovery.Plan(job, PreparedCheckpoint.digest("profile", "source"), 2, 3, true, false);
        var active = new BuildQueueRecovery.Entry(TITLE, BuildQueueRecovery.Kind.PREPARED,
                BuildQueueRecovery.Stage.ACTIVE, token, "01.00", plan);
        var waiting = new BuildQueueRecovery.Entry(TITLE, active.kind(), BuildQueueRecovery.Stage.WAITING,
                null, "01.00", plan);
        check(BuildQueueRecovery.Entry.parse(active.encode()).equals(active));
        check(BuildQueueRecovery.Entry.parse(waiting.encode()).equals(waiting));
        check(!waiting.encode().contains("source"));
        check(!plan.source().equals(PreparedCheckpoint.digest("profiles", "ource")));
        Path work = Files.createDirectory(PreparedCheckpoint.workspace(root, TITLE, job));
        Path compiled = Files.createDirectories(work.resolve("compiled/modules"));
        try (var paths = Files.list(modules)) {
            for (Path file : paths.collect(java.util.stream.Collectors.toList()))
                Files.copy(file, compiled.resolve(file.getFileName()));
        }
        var dest = Files.createDirectory(root.resolve("copy"));
        check(PreparedCheckpoint.restore(root, dest, active, EDITION, "input", () -> {}) == null);
        check(!PreparedDataMatch.verifyModules(compiled.getParent(), () -> {}));
        PreparedCheckpoint.seal(work, Files.createDirectory(work.resolve("proof")), plan, EDITION, "input", () -> {});
        check(PreparedDataMatch.verifyModules(compiled.getParent(), () -> {}));
        check(PreparedCheckpoint.restore(root, dest, waiting, EDITION, "input", () -> {}) == null);
        check(PreparedCheckpoint.restore(root, dest, active, EDITION, "other", () -> {}) == null);
        var retry = new BuildQueueRecovery.Plan(java.util.UUID.randomUUID().toString(), plan.source(), 1, 1, true, false);
        var carried = PreparedCheckpoint.remember(root, retry, active);
        check(job.equals(carried.fallback()));
        check(PreparedCheckpoint.remember(root, retry, waiting).fallback() == null);
        var queuedAgain = new BuildQueueRecovery.Entry(TITLE, active.kind(), waiting.stage(), null, "01.00", carried);
        check(BuildQueueRecovery.Entry.parse(queuedAgain.encode()).equals(queuedAgain));
        var twice = new BuildQueueRecovery.Entry(TITLE, active.kind(), active.stage(),
                java.util.UUID.randomUUID().toString(), "01.00", carried);
        for (var review : java.util.List.of(queuedAgain, twice)) {
            var temp = Files.createTempDirectory(root, "valid");
            check(PreparedCheckpoint.restore(root, temp, review, EDITION, "input", () -> {}) != null);
            check(PreparedCheckpoint.restore(root, Files.createTempDirectory(root, "invalid"), review,
                    EDITION, "other", () -> {}) == null);
        }
        var torn = Files.createDirectory(PreparedCheckpoint.workspace(root, TITLE, retry.id()));
        Files.createDirectories(torn.resolve("compiled/modules"));
        var third = new BuildQueueRecovery.Plan(java.util.UUID.randomUUID().toString(), plan.source(), 1, 1, true, false);
        for (String invalid : java.util.List.of("0".repeat(63), "z".repeat(64), "0".repeat(65))) {
            Files.writeString(torn.resolve("compile.sha256"), invalid);
            check(job.equals(PreparedCheckpoint.remember(root, third, twice).fallback()));
        }
        var space = new java.util.concurrent.atomic.AtomicLong();
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var scratch = root.resolve("preflight");
        check(BuildWorkspaceFiles.openWorkspace(scratch, space::get, minimum -> {
            check(!Files.exists(scratch) && minimum == BuildWorkspaceFiles.REQUIRED_SPACE_BYTES);
            if (attempts.incrementAndGet() == 2) space.set(minimum);
        }).equals(scratch) && attempts.get() == 2);
        reject(() -> BuildWorkspaceFiles.openWorkspace(scratch, space::get, n -> { throw new AssertionError(); }));
        var changed = new PreparedPlay.Edition(TITLE, "01.00", 2, TOKEN);
        check(PreparedCheckpoint.restore(root, dest, active, changed, "input", () -> {}) == null);
        var restored = PreparedCheckpoint.restore(root, dest, active, EDITION, "input", () -> {});
        check(restored != null);
        PreparedPlay.verify(restored.resolve("modules"), EDITION);
        byte[] changedImage = Files.readAllBytes(compiled.resolve("game.img"));
        changedImage[0] ^= 8;
        Files.write(compiled.resolve("game.img"), changedImage);
        reject(() -> PreparedDataMatch.verifyModules(compiled.getParent(), () -> {}));
        Files.write(compiled.resolveSibling("modules.sha256"), new byte[33]);
        reject(() -> PreparedDataMatch.verifyModules(compiled.getParent(), () -> {}));
        check(PreparedCheckpoint.restore(root, dest, active, EDITION, "input", () -> {}) == null);
        check(Files.readAllBytes(restored.resolve("modules/game.img"))[0] == 1);
        Files.write(work.resolve("compile.sha256"), new byte[65]);
        check(PreparedCheckpoint.restore(root, dest, active, EDITION, "input", () -> {}) == null);
    }

    private static javax.crypto.Mac fixtureKey(int value) throws Exception {
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        var key = new byte[32];
        key[0] = (byte) value;
        mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
        return mac;
    }

    private static void backup(Path title, Path scratch) throws Exception {
        Path live = PreparedPlay.modules(title);
        check(PreparedBuildBackup.transferEligible(title, EDITION, 2, TOKEN));
        // The current UI must follow the exact transfer identity, not the launch-only prior.
        check(!PreparedBuildBackup.transferEligible(title, EDITION, 2, "b".repeat(64)));
        check(!PreparedBuildBackup.transferEligible(title, EDITION, 2, null));
        check(!PreparedBuildBackup.transferEligible(title, null, 2, TOKEN));
        check(!PreparedBuildBackup.transferEligible(title,
                new PreparedPlay.Edition(TITLE, "02.00", 1, TOKEN), 2, TOKEN));
        check(!PreparedBuildBackup.transferEligible(scratch, EDITION, 2, TOKEN));
        var zip = new ByteArrayOutputStream();
        String identity = PreparedBuildBackup.identity(title, EDITION, false);
        HostedBuildArchive.write(zip, live, identity, fixtureKey(1));
        byte[] bytes = zip.toByteArray();
        HostedBuildArchive.readPrepared(new java.io.ByteArrayInputStream(bytes), null, identity, fixtureKey(1), 2L << 30);
        reject(() -> HostedBuildArchive.readPrepared(new java.io.ByteArrayInputStream(bytes), null, identity, fixtureKey(1), 1));
        reject(() -> PreparedBuildBackup.review(title, EDITION, true));
        Path original = Files.move(live, scratch.resolve("retained-test-modules"));
        // An exact generation retains its restore action even with missing modules;
        // an older launch-only generation cannot go to a picker for either operation.
        check(PreparedBuildBackup.transferEligible(title, EDITION, 2, TOKEN));
        check(!PreparedBuildBackup.transferEligible(title, EDITION, 2, "b".repeat(64)));
        check(identity.equals(PreparedBuildBackup.identity(title, EDITION, true)));
        var different = new PreparedPlay.Edition(TITLE, "02.00", 1, TOKEN);
        reject(() -> PreparedBuildBackup.identity(title, different, true));
        reject(() -> PreparedBuildBackup.restore(new java.io.ByteArrayInputStream(bytes), title, EDITION,
                identity, fixtureKey(2), () -> {}));
        reject(() -> PreparedBuildBackup.restore(new java.io.ByteArrayInputStream(bytes), title, EDITION,
                identity, fixtureKey(1), () -> { throw new IOException("Profile changed"); }));
        check(Files.notExists(live));
        var inconsistent = new ByteArrayOutputStream();
        Files.write(original.resolve("game.img"), new byte[]{2});
        HostedBuildArchive.write(inconsistent, original, identity, fixtureKey(1));
        reject(() -> PreparedBuildBackup.restore(new java.io.ByteArrayInputStream(inconsistent.toByteArray()), title,
                EDITION, identity, fixtureKey(1), () -> {}));
        check(Files.notExists(live));
        PreparedBuildBackup.restore(new java.io.ByteArrayInputStream(bytes), title, EDITION, identity, fixtureKey(1), () -> {});
        check(PreparedDataMatch.verifyModules(live.getParent(), () -> {}));
        check(Files.readAllBytes(live.resolve("game.img"))[0] == 1);
        reject(() -> PreparedBuildBackup.restore(new java.io.ByteArrayInputStream(bytes), title, EDITION,
                identity, fixtureKey(1), () -> {}));
    }

    private static void legacyPkgRebuild(Path sandbox, Path moduleFixture) throws Exception {
        Files.createDirectory(sandbox);
        // Exercise actual staged publication, commit recovery, and each interrupted
        // transaction phase; preserve per-profile save, backup, DLC, and legacy module bytes.
        for (boolean hadData : new boolean[]{true, false}) {
            for (String interruption : new String[]{"", "journal", "previous", "data", "slot"}) {
                Path base = Files.createTempDirectory(sandbox, "legacy-");
                Path root = Files.createDirectories(base.resolve("games").resolve(TITLE));
                Files.createDirectories(root.resolve("fs/savedata-default"));
                FixtureFiles.write(root.resolve("fs/savedata-default/progress"), "save");
                Files.createDirectories(root.resolve("save-backups"));
                FixtureFiles.write(root.resolve("save-backups/copy"), "backup");
                Files.createDirectories(root.resolve("modules"));
                FixtureFiles.write(root.resolve("modules/legacy"), "old module");
                Files.createDirectories(root.resolve("fs/addcont"));
                FixtureFiles.write(root.resolve("fs/addcont/content"), "dlc");
                if (hadData) {
                    Files.createDirectories(root.resolve("fs/app0"));
                    FixtureFiles.write(root.resolve("fs/app0/old"), "old game");
                }
                String reviewed = LegacyPkgPublication.reviewToken(root);
                check(reviewed != null);
                Path staged = base.resolve("stage");
                Path modules = Files.createDirectories(staged.resolve("modules"));
                try (var paths = Files.list(moduleFixture)) {
                    for (Path p : paths.toList()) Files.copy(p, modules.resolve(p.getFileName()));
                }
                Path app0 = Files.createDirectories(base.resolve("data/sce_sys")).getParent();
                FixtureFiles.write(app0.resolve("sce_sys/param.sfo"), "fixture");
                FixtureFiles.write(app0.resolve("new"), "new game");
                Path ready = base.resolve("ready");
                PreparedPlay.publish(ready, staged, EDITION, app0);
                if (interruption.isEmpty()) {
                    LegacyPkgPublication.publish(root, ready.resolve(TITLE), EDITION, reviewed);
                } else {
                    reject(() -> LegacyPkgPublication.publish(root, ready.resolve(TITLE), EDITION, reviewed, p -> {
                        if (p.equals(interruption)) throw new IOException("simulated interruption");
                    }));
                    check(LegacyPkgPublication.pending(root));
                    GameUpdate.recover(root);
                    GameUpdate.recover(root); // Idempotent on a subsequent open.
                }
                check(!Files.exists(root.resolve(".update")));
                check(Files.readString(root.resolve("fs/savedata-default/progress")).equals("save"));
                check(Files.readString(root.resolve("save-backups/copy")).equals("backup"));
                check(Files.readString(root.resolve("modules/legacy")).equals("old module"));
                check(Files.readString(root.resolve("fs/addcont/content")).equals("dlc"));
                boolean committed = interruption.isEmpty() || interruption.equals("slot");
                if (committed) {
                    check(EDITION.equals(PreparedPlay.recordedEdition(root, TITLE)));
                    check(Files.readString(root.resolve("fs/app0/new")).equals("new game"));
                    if (hadData) {
                        try (var dirs = Files.list(root)) {
                            Path retained = dirs.filter(p -> p.getFileName().toString().startsWith("legacy-pkg-backup-")).findFirst().orElseThrow();
                            check(Files.readString(retained.resolve("previous-app0/old")).equals("old game"));
                        }
                    }
                    check(LegacyPkgPublication.reviewToken(root) == null);
                } else {
                    check(!PreparedPlay.ownsSlot(root));
                    check(hadData ? Files.readString(root.resolve("fs/app0/old")).equals("old game")
                            : Files.notExists(root.resolve("fs/app0")));
                }
            }
        }
        System.out.println("Legacy PKG rebuild: 10 commit/interruption scenarios preserved saves and original data.");
    }

    private static void legacyPlainMigration(Path sandbox, Path moduleFixture) throws Exception {
        Files.createDirectory(sandbox);
        for (String action : new String[]{"", "journal", "previous", "data", "slot", "metadata", "new-corrupt", "committed-corrupt", "old-missing"}) {
            Path base = Files.createTempDirectory(sandbox, "plain-");
            Path root = Files.createDirectories(base.resolve("games").resolve(TITLE));
            Path old = Files.createDirectories(root.resolve("fs/app0/sce_sys")).getParent();
            Files.write(old.resolve("sce_sys/param.sfo"), BuildSourceInfoTest.sfo(TITLE, "Old fixture", "01.00"));
            FixtureFiles.write(old.resolve("eboot.bin"), "old executable");
            FixtureFiles.write(root.resolve("fs/app0.id"), TITLE);
            Files.createDirectories(root.resolve("fs/savedata-default"));
            FixtureFiles.write(root.resolve("fs/savedata-default/progress"), "save");
            Files.createDirectories(root.resolve("save-backups"));
            FixtureFiles.write(root.resolve("save-backups/copy"), "backup");
            Files.createDirectories(root.resolve("modules"));
            FixtureFiles.write(root.resolve("modules/legacy"), "old module");
            Files.createDirectories(root.resolve("fs/addcont"));
            FixtureFiles.write(root.resolve("fs/addcont/content"), "dlc");
            String reviewed = LegacyPkgPublication.plainReviewToken(root, TITLE, "01.00");
            check(reviewed != null && LegacyPkgPublication.plainReviewToken(root, TITLE, "01.01") == null);
            check(LegacyPkgPublication.plainReviewToken(root, "PCSE00240", "01.00") == null);
            Path stage = base.resolve("stage");
            Path modules = Files.createDirectories(stage.resolve("modules"));
            try (var paths = Files.list(moduleFixture)) {
                for (Path p : paths.toList()) Files.copy(p, modules.resolve(p.getFileName()));
            }
            Path app0 = Files.createDirectories(base.resolve("data/sce_sys")).getParent();
            Files.write(app0.resolve("sce_sys/param.sfo"), BuildSourceInfoTest.sfo(TITLE, "New fixture", "01.00"));
            FixtureFiles.write(app0.resolve("eboot.bin"), "new executable");
            Files.write(stage.resolve("modules.sha256"), PreparedDataMatch.fingerprint(modules, () -> {}));
            PreparedDataMatch.stamp(stage, PreparedDataMatch.fingerprint(app0, () -> {}));
            Path ready = base.resolve("ready");
            PreparedPlay.publish(ready, stage, EDITION, app0);
            Path replacement = ready.resolve(TITLE);
            if (action.equals("metadata")) {
                Files.write(old.resolve("sce_sys/param.sfo"), BuildSourceInfoTest.sfo(TITLE, "Changed fixture", "01.00"));
                reject(() -> LegacyPkgPublication.publishPlain(root, replacement, EDITION, reviewed, () -> {}));
            } else if (action.equals("new-corrupt")) {
                FixtureFiles.write(replacement.resolve("fs/app0/eboot.bin"), "corrupt source");
                reject(() -> LegacyPkgPublication.publishPlain(root, replacement, EDITION, reviewed, () -> {}));
            } else if (action.isEmpty()) {
                LegacyPkgPublication.publishPlain(root, replacement, EDITION, reviewed, () -> {});
            } else {
                String phase = action.equals("committed-corrupt") || action.equals("old-missing") ? "slot" : action;
                reject(() -> LegacyPkgPublication.publishPlain(root, replacement, EDITION, reviewed, () -> {}, p -> {
                    if (p.equals(phase)) throw new IOException("simulated interruption");
                }));
                check(LegacyPkgPublication.pendingPlain(root));
                check(LegacyPkgPublication.pendingPlainReview(root) != null);
                if (action.equals("committed-corrupt")) {
                    FixtureFiles.write(root.resolve("fs/app0/eboot.bin"), "tampered after commit");
                    reject(() -> GameUpdate.recover(root));
                    check(Files.readString(root.resolve(".update/previous-app0/eboot.bin")).equals("old executable"));
                } else if (action.equals("old-missing")) {
                    Files.move(root.resolve(".update/previous-app0"), base.resolve("untouched-original"));
                    reject(() -> GameUpdate.recover(root));
                    check(Files.readString(base.resolve("untouched-original/eboot.bin")).equals("old executable"));
                } else {
                    GameUpdate.recover(root); GameUpdate.recover(root);
                }
            }
            check(Files.readString(root.resolve("fs/savedata-default/progress")).equals("save"));
            check(Files.readString(root.resolve("save-backups/copy")).equals("backup"));
            check(Files.readString(root.resolve("modules/legacy")).equals("old module"));
            check(Files.readString(root.resolve("fs/addcont/content")).equals("dlc"));
            if (action.equals("committed-corrupt") || action.equals("old-missing")) {
                check(LegacyPkgPublication.pendingPlain(root));
            } else if (action.isEmpty() || action.equals("slot")) {
                check(!LegacyPkgPublication.pendingPlain(root) && EDITION.equals(PreparedPlay.recordedEdition(root, TITLE)));
                check(Files.readString(root.resolve("fs/app0/eboot.bin")).equals("new executable"));
                try (var dirs = Files.list(root)) {
                    Path retained = dirs.filter(p -> p.getFileName().toString().startsWith("legacy-plain-backup-")).findFirst().orElseThrow();
                    check(Files.readString(retained.resolve("previous-app0/eboot.bin")).equals("old executable"));
                    check(retained.resolve("previous-app0").equals(LegacyPkgPublication.committedPlainOriginal(root)));
                    Path marker = retained.resolve(LegacyPkgPublication.PLAIN);
                    byte[] savedMarker = Files.readAllBytes(marker);
                    Files.writeString(marker,"unknown retained marker");
                    check(LegacyPkgPublication.committedPlainOriginal(root) == null);
                    Files.write(marker,savedMarker);
                    check(retained.resolve("previous-app0").equals(LegacyPkgPublication.committedPlainOriginal(root)));
                }
            } else {
                check(LegacyPkgPublication.committedPlainOriginal(root) == null);
                check(!LegacyPkgPublication.pendingPlain(root) && !PreparedPlay.ownsSlot(root));
                check(Files.readString(root.resolve("fs/app0/eboot.bin")).equals("old executable"));
            }
        }
        System.out.println("Classic plain rebuild: nine publication, interruption, stale and corruption cases passed.");
    }

    private static void exactStockMigrationPolicy(Path sandbox) throws Exception {
        var game = PlainStartupSelection.Origin.GAME;
        var firmware = PlainStartupSelection.Origin.FIRMWARE;
        var picks = java.util.List.of(new PlainStartupSelection.Pick("libc", game),
                new PlainStartupSelection.Pick("libgxm_es4", firmware), new PlainStartupSelection.Pick("libgpu_es4", firmware),
                new PlainStartupSelection.Pick("libfios2", game));
        var hashes = java.util.List.of("3689dad1a200c53abb5b946dd5007768dfdf20555a05660ce7050553168f1058",
                "2af77400b18f6b2b29989ad52c9503ef1542cf1e19c977ed2c852faafeabd293",
                "30ca3f547edfa5e26eb9600c2645fbb922497b1fd48803106554bd74cac11843",
                "a469bbf1999a647de28dd155cfbfd29b5b0dbbee9992e971ee83f4d5b3f67f7c");
        var available = new java.util.HashMap<PlainStartupSelection.Pick,PlainStartupSelection.Candidate>();
        for(int i=0;i<picks.size();i++)available.put(picks.get(i),new PlainStartupSelection.Candidate(hashes.get(i),1024));
        var inventory = new PlainStartupSelection.Inventory(LegacyStockMigration.MAIN, LegacyStockMigration.MAIN_BYTES,
                "b".repeat(64), "c".repeat(64), java.util.List.of(), available);
        var selection = LegacyStockMigration.select(inventory);
        check(LegacyStockMigration.exactSelection(selection) && picks.equals(selection.picks()));
        check(!LegacyStockMigration.exactSelection(null));
        var wrongMain = new PlainStartupSelection.Inventory("d".repeat(64), LegacyStockMigration.MAIN_BYTES,
                "b".repeat(64), "c".repeat(64), java.util.List.of(), available);
        reject(() -> LegacyStockMigration.select(wrongMain));
        available.put(picks.get(3),new PlainStartupSelection.Candidate("e".repeat(64),1024));
        var wrongPair = new PlainStartupSelection.Inventory(LegacyStockMigration.MAIN, LegacyStockMigration.MAIN_BYTES,
                "b".repeat(64), "c".repeat(64), java.util.List.of(), available);
        reject(() -> LegacyStockMigration.select(wrongPair));
        available.remove(picks.get(0));
        var missing = new PlainStartupSelection.Inventory(LegacyStockMigration.MAIN, LegacyStockMigration.MAIN_BYTES,
                "b".repeat(64), "c".repeat(64), java.util.List.of(), available);
        reject(() -> LegacyStockMigration.select(missing));
        check(!PreparedBuildRequest.supportsTarget(HostedBuild.TITLE,false) && !PreparedBuildRequest.supportsTarget(HostedBuild.TITLE,true));
        check(!PreparedBuildRequest.supportsTarget(TITLE,true));
        Path root = Files.createDirectories(sandbox.resolve(HostedBuild.TITLE));
        Path app0 = Files.createDirectories(root.resolve("fs/app0/sce_sys")).getParent();
        FixtureFiles.write(root.resolve("fs/app0.id"), LegacyStockMigration.DATA_ID);
        FixtureFiles.write(app0.resolve("eboot.bin"), "original raw wrapper fixture");
        Files.write(app0.resolve("sce_sys/param.sfo"), BuildSourceInfoTest.sfo(HostedBuild.TITLE,"Synthetic stock fixture","01.00"));
        Files.createDirectories(root.resolve("modules"));
        FixtureFiles.write(root.resolve("modules").resolve(HostedBuild.MODULE),"old compiled stub");
        for(String name:HostedBuild.IMAGES)FixtureFiles.write(root.resolve("modules").resolve(name),"old image stub");
        check(LegacyClassic.inspectStock(root,HostedBuild.TITLE,LegacyStockMigration.DATA_ID,HostedBuild.MODULE).compiledFiles());
        check(LegacyPkgPublication.plainReviewToken(root,HostedBuild.TITLE,"01.00")==null);
        // Exact length is not a digest or a plaintext identity. No synthetic code can impersonate the original stock input.
        Files.write(app0.resolve("eboot.bin.elf"),new byte[(int)LegacyStockMigration.MAIN_BYTES]);
        check(LegacyStockMigration.oldPlainMain(root).equals(app0.resolve("eboot.bin.elf")));
        check(LegacyPkgPublication.plainReviewToken(root,HostedBuild.TITLE,"01.00")==null);
        check(LegacyPkgPublication.plainReviewToken(root,HostedBuild.TITLE,"01.01")==null);
        check(Files.readString(app0.resolve("eboot.bin")).equals("original raw wrapper fixture"));
        check(Files.readString(root.resolve("modules").resolve(HostedBuild.MODULE)).equals("old compiled stub"));
        check(!PreparedPlay.ownsSlot(root));
        System.out.println("Exact stock migration policy: fixed four hashes, missing/changed executable, reserved target and original preservation checks passed.");
    }

    private static void packageDiagnostics() {
        var extract = PkgInstallerDiagnostics.Phase.EXTRACT;
        var license = PkgInstallerDiagnostics.Phase.LICENSE_PREPARATION;
        var cases = new String[][] {
                {"invalid_package", "invalid or unsupported package"},
                {"metadata_mismatch", "mismatched package metadata"},
                {"access", "input access failure"}, {"storage", "storage failure"},
                {"invalid_license", "invalid license"}, {"license_mismatch", "license did not match"},
                {"preparation", "game-file preparation failed"}, {"executable_format", "unsupported executable format"},
                {"unknown", "could not identify a specific reason"}};
        for (var c : cases) {
            var diagnostic = new PkgInstallerDiagnostics(license);
            diagnostic.accept("private provider /not/a/real/file opaque license bytes");
            diagnostic.accept("VN_PKG_ERROR v1 reason=" + c[0]);
            check(diagnostic.report().contains(c[1]) && diagnostic.report().contains("Checking the selected license"));
            check(!diagnostic.report().contains("private provider") && !diagnostic.report().contains("/not/a/real/file"));
        }
        for (var phase : PkgInstallerDiagnostics.Phase.values()) {
            check(PkgInstallerDiagnostics.stopped(phase).startsWith("PKG input stage: "));
        }
        check(PkgInstallerDiagnostics.stopped(null).isEmpty());
        var extraction = new PkgInstallerDiagnostics(extract);
        extraction.accept("VN_PKG_ERROR v1 reason=invalid_package");
        check(extraction.report().contains("Extracting the selected package") && extraction.report().contains("invalid or unsupported package"));
        var nextProcess = new PkgInstallerDiagnostics(license);
        check(nextProcess.report().contains("no recognized reason") && !nextProcess.report().contains("invalid or unsupported"));
        String[] invalid = {"VN_PKG_ERROR v1 reason=unknown private/extra", "VN_PKG_ERROR v2 reason=storage",
                "VN_PKG_ERROR v1 reason=not_a_category", "VN_PKG_ERROR v1 reason=" + "x".repeat(1000),
                "VN_PKG_ERROR v1 reason=invalid_license", "raw traceback with private marker VN_PKG_ERROR v1 reason=storage"};
        for (String raw : invalid) {
            var d = new PkgInstallerDiagnostics(extract);
            d.accept(raw);
            check(d.report().contains("no recognized reason") && !d.report().contains(raw));
        }
        var duplicate = new PkgInstallerDiagnostics(license);
        duplicate.accept("VN_PKG_ERROR v1 reason=license_mismatch");
        duplicate.accept("VN_PKG_ERROR v1 reason=license_mismatch");
        check(duplicate.report().contains("no recognized reason"));
        var conflict = new PkgInstallerDiagnostics(license);
        conflict.accept("VN_PKG_ERROR v1 reason=storage");
        conflict.accept("VN_PKG_ERROR v1 reason=access");
        check(conflict.report().contains("no recognized reason"));
        System.out.println("PKG diagnostic phase, all fixed categories, malformed/duplicate/conflicting marker and process isolation checks passed.");
    }

    private static void earlyLicenseIdentity() throws Exception {
        String title="PCSE99999", base="UP0000-PCSE99999_00-MOCKBASE00000000";
        // This stub has exactly the 48-byte public metadata slice, not a license.
        class MetadataOnly extends java.io.InputStream {
            final byte[] field=new byte[48]; int position, reads, skips;
            final int available;
            MetadataOnly(String value,int available) {
                byte[] text=value.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                System.arraycopy(text,0,field,0,Math.min(text.length,field.length));
                this.available=available;
            }
            @Override public long skip(long n) {
                if(position!=0 || n!=16)throw new AssertionError("Only the metadata offset may be skipped");
                position=16; skips++; return 16;
            }
            @Override public int read(byte[] b,int off,int n) {
                int index=position-16;
                if(index<0 || n>48-index)throw new AssertionError("Read outside metadata");
                if(index>=available)return -1;
                int count=Math.min(n,available-index);
                System.arraycopy(field,index,b,off,count);position+=count;reads+=count;return count;
            }
            @Override public int read(){throw new AssertionError("No additional license bytes may be read");}
        }
        for(long length:new long[]{512,1024}) {
            var input=new MetadataOnly(base,48);
            check(PkgLicenseIdentity.metadata(length,input,title,base)==PkgLicenseIdentity.Result.MATCH);
            check(input.skips==1 && input.reads==48);
        }
        check(PkgLicenseIdentity.metadata(512,new MetadataOnly("UP0000-PCSE99998_00-MOCKBASE00000000",48),title,base)==PkgLicenseIdentity.Result.WRONG_TITLE);
        check(PkgLicenseIdentity.metadata(512,new MetadataOnly("UP0001-PCSE99999_00-MOCKBASE00000000",48),title,base)==PkgLicenseIdentity.Result.WRONG_EDITION);
        check(PkgLicenseIdentity.metadata(512,new MetadataOnly("UP0000-PCSE99999_00-MOCKDLC000000000",48),title,base)==PkgLicenseIdentity.Result.WRONG_EDITION);
        check(PkgLicenseIdentity.metadata(512,new MetadataOnly(base,48),title,"")==PkgLicenseIdentity.Result.TITLE_ONLY);
        check(PkgLicenseIdentity.metadata(512,new MetadataOnly("",48),title,base)==PkgLicenseIdentity.Result.MALFORMED);
        check(PkgLicenseIdentity.metadata(512,new MetadataOnly(base,30),title,base)==PkgLicenseIdentity.Result.MALFORMED);
        var invalid=new MetadataOnly(base,48);invalid.field[5]=0;
        check(PkgLicenseIdentity.metadata(512,invalid,title,base)==PkgLicenseIdentity.Result.MALFORMED);
        for(long length:new long[]{0,513,1023,1025,8192})
            check(PkgLicenseIdentity.metadata(length,null,title,base)==PkgLicenseIdentity.Result.MALFORMED);
        check(PkgLicenseIdentity.metadata(8193,null,title,base)==PkgLicenseIdentity.Result.OVERSIZE);
        for(long length:new long[]{1,100,511})
            check(PkgLicenseIdentity.metadata(length,null,title,base)==PkgLicenseIdentity.Result.DEFERRED_TEXT);
        check(PkgLicenseIdentity.metadata(-1,null,title,base)==PkgLicenseIdentity.Result.DEFERRED_SIZE);
        check(PkgLicenseIdentity.metadata(512,null,title,base)==PkgLicenseIdentity.Result.UNREADABLE);
        check(PkgLicenseIdentity.Result.MATCH.canReview && PkgLicenseIdentity.Result.TITLE_ONLY.canReview
                && PkgLicenseIdentity.Result.DEFERRED_TEXT.canReview && PkgLicenseIdentity.Result.DEFERRED_SIZE.canReview
                && !PkgLicenseIdentity.Result.WRONG_TITLE.canReview && !PkgLicenseIdentity.Result.WRONG_EDITION.canReview
                && !PkgLicenseIdentity.Result.MALFORMED.canReview && !PkgLicenseIdentity.Result.OVERSIZE.canReview);
        var selected=new PkgLicenseIdentity.Selection<>("package","license","profile",title,"01.00",base,"old","upgrade","recovery");
        check(PkgLicenseIdentity.current(selected,selected));
        check(!PkgLicenseIdentity.current(selected,null)); // cancel clears selection
        check(!PkgLicenseIdentity.current(selected,new PkgLicenseIdentity.Selection<>("package2","license","profile",title,"01.00",base,"old","upgrade","recovery")));
        check(!PkgLicenseIdentity.current(selected,new PkgLicenseIdentity.Selection<>("package","license2","profile",title,"01.00",base,"old","upgrade","recovery")));
        check(!PkgLicenseIdentity.current(selected,new PkgLicenseIdentity.Selection<>("package","license","profile2",title,"01.00",base,"old","upgrade","recovery")));
        check(!PkgLicenseIdentity.current(selected,new PkgLicenseIdentity.Selection<>("package","license","profile",title,"01.01",base,"old","upgrade","recovery")));
        check(!PkgLicenseIdentity.current(selected,new PkgLicenseIdentity.Selection<>("package","license","profile",title,"01.00",base,"old","upgrade","recovery2")));
        var checked=new PkgLicenseIdentity.Review<>(selected,"example.rif",PkgLicenseIdentity.Result.MATCH);
        check(!checked.equals(new PkgLicenseIdentity.Review<>(selected,"example.rif",PkgLicenseIdentity.Result.WRONG_EDITION)));
        check(!checked.equals(new PkgLicenseIdentity.Review<>(selected,"other.rif",PkgLicenseIdentity.Result.MATCH)));
        System.out.println("Early PKG license metadata: both binary sizes, exact title/content, malformed/oversize, deferred text/size and stale selection gates passed.");
    }

    public static void main(String[] args) throws Exception {
        earlyLicenseIdentity();
        packageDiagnostics();
        check(Game.find("PCSA00011") != null && PreparedBuildRequest.supportsTarget("PCSA00011", false));
        check(PreparedBuildRequest.supportsTarget(TITLE, false));
        check(!PreparedBuildRequest.supportsTarget(TITLE, true));
        check(!PreparedBuildRequest.supportsTarget(HostedBuild.TITLE, false));
        check(!PreparedBuildRequest.supportsTarget("PCSE00293", false));
        check(!PreparedBuildRequest.supportsTarget("../bad", false));
        long roomy = 4L << 30;
        check(PreparedBuildRequest.workerLimit(1, 8, roomy, false) == 1);
        check(PreparedBuildRequest.workerLimit(2, 8, roomy, false) == 2);
        check(PreparedBuildRequest.workerLimit(2, 1, roomy, false) == 1);
        check(PreparedBuildRequest.workerLimit(2, 8, roomy, true) == 1);
        check(PreparedBuildRequest.workerLimit(2, 8, roomy / 2, false) == 1);

        Path root = Files.createTempDirectory("vn-prepared-");
        try {
            Path shipped = Files.createDirectory(root.resolve("shipped-libs"));
            Path firmware = Files.createDirectory(root.resolve("firmware-libs"));
            var base = java.util.List.of("libc", "libgxm_es4", "libgpu_es4", "libfios2");
            check(PreparedBuildRequest.startupModuleNames(shipped, firmware).equals(base));
            Files.createFile(shipped.resolve("libult.suprx.elf"));
            check(PreparedBuildRequest.startupModuleNames(shipped, firmware).equals(
                    java.util.List.of("libc", "libgxm_es4", "libgpu_es4", "libfios2", "libult")));
            Files.createFile(firmware.resolve("libscemp4.suprx.elf"));
            Files.createFile(firmware.resolve("libpvf.suprx.elf"));
            Files.createFile(firmware.resolve("libSceFt2.suprx.elf"));
            check(PreparedBuildRequest.startupFirmwareFilename("libsceft2").equals("libSceFt2.suprx.elf"));
            check(PreparedBuildRequest.startupModuleNames(shipped, firmware).equals(
                    java.util.List.of("libc", "libgxm_es4", "libgpu_es4", "libfios2", "libult", "libscemp4", "libpvf", "libsceft2")));
            check(PreparedBuildRequest.startupModuleNames(root.resolve("no-shipped"), firmware).equals(
                    java.util.List.of("libc", "libgxm_es4", "libgpu_es4", "libfios2", "libscemp4", "libpvf", "libsceft2")));
            Path bin = root.resolve("lib"), kit = root.resolve("kit");
            Path python = bin.resolve("libvita_python.so"), script = root.resolve("compile_guest.py");
            var command = PreparedCompilerCommand.create(bin, kit, root, python, script, Paths.get("--prepared"));
            check(command.command().get(0).equals("/system/bin/setsid"));
            check(command.environment().get("PYTHONHOME").equals(kit.resolve("python").toString()));
            check(!command.environment().containsKey("VITA_QA_COLD_PROFILE"));
            check(!command.environment().containsKey("VITA_OBJECT_CACHE"));
            reject(() -> PreparedCompilerCommand.enableCache(command, root, "../unsafe"));
            PreparedCompilerCommand.enableCache(command, root, "PCSA99999");
            check(command.environment().get("VITA_OBJECT_CACHE").equals(
                    root.resolve(FreeSpaceFiles.PREPARED_OBJECTS).resolve("PCSA99999").toString()));
            check(command.environment().get("VITA_OBJECT_CACHE_LOCK").equals(root.resolve(FreeSpaceFiles.OBJECT_LOCK).toString()));

            reject(() -> PreparedCompilerCommand.create(bin, kit, root, python, script, Paths.get("--classic")));
            reject(() -> PreparedCompilerCommand.create(bin, kit, root, kit.resolve("python"), script, Paths.get("--prepared")));
            for (String bad : new String[]{"", "1", "00", "-2", "2147483648", "9 extra", "12345678901"})
                reject(() -> BuildProcessHandshake.readGroup(new StringReader("VITA_GROUP " + bad + "\n")));
            var permit = new ByteArrayOutputStream();
            BuildProcessHandshake.start(new StringReader("VITA_GROUP 72\r\n"), permit, group -> check(group == 72), () -> {});
            check("start\n".equals(permit.toString("US-ASCII")));
            permit.reset();
            reject(() -> BuildProcessHandshake.start(new StringReader("VITA_GROUP 73\n"), permit,
                    group -> check(group == 73), () -> { throw new IOException("cancel"); }));
            check(permit.size() == 0);
            var pause = new BuildPauseControl();
            var marker = root.resolve("user-paused");
            check(pause.toggle(() -> true));
            pause.attachMarker(marker);
            check(Files.exists(marker) && !pause.toggle(() -> false));
            pause.compilerCheckpoint(true);
            check(pause.atCheckpoint());
            reject(() -> pause.awaitResume(() -> true, () -> { throw new AssertionError(); },
                    () -> { throw new IOException("cancel"); }));
            check(pause.toggle(() -> true) && !Files.exists(marker) && !pause.atCheckpoint());

            check(!GameplayBuildLock.active(root));
            try (var play = GameplayBuildLock.acquire(root)) {
                check(play != null && GameplayBuildLock.active(root));
                try (var second = GameplayBuildLock.acquire(root)) { check(second != null); }
                check(GameplayBuildLock.active(root));
                pause.gameplay(true);
                check(pause.requested() && Files.exists(marker));
                pause.gameplay(false);
                check(!pause.requested() && !Files.exists(marker));
                pause.toggle(() -> true);
                pause.gameplay(true);
                pause.gameplay(false);
                check(pause.requested() && Files.exists(marker));
                pause.toggle(() -> true);
            }
            check(!GameplayBuildLock.active(root));
            check(BuildWorkspaceFiles.exhausted(new IOException("wrapped", new IOException("ENOSPC"))));
            check(BuildWorkspaceFiles.noSpace("[Errno 28]"));
            check(BuildWorkspaceFiles.noSpace("EDQUOT"));
            check(BuildWorkspaceFiles.noSpace("Disk quota exceeded"));
            check(BuildWorkspaceFiles.noSpace("ld: No space left on device"));
            check(!BuildWorkspaceFiles.noSpace("Empty game input."));
            int[] calls = {0, 0};
            Path retries = Files.createDirectory(root.resolve("retries"));
            Path priorStage = FixtureFiles.write(retries.resolve("verified"), "keep");
            int result = BuildWorkspaceFiles.retryStage(retries, "input-", PlainGameInput.STAGING_SPACE, path -> {
                try (var children = Files.list(retries)) { check(children.count() == 2); }
                if (calls[0]++ < 2) {
                    FixtureFiles.write(path.resolve("partial"), "scratch");
                    throw new BuildWorkspaceFiles.Full("storage", calls[0] == 1 ? 0 : roomy);
                }
                return 42;
            }, required -> {
                check(required == (calls[1]++ == 0 ? PlainGameInput.STAGING_SPACE : roomy));
                check(Files.exists(priorStage));
                try (var children = Files.list(retries)) { check(children.count() == 2); }
            });
            check(result == 42 && calls[0] == 3 && calls[1] == 2 && Files.exists(priorStage));
            check(BuildWorkspaceFiles.plusReserve(Long.MAX_VALUE, 1) == Long.MAX_VALUE);
            reject(() -> BuildWorkspaceFiles.retryStage(retries, "bad-", 0,
                    path -> { throw new IOException("bad input"); }, required -> { throw new AssertionError(); }));
            reject(() -> BuildWorkspaceFiles.retryStage(retries, "cancel-", 0,
                    path -> { throw new IOException("ENOSPC"); }, required -> { throw new IOException("cancelled"); }));
            pause.reset();
            pause.storageFull(PlainGameInput.STAGING_SPACE);
            check(pause.requested() && !pause.toggle(() -> true));
            var firstPause = pause.review();
            check(!firstPause.beforeWorkspace());
            check(!pause.resumeStorage(firstPause, true, BuildWorkspaceFiles.REQUIRED_SPACE_BYTES));
            pause.storageFull(PlainGameInput.STAGING_SPACE);
            check(!pause.resumeStorage(firstPause, true, roomy));
            check(!pause.resumeStorage(pause.review(), false, roomy));
            pause.gameplay(true);
            check(pause.resumeStorage(pause.review(), true, roomy) && pause.requested() && !pause.storagePaused());
            pause.gameplay(false);
            check(!pause.requested());
            pause.toggle(() -> true);
            pause.storageFull(PlainGameInput.STAGING_SPACE);
            check(pause.resumeStorage(pause.review(), true, roomy) && pause.requested());
            pause.toggle(() -> true);
            check(!pause.requested());
            pause.storageFull(PlainGameInput.STAGING_SPACE);
            reject(() -> pause.awaitResume(() -> true, () -> { throw new AssertionError(); },
                    () -> { throw new IOException("cancel"); }));
            pause.reset();

            Path ready = root.resolve("ready"), occupied = root.resolve("occupied");
            Files.createDirectories(ready.resolve(TITLE));
            Files.createDirectories(occupied.resolve(TITLE));
            reject(() -> BuildWorkspaceFiles.exposeTitle(ready, occupied, TITLE));
            check(Files.isDirectory(ready.resolve(TITLE)) && Files.isDirectory(occupied.resolve(TITLE)));
            FixtureFiles.write(ready.resolve(TITLE).resolve("fixture"), "complete");
            BuildWorkspaceFiles.exposeTitle(ready, root.resolve("fresh"), TITLE);
            check(Files.exists(root.resolve("fresh").resolve(TITLE).resolve("fixture")));
            Path scratch = Files.createTempDirectory(root, ".prepared-build-" + TITLE + "-");
            FreeSpaceFiles.markWorkspace(scratch, new FreeSpaceFiles.Boot(1, 100, "-"));
            var partialStage = Files.createDirectories(scratch.resolve("compile-1/staged"));
            FixtureFiles.write(partialStage.resolve("incomplete"), "partial");
            BuildWorkspaceFiles.remove(scratch);
            check(Files.notExists(scratch) && Files.exists(root.resolve("fresh").resolve(TITLE).resolve("fixture")));

            Path stage = root.resolve("stage"), modules = Files.createDirectories(stage.resolve("modules"));
            Files.write(modules.resolve("game.img"), new byte[]{1});
            String launch = "arg $FILES/game.img\narg 1\narg 100000000000\nenv RECOMP_TITLE=" + TITLE
                    + "\nenv RECOMP_GAME_VERSION=01.00\nenv RECOMP_LOG=0\nenv RECOMP_MODULES=";
            Path descriptor = modules.resolve("launch.txt");
            var elf = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
            elf.put(new byte[]{127, 'E', 'L', 'F', 2, 1, 1});
            elf.putShort(16, (short)3).putInt(20, 1);
            var guest = modules.resolve(PreparedPlay.library(TITLE));
            Files.write(guest, elf.array());
            FixtureFiles.write(descriptor, launch + "\n");
            reject(() -> PreparedPlay.verify(modules, EDITION));
            Files.write(guest, elf.putShort(18, (short)183).array());
            FixtureFiles.write(descriptor, launch + "$FILES/../bad.img\n");
            reject(() -> PreparedPlay.verify(modules, EDITION));
            FixtureFiles.write(descriptor, launch + "\n");
            checkpointRecovery(root, modules);
            Path games = root.resolve("games"), title = games.resolve(TITLE);
            PreparedPlay.publish(games, stage, EDITION);
            backup(title, root);
            legacyPkgRebuild(root.resolve("legacy-pkg-tests"), PreparedPlay.modules(title));
            legacyPlainMigration(root.resolve("legacy-plain-tests"), PreparedPlay.modules(title));
            exactStockMigrationPolicy(root.resolve("legacy-stock-policy-tests"));
            check(PreparedPlay.open(title, TITLE, 2, TOKEN).equals(EDITION));
            check(PreparedPlay.open(title, TITLE, 1, "b".repeat(64)) == null);
            check(!PreparedPlay.matchesInstall(new PreparedPlay.Edition(TITLE, "01.00", 1), 2, TOKEN));
            var installed = root.resolve("installed");
            var incoming = root.resolve("incoming");
            Files.createDirectories(installed);
            Files.createDirectories(incoming);
            FixtureFiles.write(installed.resolve("data"), "old");
            FixtureFiles.write(incoming.resolve("data"), "new");
            reject(() -> PreparedDataMatch.requireSame(installed, incoming, () -> {}));
            Files.write(incoming.resolve("data"), Files.readAllBytes(installed.resolve("data")));
            PreparedDataMatch.requireSame(installed, incoming, () -> {});
            var checksum = Files.createDirectory(root.resolve("checksum"));
            check(!PreparedDataMatch.verifyData(checksum, incoming, () -> {}));
            check(!PreparedDataMatch.verifyInput(checksum, "first"));
            PreparedDataMatch.stampInput(Files.createTempDirectory(checksum, "proof"), checksum, "first");
            check(PreparedDataMatch.verifyInput(checksum, "first"));
            reject(() -> PreparedDataMatch.verifyInput(checksum, "second"));
            // The installed pre-startup-module game stamp must remain valid.
            var a = PreparedDataMatch.gameIdentity(java.util.List.of(
                    Path.of("main.elf"), Path.of("first"), Path.of("--module"), Path.of("libc=one=libc.elf")));
            var b = PreparedDataMatch.gameIdentity(java.util.List.of(
                    Path.of("main.elf"), Path.of("first"), Path.of("--module"), Path.of("libc=two=libc.elf")));
            var other = PreparedDataMatch.gameIdentity(java.util.List.of(
                    Path.of("main.elf"), Path.of("second"), Path.of("--module"), Path.of("libc=one=libc.elf")));
            check(a.game().equals(b.game()) && !a.compiler().equals(b.compiler()));
            check(!PreparedCheckpoint.digest(a.compiler(), "data").equals(
                    PreparedCheckpoint.digest(b.compiler(), "data")));
            check(PreparedDataMatch.verifyInput(checksum, a));
            check(PreparedDataMatch.verifyInput(checksum, b));
            reject(() -> PreparedDataMatch.verifyInput(checksum, other));
            // A successful Build 67 stamp is accepted only with exact compiler inputs.
            PreparedDataMatch.stampInput(Files.createTempDirectory(checksum, "proof"), checksum, a.compiler());
            check(PreparedDataMatch.verifyInput(checksum, a));
            reject(() -> PreparedDataMatch.verifyInput(checksum, b));
            reject(() -> PreparedDataMatch.verifyInput(checksum, other));
            PreparedDataMatch.stampInput(Files.createTempDirectory(checksum, "proof"), checksum, a.game());
            check(PreparedDataMatch.verifyInput(checksum, b));
            Files.write(checksum.resolve("input.sha256"), new byte[65]);
            reject(() -> PreparedDataMatch.verifyInput(checksum, "first"));
            PreparedDataMatch.stamp(checksum, PreparedDataMatch.fingerprint(installed, () -> {}));
            check(PreparedDataMatch.verifyData(checksum, incoming, () -> {}));
            Files.move(incoming.resolve("data"), incoming.resolve("renamed"));
            reject(() -> PreparedDataMatch.verifyData(checksum, incoming, () -> {}));
            Files.move(incoming.resolve("renamed"), incoming.resolve("data"));
            byte[] contents = Files.readAllBytes(incoming.resolve("data"));
            Files.write(incoming.resolve("data"), new byte[]{0});
            reject(() -> PreparedDataMatch.verifyData(checksum, incoming, () -> {}));
            Files.write(incoming.resolve("data"), contents);
            reject(() -> PreparedDataMatch.requireSame(installed, incoming, () -> { throw new IOException("cancel"); }));
            Path before = PreparedPlay.modules(title);
            check(!PreparedPlay.needsInstalledData(title));
            check(!PreparedPlay.frameSeen(title));
            check(!PreparedPlay.noteFrame(title, before.getParent(), 1, 1));
            check(PreparedPlay.noteFrame(title, before.getParent(), 1, 2));
            check(PreparedPlay.frameSeen(title));
            Path copy = Files.createDirectories(stage.resolve("modules"));
            for (String entry : java.util.List.of("game.img", "launch.txt", PreparedPlay.library(TITLE)))
                Files.copy(before.resolve(entry), copy.resolve(entry));
            Files.write(copy.resolve("game.img"), new byte[]{2});
            Files.write(stage.resolve("modules.sha256"), PreparedDataMatch.fingerprint(copy, () -> {}));
            var newer = new PreparedPlay.Edition(TITLE, "01.00", 2, TOKEN);
            reject(() -> PreparedPlay.replace(title, stage, newer, newer, null, () -> {}));
            check(PreparedPlay.modules(title).equals(before));
            PreparedPlay.replace(title, stage, newer, EDITION, null, () -> {});
            check(PreparedPlay.open(title, TITLE, 2, TOKEN).equals(newer));
            check(!PreparedPlay.frameSeen(title));
            check(!PreparedPlay.noteFrame(title, before.getParent(), 1, 2));
            check(!PreparedPlay.frameSeen(title));
            check(Files.readAllBytes(before.resolve("game.img"))[0] == 1);
            check(Files.readAllBytes(PreparedPlay.modules(title).resolve("game.img"))[0] == 2);
            reject(() -> PreparedPlay.selectOther(title, newer, EDITION, 2, "b".repeat(64)));
            reject(() -> PreparedPlay.selectOther(title, EDITION, newer, 2, TOKEN));
            check(PreparedPlay.open(title, TITLE, 2, TOKEN).equals(newer));
            PreparedPlay.selectOther(title, newer, EDITION, 2, TOKEN);
            check(PreparedPlay.modules(title).equals(before));
            check(PreparedPlay.frameSeen(title));
            check(PreparedPlay.open(title, TITLE, 2, TOKEN).equals(EDITION));
            Files.createFile(PreparedPlay.modules(title).resolve("unexpected"));
            check(PreparedPlay.open(title, TITLE, 1, TOKEN) == null);
            Files.createFile(PreparedPlay.slot(title, true).resolve("requires-app0"));
            check(PreparedPlay.needsInstalledData(title));
            System.out.println("Prepared compiler, pause, cancellation, publication and identity checks passed.");
        } finally {
            HostedBuild.remove(root);
        }
    }
}
