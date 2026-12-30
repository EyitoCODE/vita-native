package dev.vitanative.library;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;

public final class PatchPlansTest {
    private static final String TITLE = "PCSF00024", REV = "01.00";
    private static byte[] ascii(String text) { return text.getBytes(StandardCharsets.US_ASCII); }
    private static void check(boolean pass, String why) { if (!pass) throw new AssertionError(why); }
    interface Test { void run() throws IOException; }

    private static void rejects(Test t, String message) throws IOException {
        try { t.run(); throw new AssertionError("Expected failure: " + message); }
        catch (IOException error) { check(error.getMessage().contains(message), error.getMessage()); }
    }

    private static void launch(Path root, String profile, String selection, String wanted, String current,
                               String module) throws IOException {
        try (var route = PatchLaunchRoute.open(root, profile, TITLE, selection, wanted, module,
                () -> new PatchLaunchRoute.Fingerprint(current, PatchArtifacts.inputTree(root.resolve("games").resolve(TITLE).resolve("fs/app0"), () -> {})), () -> {})) {
            throw new AssertionError("Unexpected successful patched route");
        } catch (InterruptedException cancelled) { throw new IOException(cancelled); }
    }

    private static byte[] elf() {
        byte[] stock = new byte[160];
        byte[] ident = {0x7f, 'E', 'L', 'F', 1, 1, 1};
        System.arraycopy(ident, 0, stock, 0, ident.length);
        stock[18] = 40;
        return stock;
    }

    private static String envelope(String id, String title, String version, byte[] stock, int offset,
                                   int value, boolean wrongBefore, boolean wrongOutput) {
        byte[] output = stock.clone();
        output[offset] = (byte)value;
        String payload = "{\"format\":1,\"id\":\"" + id + "\",\"source_sha256\":\""
                + PatchPlans.digest(stock) + "\",\"output_sha256\":\""
                + PatchPlans.digest(wrongOutput ? stock : output) + "\",\"edits\":[[" + offset + ",\""
                + (wrongBefore ? "aa" : "00") + "\",\"" + PatchPlans.hex(new byte[]{(byte)value}) + "\"]]}";
        return "{\"bundle\":1,\"target\":{\"title_id\":\"" + title + "\",\"version\":\"" + version
                + "\",\"app_version\":\"01.00\",\"region\":\"Europe\"},\"payload_sha256\":\""
                + PatchPlans.digest(ascii(payload)) + "\",\"payload_base64\":\""
                + Base64.getEncoder().encodeToString(ascii(payload)) + "\"}";
    }

    private static String row(String name, String bundle) {
        return "{\"name\":\"" + name + "\",\"patch\":" + bundle + "}";
    }

    private static void add(PatchPlanStore store, String contents) throws IOException {
        store.add(new ByteArrayInputStream(ascii(contents)));
    }

    private static void crashDuringPatchedCopy(Path root, String selection, String key, String digest,
                                               String module) throws Exception {
        try (var launch = PatchLaunchRoute.open(root, "default", TITLE, selection, key, module,
                () -> new PatchLaunchRoute.Fingerprint(key, digest), () -> {})) {
            Path fs = launch.saveData().getParent();
            launch.stageAppData(() -> {
                try (var dirs = Files.newDirectoryStream(fs, ".app0-stage-*")) {
                    for (Path dir : dirs) {
                        Path partial = dir.resolve("block.bin");
                        if (Files.exists(partial)) {
                            long size = Files.size(partial);
                            if (size > 0 && size < 130_000) Runtime.getRuntime().halt(42);
                        }
                    }
                }
            });
        }
        throw new AssertionError("The fixture finished without interrupting a partial copy");
    }

    private static void patchCopyCrashRecovery(Path root, Path source, Path stockSave,
                                               String selection, String key, String module) throws Exception {
        Path fs = root.resolve("patch-sessions/default").resolve(TITLE).resolve(key).resolve("fs");
        Files.delete(fs.resolve("app0/assets.bin"));
        Files.delete(fs.resolve("app0/block.bin"));
        Files.delete(fs.resolve("app0"));
        Path patchedSave = Files.createDirectories(fs.resolve("savedata0")).resolve("patch-sentinel");
        Files.writeString(patchedSave, "patch save");
        Path other = Files.createDirectories(fs.resolve(".app0-stage-not-ours"));
        Files.writeString(other.resolve("keep"), "unknown directory");
        Path lookalike = Files.writeString(fs.resolve(".app0-stage-98765"), "not a directory");
        Path otherProfile = Files.createDirectories(root.resolve("patch-sessions/second").resolve(TITLE)
                .resolve(key).resolve("fs/.app0-stage-12345"));
        Files.writeString(otherProfile.resolve("keep"), "another profile");
        String digest = PatchArtifacts.inputTree(source.getParent(), () -> {});
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        String javaBin = Path.of(System.getProperty("java.home"), "bin", executable).toString();
        var crash = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
                PatchPlansTest.class.getName(), "--crash-copy", root.toString(), selection, key, digest, module)
                .inheritIO().start();
        try {
            check(crash.waitFor(30, java.util.concurrent.TimeUnit.SECONDS), "crash fixture timed out");
            check(crash.exitValue() == 42, "child stopped without running cleanup");
        } finally { if (crash.isAlive()) crash.destroyForcibly(); }
        check(Files.notExists(fs.resolve("app0")), "interrupted copy did not publish");
        Path abandoned;
        try (var entries = Files.list(fs)) {
            abandoned = entries.filter(path -> path.getFileName().toString().matches("[.]app0-stage-[0-9]+"))
                    .filter(Files::isDirectory).findFirst().orElseThrow();
        }
        check(Files.size(abandoned.resolve("block.bin")) == 65_536, "partial input block left on disk");
        Path topLink = fs.resolve(".app0-stage-43210");
        boolean links = true;
        try {
            Files.createSymbolicLink(abandoned.resolve("escape"), stockSave.getParent());
            Files.createSymbolicLink(topLink, stockSave.getParent());
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException unavailable) { links = false; }
        try (var launch = PatchLaunchRoute.open(root, "default", TITLE, selection, key, module,
                () -> new PatchLaunchRoute.Fingerprint(key, digest), () -> {})) {
            launch.prepare(() -> {});
        }
        check(Files.notExists(abandoned), "retry must reclaim the interrupted app0 copy");
        check(Files.mismatch(source, fs.resolve("app0/assets.bin")) == -1, "retry publishes a verified copy");
        check(Files.mismatch(source.resolveSibling("block.bin"), fs.resolve("app0/block.bin")) == -1,
                "retry recopies every byte of the interrupted file");
        check(Files.readString(stockSave).equals("stock"), "stock save survives recovery");
        check(Files.readString(patchedSave).equals("patch save"), "patched save survives recovery");
        check(Files.readString(other.resolve("keep")).equals("unknown directory"), "unknown directory untouched");
        check(Files.readString(lookalike).equals("not a directory"), "non-directory untouched");
        check(Files.readString(otherProfile.resolve("keep")).equals("another profile"), "other profile untouched");
        if (links) check(Files.isSymbolicLink(topLink), "top-level symlink untouched");
        System.out.println("Patched app0 process-death recovery passed; symlink cases " + (links ? "passed." : "unavailable."));
    }

    private static void presentation() throws IOException {
        byte[] base = elf();
        var red = PatchPlans.decode(ascii(envelope("red", TITLE, REV, base, 91, 1, false, false)));
        var blue = PatchPlans.decode(ascii(envelope("blue", TITLE, REV, base, 92, 2, false, false)));
        var overlap = PatchPlans.decode(ascii(envelope("overlap", TITLE, REV, base, 91, 3, false, false)));
        String r = new PatchPlans.Choice(red, red.entries().get(0)).key();
        String b = new PatchPlans.Choice(blue, blue.entries().get(0)).key();
        String o = new PatchPlans.Choice(overlap, overlap.entries().get(0)).key();
        var packs = List.of(red, blue, overlap);
        var saved = Set.of(r);
        var stock = new PatchPlanPresentation.Stock(TITLE, REV, REV);
        var match = PatchPlanPresentation.assess(packs, saved, saved, false, stock);
        check(match.state() == PatchPlanPresentation.State.REVISION_MATCHES && !match.changed(),
                "same saved selection and matching metadata");
        check(match.target().source().equals(PatchPlans.digest(base)), "retain exact declared source target");
        var edit = PatchPlanPresentation.assess(packs, saved, Set.of(r,b), false, stock);
        check(edit.changed() && edit.count() == 2, "a compatible draft is still unsaved");
        var conflict = PatchPlanPresentation.assess(packs, saved, Set.of(r,o), false, stock);
        check(conflict.state() == PatchPlanPresentation.State.CONFLICT && conflict.conflict().contains("overlap"),
                "draft detects conflicts with the real selection rules");
        check(PatchPlanPresentation.assess(packs, saved, saved, false,
                new PatchPlanPresentation.Stock(TITLE, REV, "01.10")).state()
                == PatchPlanPresentation.State.REVISION_MISMATCH, "stock game updated to a different revision");
        check(PatchPlanPresentation.assess(packs, saved, saved, true, null).state()
                == PatchPlanPresentation.State.AWAITING_METADATA, "loading isn't a version mismatch");
        check(PatchPlanPresentation.assess(packs, saved, saved, false, null).state()
                == PatchPlanPresentation.State.REVISION_UNKNOWN, "missing revision is unknown");
        check(PatchPlanPresentation.assess(packs, saved, Set.of(), false, stock).changed(),
                "clearing selections is also unsaved until verified");
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 6 && "--crash-copy".equals(args[0])) {
            crashDuringPatchedCopy(Path.of(args[1]), args[2], args[3], args[4], args[5]);
            return;
        }
        if (args.length == 3) {
            var restarted = new PatchPlanStore(Path.of(args[0]), "default", TITLE);
            check(restarted.load().selected().equals(Set.of(args[1], args[2])), "persisted across JVM restart");
            return;
        }
        presentation();
        Path root = Files.createTempDirectory("vn-patch-plans-fixture-");
        var profile = new PatchPlanStore(root, "default", TITLE);
        var secondProfile = new PatchPlanStore(root, "second", TITLE);
        var tickets = new PatchLaunchTicket<String>();
        String expired = tickets.offer("expired");
        check(tickets.take("wrong") == null && tickets.busy(), "wrong ticket cannot invoke native startup");
        check("expired".equals(tickets.discard(expired)) && tickets.take(expired) == null, "cancelled ticket cannot be replayed");
        String live = tickets.offer("prepared");
        check(live != null && "prepared".equals(tickets.take(live)), "verified session consumed once");
        check(tickets.take(live) == null && tickets.offer("second guest") == null, "one isolated guest per process");
        byte[] stock = elf();
        Path app = root.resolve("stock.elf");
        Files.write(app, stock);
        Path save = root.resolve("save-fixture.txt");
        Files.writeString(save, "unchanged");
        String a = envelope("a", TITLE, REV, stock, 60, 1, false, false);
        String b = envelope("b", TITLE, REV, stock, 61, 2, false, false);
        String c = envelope("c", TITLE, REV, stock, 62, 3, false, false);
        add(profile, "{\"pack\":1,\"name\":\"Two local entries\",\"entries\":["
                + row("First", a) + "," + row("Second", b) + "]}");
        add(profile, c);
        check(profile.load().packs().size() == 2, "two separate input files");
        check(profile.load().selected().isEmpty(), "imports default off");
        var choices = PatchPlans.choices(profile.load().packs());
        String ka = key(choices, "a"), kb = key(choices, "b"), kc = key(choices, "c");
        Set<String> active = Set.of(ka, kc);
        Path repairRoot = Files.createDirectory(root.resolve("repair-fixture"));
        var repairStore = new PatchPlanStore(repairRoot, "default", TITLE);
        add(repairStore, a);
        add(repairStore, c);
        var repairChoices = PatchPlans.choices(repairStore.load().packs());
        var repairKeys = Set.of(key(repairChoices, "a"), key(repairChoices, "c"));
        repairStore.verifyAndSave(repairKeys, REV, REV, app);
        Path repairDir = repairRoot.resolve("patch-plans/default").resolve(TITLE);
        var untouchedProfile = new PatchPlanStore(repairRoot, "second", TITLE);
        add(untouchedProfile, a);
        add(untouchedProfile, c);
        untouchedProfile.verifyAndSave(repairKeys, REV, REV, app);
        var otherBefore = untouchedProfile.load();
        Path stockMarker = Files.createDirectories(repairRoot.resolve("games").resolve(TITLE)
                .resolve("fs/savedata0")).resolve("keep");
        Files.writeString(stockMarker, "stock-save-sentinel");
        Path patchMarker = Files.createDirectories(repairRoot.resolve("patch-sessions/default").resolve(TITLE)
                .resolve("synthetic/fs/savedata0")).resolve("keep");
        Files.writeString(patchMarker, "patched-save-sentinel");
        Path damaged = repairDir.resolve(key(repairChoices, "a").split(":")[0] + ".pack");
        Path healthy = repairDir.resolve(key(repairChoices, "c").split(":")[0] + ".pack");
        byte[] healthyBefore = Files.readAllBytes(healthy);
        Path savedSelection = repairDir.resolve("selected.txt");
        byte[] selectionBefore = Files.readAllBytes(savedSelection);
        check(repairStore.reviewRepair() == null, "healthy store has no repair action");
        Files.writeString(damaged, "{");
        var repair = repairStore.reviewRepair();
        check(repair != null && repair.damaged().size() == 1 && repair.selectionPresent(), "repair preview is scoped");
        rejects(() -> untouchedProfile.repair(repair), "changed");
        check(Files.readString(damaged).equals("{") && Files.exists(savedSelection), "preview does not change files");
        Files.writeString(damaged, "{ ");
        rejects(() -> repairStore.repair(repair), "changed");
        check(Files.exists(savedSelection), "stale confirmation changes nothing");
        var repaired = repairStore.repair(repairStore.reviewRepair());
        check(repaired.packs().size() == 1 && repaired.selected().isEmpty(), "repair clears all active selections");
        check(Arrays.equals(healthyBefore, Files.readAllBytes(healthy)), "healthy pack unchanged");
        try (var backups = Files.newDirectoryStream(repairDir, ".patch-recovery-*")) {
            Path backup = backups.iterator().next();
            check(Files.readString(backup.resolve(damaged.getFileName())).equals("{ "), "truncated file kept");
            check(Arrays.equals(selectionBefore, Files.readAllBytes(backup.resolve("selected.txt"))), "selection audit kept");
        }
        Files.writeString(savedSelection, "0".repeat(64) + ":missing");
        var stale = repairStore.reviewRepair();
        check(stale != null && stale.damaged().isEmpty(), "stale selection alone can be repaired");
        check(repairStore.repair(stale).selected().isEmpty() && Files.exists(healthy), "stale repair keeps healthy pack");
        var otherAfter = untouchedProfile.load();
        check(otherBefore.selected().equals(otherAfter.selected())
                && otherBefore.packs().stream().map(PatchPlans.Pack::id).toList().equals(
                        otherAfter.packs().stream().map(PatchPlans.Pack::id).toList()),
                "repair does not affect another profile");
        check(Files.readString(stockMarker).equals("stock-save-sentinel"), "repair leaves stock save unchanged");
        check(Files.readString(patchMarker).equals("patched-save-sentinel"), "repair leaves patched save unchanged");
        byte[] expected = stock.clone();
        expected[60] = 1;
        expected[62] = 3;
        var plan = profile.verifyAndSave(active, REV, REV, app);
        check(plan.output().equals(PatchPlans.digest(expected)), "combined virtual output checksum");
        check(plan.entries().size() == 2, "not all entries from a selected file");
        Path edited = root.resolve("scratch.elf");
        PatchPlans.materialize(plan, app, edited, () -> {});
        check(Arrays.equals(Files.readAllBytes(edited), expected), "materialized exact mix in scratch");
        rejects(() -> {
            try { PatchPlans.materialize(plan, app, edited, () -> {}); }
            catch (InterruptedException io) { throw new IOException(io); }
        }, "scratch.elf");
        check(Arrays.equals(Files.readAllBytes(edited), expected), "did not overwrite existing scratch");
        Path stagingFailure = root.resolve("scratch-cancel.elf");
        try {
            PatchPlans.materialize(plan, app, stagingFailure, () -> { throw new InterruptedException("test"); });
            throw new AssertionError("staging ignored cancellation");
        } catch (InterruptedException expectedCancel) {
            check(Files.notExists(stagingFailure), "cancelled stage must not leave output");
        }
        check(PatchPlans.selectionKey(plan.entries()).equals(PatchPlans.selectionKey(
                List.of(plan.entries().get(1), plan.entries().get(0)))), "ordering is stable");
        String key = PatchArtifacts.key(PatchPlans.selectionKey(plan.entries()), plan, "default",
                "fixture-tree", "fixture-firmware", "fixture-apk");
        check(!key.equals(PatchArtifacts.key(PatchPlans.selectionKey(plan.entries()), plan, "second",
                "fixture-tree", "fixture-firmware", "fixture-apk")), "cache is profile specific");
        check(!key.equals(PatchArtifacts.key(PatchPlans.selectionKey(plan.entries()), plan, "default",
                "fixture-tree", "different-firmware", "fixture-apk")), "firmware change invalidates reuse");
        Path artifacts = root.resolve("compiled");
        String module = "libvitanative_pcsf00024.so";
        check(!PatchArtifacts.exact(artifacts, key, module, () -> {}), "cache miss is explicit");
        Files.createDirectory(artifacts);
        Files.writeString(artifacts.resolve("game.img"), "synthetic image");
        String descriptor = String.join("\n", "arg $FILES/game.img", "arg 81af0000", "arg 100000000000",
                "env RECOMP_TITLE=" + TITLE, "env RECOMP_GAME_VERSION=01.00", "env RECOMP_LOG=0",
                "env RECOMP_MODULES=", "env RECOMP_GAME_OPTIONS=online", "");
        Files.writeString(artifacts.resolve("launch.txt"), descriptor);
        Files.writeString(artifacts.resolve(module), "synthetic module");
        PatchArtifacts.seal(artifacts, key, module, () -> {});
        check(PatchArtifacts.exact(artifacts, key, module, () -> {}), "verified exact sealed cache");
        int[] counts = {0, 0};
        check(PatchArtifacts.reuseOrBuild(artifacts, key, module, () -> {}, () -> counts[0]++,
                () -> counts[1]++), "exact key reused");
        check(counts[0] == 1 && counts[1] == 0, "no compiler callback on a cache hit");
        Path missing = root.resolve("never-compiled");
        check(!PatchArtifacts.reuseOrBuild(missing, key, module, () -> {}, () -> counts[0]++,
                () -> counts[1]++), "missing key used compile path");
        check(counts[0] == 2 && counts[1] == 1, "exactly one compiler callback on a cache miss");
        Path partial = root.resolve("partial-stage");
        try {
            PatchArtifacts.reuseOrBuild(missing, key, module, () -> {}, () -> {}, () -> {
                Files.createDirectory(partial);
                Files.writeString(partial.resolve(module), "incomplete fixture");
                throw new InterruptedException("synthetic compiler cancelled");
            });
            throw new AssertionError("Cancellation was swallowed");
        } catch (InterruptedException cancelled) {
            check(Files.notExists(missing), "cancelled compilation did not publish");
        }
        rejects(() -> {
            try { PatchArtifacts.exact(partial, key, module, () -> {}); }
            catch (InterruptedException io) { throw new IOException(io); }
        }, "invalid");
        String selection = PatchPlans.selectionKey(plan.entries());
        Path source = Files.createDirectories(root.resolve("games").resolve(TITLE).resolve("fs/app0")).resolve("assets.bin");
        Files.writeString(source, "stock bytes");
        Files.write(source.resolveSibling("block.bin"), new byte[130_000]);
        String app0Hash = PatchArtifacts.inputTree(source.getParent(), () -> {});
        Path stockSave = Files.createDirectories(root.resolve("games").resolve(TITLE).resolve("fs/savedata0"))
                .resolve("stock-sentinel");
        Files.writeString(stockSave, "stock");
        Path sealed = root.resolve("patch-artifacts/default").resolve(TITLE).resolve(key);
        Files.createDirectories(sealed.getParent());
        Files.move(artifacts, sealed);
        try (var launch = PatchLaunchRoute.open(root, "default", TITLE, selection, key, module,
                () -> new PatchLaunchRoute.Fingerprint(key, app0Hash), () -> {})) {
            check(launch.artifact().equals(sealed), "exact route never points at stock");
            check(launch.saveData().equals(root.resolve("patch-sessions/default").resolve(TITLE)
                    .resolve(key).resolve("fs/savedata0")), "save namespace uses exact profile/title/mix");
            check(Files.notExists(launch.saveData()), "opening a route did not migrate saves");
            rejects(() -> new HostedSaves(root.toFile(), TITLE).openSession().close(), "Quit the game");
            check(Files.readString(stockSave).equals("stock"), "stock save unchanged");
            try {
                launch.stageAppData(() -> { throw new InterruptedException("copy cancelled"); });
                throw new AssertionError("Interrupted private copy succeeded");
            } catch (InterruptedException cancelled) {
                Path fs = launch.saveData().getParent();
                check(Files.notExists(fs.resolve("app0")), "cancelled copy published no app0");
                try (var staged = Files.list(fs)) {
                    check(staged.findAny().isEmpty(), "cancelled copy removed its owned staging");
                }
            }
            var config = launch.prepare(() -> {});
            Path data = launch.saveData().getParent().getParent();
            check(config.environment().get("NATIV_DATA").equals(data.toString()), "isolated native working root");
            check(config.environment().get("RECOMP_FS").equals(data.resolve("fs").toString()), "isolated file system");
            // The launcher canonicalizes the private root, including Windows drive/path casing.
            check(config.environment().get("VITANATIVE_GAME_MODULE").equals(sealed.toRealPath().resolve(module).toString()), "exact compiled module");
            check(!config.environment().containsKey("RECOMP_GAME_OPTIONS"), "do not enable online patched settings");
            Path copied = data.resolve("fs/app0/assets.bin");
            check(Files.readString(copied).equals("stock bytes"), "staged exact verified copy");
            check(!Files.isSameFile(copied, source), "stock input is not a symlink or hardlink");
            check(launch.stageAppData(() -> {}).equals(data), "exact isolated copy reused");
            Files.writeString(copied, "changed in patched process");
            check(Files.readString(source).equals("stock bytes"), "patched writes cannot change stock input");
            rejects(() -> {
                try { launch.stageAppData(() -> {}); }
                catch (InterruptedException cancelled) { throw new IOException(cancelled); }
            }, "no longer matches stock");
            Files.writeString(copied, "stock bytes");
        }
        patchCopyCrashRecovery(root, source, stockSave, selection, key, module);
        rejects(() -> launch(root, "default", "0".repeat(64), key, key, module), "selection changed");
        rejects(() -> launch(root, "second", selection, key, key, module), "selection changed");
        rejects(() -> launch(root, "default", selection, key, "0".repeat(64), module), "Stock inputs");
        rejects(() -> launch(root, "default", selection, "0".repeat(64), "0".repeat(64), module), "Build the exact mix");
        Files.writeString(sealed.resolve("game.img"), "tampered launch fixture");
        rejects(() -> launch(root, "default", selection, key, key, module), "failed validation");
        Files.writeString(sealed.resolve("game.img"), "synthetic image");
        try {
            PatchLaunchRoute.open(root, "default", TITLE, selection, key, module,
                    () -> new PatchLaunchRoute.Fingerprint(key, app0Hash), () -> { throw new InterruptedException("synthetic launch cancelled"); });
            throw new AssertionError("Interrupted patch launch succeeded");
        } catch (InterruptedException cancelled) {
            try (var released = new HostedSaves(root.toFile(), TITLE).openSession()) {
                check(released.isOpen(), "cancelled patch launch released title lock");
            }
        }
        Files.writeString(sealed.resolve("launch.txt"), descriptor + "env NATIV_DATA=stock\n");
        Files.delete(sealed.resolve("patch-build-manifest.txt"));
        PatchArtifacts.seal(sealed, key, module, () -> {});
        try (var launch = PatchLaunchRoute.open(root, "default", TITLE, selection, key, module,
                () -> new PatchLaunchRoute.Fingerprint(key, app0Hash), () -> {})) {
            rejects(() -> {
                try { launch.prepare(() -> {}); }
                catch (InterruptedException cancelled) { throw new IOException(cancelled); }
            }, "descriptor is invalid");
            // The explicit stock openSession() above migrates legacy saves under the title lock.
            Path migrated = new HostedSaves(root.toFile(), TITLE).location().resolve(stockSave.getFileName());
            check(Files.notExists(stockSave, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && Files.readString(migrated).equals("stock"),
                    "stock migration preserved the sentinel and an invalid patch left it intact");
        }
        Files.move(sealed, artifacts);
        Files.writeString(artifacts.resolve("game.img"), "modified image");
        rejects(() -> {
            try { PatchArtifacts.exact(artifacts, key, module, () -> {}); }
            catch (InterruptedException io) { throw new IOException(io); }
        }, "failed validation");
        check(Files.readString(artifacts.resolve("game.img")).equals("modified image"), "invalid artifact was not rewritten");
        Path inputs = Files.createDirectory(root.resolve("separate-inputs"));
        Files.writeString(inputs.resolve("input"), "fixture one");
        String firstTree = PatchArtifacts.inputTree(inputs, () -> {});
        Files.writeString(inputs.resolve("input"), "fixture two");
        check(!firstTree.equals(PatchArtifacts.inputTree(inputs, () -> {})), "game bytes change identity");

        var restarted = new PatchPlanStore(root, "default", TITLE);
        check(restarted.load().selected().equals(active), "per-title persisted across object restart");
        rejects(() -> profile.withSelection("0".repeat(64), () -> {
            throw new AssertionError("outdated queued selection reached publication");
        }), "selection changed");
        profile.withSelection(PatchPlans.selectionKey(plan.entries()), () -> {
            check(restarted.load().selected().equals(active), "only current verified plan can publish");
        });
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        String java = Path.of(System.getProperty("java.home"), "bin", executable).toString();
        int exit = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                PatchPlansTest.class.getName(), root.toString(), ka, kc).inheritIO().start().waitFor();
        check(exit == 0, "independent JVM could not reload selections");
        check(secondProfile.load().selected().isEmpty() && secondProfile.load().packs().isEmpty(), "other profile unaffected");
        rejects(() -> add(profile, envelope("wrong-region", "PCSA00011", REV, stock, 66, 7, false, false)),
                "different title or region");
        add(profile, envelope("overlap", TITLE, REV, stock, 60, 4, false, false));
        String kd = key(PatchPlans.choices(profile.load().packs()), "overlap");
        rejects(() -> profile.verifyAndSave(Set.of(ka,kd), REV, REV, app), "overlap");
        add(profile, envelope("later", TITLE, "01.01", stock, 63, 5, false, false));
        String ke = key(PatchPlans.choices(profile.load().packs()), "later");
        rejects(() -> profile.verifyAndSave(Set.of(ke), REV, REV, app), "do not match");
        rejects(() -> profile.verifyAndSave(Set.of(ka,ke), REV, REV, app), "same title and exact executable");
        byte[] other = stock.clone();
        other[100] = 2;
        Path wrong = root.resolve("wrong.elf");
        Files.write(wrong, other);
        rejects(() -> profile.verifyAndSave(Set.of(kb), REV, REV, wrong), "executable checksum");
        add(profile, envelope("invalid-output", TITLE, REV, stock, 64, 6, false, true));
        String kf = key(PatchPlans.choices(profile.load().packs()), "invalid-output");
        rejects(() -> profile.verifyAndSave(Set.of(kf), REV, REV, app), "output checksum");
        add(profile, envelope("invalid-original-byte", TITLE, REV, stock, 65, 6, true, false));
        String kg = key(PatchPlans.choices(profile.load().packs()), "invalid-original-byte");
        rejects(() -> profile.verifyAndSave(Set.of(kg), REV, REV, app), "does not match the stock");
        rejects(() -> add(profile, a.replaceFirst("\\{", "{\"bundle\":1,")), "Invalid Vita Native patch JSON");
        rejects(() -> add(profile, a.substring(0, a.length() - 1) + ",\"script\":\"deny\"}"), "Unexpected fields");
        rejects(() -> profile.add(new ByteArrayInputStream(new byte[PatchPlans.MAX_PACK + 1])), "exceeds");
        check(restarted.load().selected().equals(active), "all rejected plans left old plan intact");
        check(Arrays.equals(Files.readAllBytes(app), stock) && Files.readString(save).equals("unchanged"), "original untouched");
        String secondFile = choices.stream().filter(choice -> choice.entry().id().equals("c")).findFirst().orElseThrow().pack().id();
        check(profile.remove(secondFile).selected().equals(Set.of(ka)), "removing a file removes only its selections");
        check(profile.verifyAndSave(Set.of(), "", "", null) == null && profile.load().selected().isEmpty(), "clear all");
        System.out.println("Android patch plan core passed: two independent files, restart, profile, exact input, conflicting edits, bounds, no original writes.");
    }

    private static String key(List<PatchPlans.Choice> choices, String id) {
        return choices.stream().filter(choice -> choice.entry().id().equals(id)).findFirst().orElseThrow().key();
    }
}
