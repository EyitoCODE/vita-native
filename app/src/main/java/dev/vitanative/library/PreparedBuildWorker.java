package dev.vitanative.library;

import android.content.Context;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Worker for already-unprotected ELF inputs. The app service owns queue state and pause locking. */
final class PreparedBuildWorker {
    private PreparedBuildWorker() {}

    enum Step { INPUT, COMPILE, SHADERS }
    enum Phase { PREFLIGHT, PREPARED_INPUT, TOOLKIT, GUEST_GENERATION, SHADERS, VERIFY_PUBLISH, CLEANUP }

    interface Host {
        void awaitStorage(long required, boolean beforeWorkspace) throws IOException, InterruptedException;
        default void awaitStorage(long required) throws IOException, InterruptedException {
            awaitStorage(required, false);
        }
        void attachPauseMarker(Path marker) throws IOException;
        void clearPauseMarker();
        void checkCancelled() throws IOException;
        void waitForResume() throws IOException, InterruptedException;
        void progress(Step step, String detail, int percent);
        void phase(Phase phase);
        void runCompiler(Path toolkit, Path work, Path log, Path... args) throws Exception;
        void runShaderCompiler(Path toolkit, Path work, Path log, Path... args) throws Exception;
        default void packageInputPhase(PkgInstallerDiagnostics.Phase phase) {}
        default void runPackageInstaller(PkgInstallerDiagnostics.Phase phase, Path toolkit, Path work, Path log, Path... args) throws Exception {
            throw new IOException("Licensed PKG installer unavailable.");
        }
        boolean interruptedByService();
        void beforePublish() throws IOException, InterruptedException;
    }

    // Immediately before publication, under the existing title lock. If the
    // selected profile's nonempty save cannot be backed up, publication stops.
    private static void safeguardSaves(Context context, PreparedBuildRequest request, Host host) throws IOException {
        host.checkCancelled();
        try {
            new HostedSaves(context.getFilesDir(), request.title(), request.profile()).backupBeforeBuildLocked();
        } catch (IOException unavailable) {
            throw new IOException("Could not verify the pre-build save backup. Game and saves were kept.", unavailable);
        }
        host.checkCancelled();
        if (!request.current(context) || !request.targetAvailable(context.getFilesDir().toPath().resolve("games").resolve(request.title())))
            throw new IOException("The reviewed build destination or profile changed.");
    }

    private record Input(PlainGameInput.Staged game, java.util.List<Path> arguments,
                         PreparedDataMatch.InputIdentity identity, byte[] data) {}

    static void build(Context context, PreparedBuildRequest request, Host host) throws Exception {
        host.phase(Phase.PREFLIGHT);
        host.checkCancelled();
        if (!request.current(context) || !request.matchesReview() || !request.sourceReviewedForQueue()
                || !request.supportsReviewedTarget(new HostedBuild(context, request.title()))
                || request.startup() != null && PreparedBuildRequest.launchCompatibility(context) == null)
            throw new IOException("The reviewed profile or storage location changed.");
        Path files = context.getFilesDir().toPath();
        Path games = files.resolve("games");
        Path root = games.resolve(request.title());
        if (!request.targetAvailable(root) || !GameRemoval.localPath(files, root.resolve("save.lock")))
            throw new IOException("The prepared build target changed or needs local storage.");
        var plan = request.plan();
        Path work = BuildWorkspaceFiles.openWorkspace(PreparedCheckpoint.workspace(files, request.title(), plan.id()),
                () -> context.getFilesDir().getUsableSpace(), required -> host.awaitStorage(required, true));
        boolean sealed = false;
        boolean publishing = false;
        try {
            FreeSpaceCleanup.markWorkspace(context, work);
            Path bin = Paths.get(context.getApplicationInfo().nativeLibraryDir);
            Path toolkit = work.resolve("toolkit");
            Path output = work.resolve("staged");
            host.phase(Phase.PREPARED_INPUT);
            long inputSpace = request.sourceKind() == PlainGameInput.ELF
                    ? BuildWorkspaceFiles.REQUIRED_SPACE_BYTES : PlainGameInput.STAGING_SPACE;
            Input input = BuildWorkspaceFiles.retryStage(work, "input-", inputSpace, source -> {
                host.waitForResume();
                host.progress(Step.INPUT, "Checking the selected plain ELF files", -1);
                PlainGameInput.Staged game = request.sourceKind() == PlainGameInput.ELF ? null
                        : request.sourceKind() == PlainGameInput.PKG
                        ? LicensedPkgInput.stage(context, request, source, bin, host)
                        : PlainGameInput.stage(context, request.main(), request.sourceKind(),
                        source, request.title(), request.version(), request.archivePrefix(),
                        value -> host.progress(Step.INPUT, "Extracting selected game · " + value / 10 + "%", value),
                        host::checkCancelled);
                var args = game == null
                        ? request.stage(context, source, toolkit, bin.resolve("libvita_zig.so"),
                        bin.resolve("libmain.so"), output, host::checkCancelled)
                        : request.sourceKind() == PlainGameInput.PKG
                        ? request.stagedLicensedGameArgs(context, game, source, toolkit, bin.resolve("libvita_zig.so"),
                        bin.resolve("libmain.so"), output, host::checkCancelled)
                        : request.stagedGameArgs(game.main(), toolkit, bin.resolve("libvita_zig.so"),
                        bin.resolve("libmain.so"), output, host::checkCancelled);
                PreparedDataMatch.InputIdentity identity;
                byte[] data = null;
                if (game != null) {
                    host.progress(Step.INPUT, "Checking the staged game data", 1000);
                    data = PreparedDataMatch.fingerprint(game.app0(), host::checkCancelled);
                    if (request.startup() != null) {
                        args = PlainStartupSelection.verifyAndAppend(game, data, new FirmwareStore(context).read(),
                                source.resolve("plain-startup-firmware"), request.startup(), args, host::checkCancelled);
                    }
                    identity = PreparedDataMatch.gameIdentity(args);
                } else {
                    String fingerprint = java.util.Base64.getEncoder().encodeToString(
                            PreparedDataMatch.fingerprint(source, host::checkCancelled));
                    identity = new PreparedDataMatch.InputIdentity(fingerprint, fingerprint);
                }
                return new Input(game, args, identity, data);
            }, host::awaitStorage);
            var game = input.game();
            byte[] fingerprint = input.data();
            if (request.stockPreparedRebuild()) {
                // Reject a mismatching source before toolkit extraction or compilation.
                // Recheck under the same non-recovering title lock again at publication.
                if (!GameRemoval.localPath(files, root.resolve("save.lock")))
                    throw new IOException("Stock rebuild requires private local storage.");
                try (var lock = new HostedSaves(context.getFilesDir(), request.title()).openPatchBuildSession()) {
                    if (!request.current(context) || !request.targetAvailable(root))
                        throw new IOException("The reviewed stock build changed.");
                    LegacyStockMigration.verifySelectedSource(root, request.previous(), fingerprint, input.identity());
                    LegacyStockMigration.verifyPrepared(root, request.previous(), host::checkCancelled);
                }
            }
            long updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            var edition = new PreparedPlay.Edition(request.title(), request.version(), updated,
                    PreparedBuildRequest.launchCompatibility(context));
            String identity = PreparedCheckpoint.digest(input.identity().compiler(), fingerprint == null ? ""
                    : java.util.Base64.getEncoder().encodeToString(fingerprint));
            Path recovered = request.recovery() == null ? null :
                    BuildWorkspaceFiles.retryStage(work, "restore-", 0, run -> {
                        host.waitForResume();
                        host.progress(Step.INPUT, "Verifying interrupted compiler output", 1000);
                        return PreparedCheckpoint.restore(files, run, request.recovery(), edition, identity,
                                host::checkCancelled);
                    }, host::awaitStorage);
            if (recovered == null || game != null && request.shaderMode() != 1) {
                host.phase(Phase.TOOLKIT);
                BuildWorkspaceFiles.retryStage(work, "kit-", 0, unpacked -> {
                    host.waitForResume();
                    host.progress(Step.INPUT, "Preparing compiler toolkit", 1000);
                    PreparedBuildRequest.unpack(context, unpacked, host::checkCancelled);
                    return Files.move(unpacked, toolkit);
                }, host::awaitStorage);
            }

            host.phase(Phase.GUEST_GENERATION);
            Path staged = BuildWorkspaceFiles.retryStage(work, "compile-", 0, run -> {
                host.waitForResume();
                if (recovered != null) {
                    host.progress(Step.COMPILE, "Reusing verified compiler output", 1000);
                    return recovered;
                }
                host.progress(Step.COMPILE, "Generating and compiling the selected plain ELF files", -1);
                Path result = run.resolve("staged");
                for (String asset : java.util.List.of("compile_guest.py", "build_prepared_guest.py")) {
                    try (var stream = context.getAssets().open("build/" + asset)) {
                        Files.copy(stream, run.resolve(asset));
                    }
                }
                var command = new java.util.ArrayList<>(java.util.List.of(bin.resolve("libvita_python.so"),
                        run.resolve("compile_guest.py"), Paths.get("--prepared")));
                for (Path arg : input.arguments()) command.add(arg.equals(output) ? result : arg);
                var memory = new android.app.ActivityManager.MemoryInfo();
                context.getSystemService(android.app.ActivityManager.class).getMemoryInfo(memory);
                int limit = PreparedBuildRequest.workerLimit(request.workers(), Runtime.getRuntime().availableProcessors(),
                        memory.availMem, memory.lowMemory);
                host.progress(Step.COMPILE, "Compiler CPU count: " + request.workers() + " requested, up to " + limit
                        + " worker(s) after memory and device checks", -1);
                command.add(Paths.get("--cpu-count"));
                command.add(Paths.get(Integer.toString(limit)));
                command.add(Paths.get("--memory"));
                command.add(Paths.get(Long.toString(Math.max(1, memory.availMem))));
                try {
                    host.attachPauseMarker(run.resolve("user-paused"));
                    host.runCompiler(toolkit, run, run.resolve("build.log"), command.toArray(new Path[0]));
                } finally { host.clearPauseMarker(); }
                return result;
            }, host::awaitStorage);
            Path compiled = BuildWorkspaceFiles.retryStage(work, "collect-", 0, run -> {
                host.waitForResume();
                return Files.move(staged, work.resolve("compiled"), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            }, host::awaitStorage);
            BuildWorkspaceFiles.retryStage(work, "proof-", 0, run -> {
                host.waitForResume();
                if (request.startup() != null)
                    PreparedPlay.verifyStartup(compiled.resolve("modules"), edition, request.startup().names());
                PreparedDataMatch.stampInput(run, compiled, input.identity().game());
                PreparedCheckpoint.seal(work, run, plan, edition, identity, host::checkCancelled);
                if (fingerprint != null) {
                    PreparedDataMatch.stamp(run, fingerprint);
                    Files.move(run.resolve("app0.sha256"), compiled.resolve("app0.sha256"));
                }
                return true;
            }, host::awaitStorage);
            sealed = Files.isRegularFile(work.resolve("compile.sha256"), java.nio.file.LinkOption.NOFOLLOW_LINKS);
            Path shaders = null;
            int shaderMode = request.shaderMode();
            if (game != null && shaderMode != 1) {
                host.phase(Phase.SHADERS);
                shaders = BuildWorkspaceFiles.retryStage(work, "shaders-", 0, run -> {
                    host.waitForResume();
                    host.progress(Step.SHADERS, "Preparing supported SPIR-V shaders", -1);
                    try {
                        Path archive = run.resolve("shaders.bin");
                        Path shaderTool = ShaderPreparation.copyScript(context, run);
                        host.runShaderCompiler(toolkit, run, run.resolve("build.log"),
                                bin.resolve("libvita_python.so"), shaderTool, bin.resolve("libmain.so"),
                                game.app0(), archive, Paths.get(shaderMode == 3 ? "maximum" : "balanced"));
                        return archive;
                    } catch (IOException | RuntimeException unavailable) {
                        host.checkCancelled();
                        if (unavailable instanceof IOException io && BuildWorkspaceFiles.exhausted(io)) throw io;
                        android.util.Log.w("VitaShaders", "Using runtime shader translation");
                        return null;
                    }
                }, host::awaitStorage);
            }
            host.checkCancelled();
            host.beforePublish();
            if (request.startup() != null) {
                if (!request.startup().firmwareIdentity().equals(new FirmwareStore(context).read().patchBuildIdentity())
                        || !PreparedDataMatch.verifyModules(compiled, host::checkCancelled)
                        || !PreparedDataMatch.verifyData(compiled, game.app0(), host::checkCancelled))
                    throw new IOException("The reviewed firmware or staged build changed.");
                host.checkCancelled();
            }
            if (!request.current(context) || !request.targetAvailable(root))
                throw new IOException("The reviewed build destination changed.");
            publishing = true;
            host.phase(Phase.VERIFY_PUBLISH);
            Path data = game == null ? null : game.app0();
            if (request.legacyToken() != null) {
                Path ready = work.resolve("ready");
                PreparedPlay.publish(ready, compiled, edition, data);
                if (!GameRemoval.localPath(files, root.resolve("save.lock")))
                    throw new IOException("Rebuild requires private local storage.");
                try (var lock = new HostedSaves(context.getFilesDir(), request.title()).openShaderPreparationSession()) {
                    if (!request.current(context) || !request.targetAvailable(root))
                        throw new IOException("The reviewed existing game changed.");
                    safeguardSaves(context, request, host);
                    if (request.classicPlainMigration())
                        LegacyPkgPublication.publishPlain(root, ready.resolve(request.title()), edition, request.legacyToken(), host::checkCancelled);
                    else LegacyPkgPublication.publish(root, ready.resolve(request.title()), edition, request.legacyToken());
                }
                // Forced internal for this migration: never overwrite an external
                // data folder that may still be referenced by the retained backup.
                new VitaNativeStorage(context).placePreparedBuild(request);
            } else if (request.previous() == null) {
                // A crash before the final move must not strand a half-installed title.
                Path ready = work.resolve("ready");
                PreparedPlay.publish(ready, compiled, edition, data);
                if (!request.current(context) || !GameRemoval.localPath(files, root.resolve("save.lock")))
                    throw new IOException("The prepared build destination changed.");
                BuildWorkspaceFiles.exposeTitle(ready, games, request.title());
                new VitaNativeStorage(context).placePreparedBuild(request);
            } else {
                if (!GameRemoval.localPath(files, root.resolve("save.lock")))
                    throw new IOException("Rebuild requires private local storage.");
                try (var lock = new HostedSaves(context.getFilesDir(), request.title()).openPatchBuildSession()) {
                    if (!request.current(context)) throw new IOException("The reviewed rebuild destination changed.");
                    if (request.stockPreparedRebuild()) {
                        if (!request.targetAvailable(root) || !request.sourceReviewedForQueue())
                            throw new IOException("The reviewed stock build changed.");
                        LegacyStockMigration.verifyPrepared(root, request.previous(), host::checkCancelled);
                    }
                    if (!PreparedDataMatch.verifyInput(PreparedPlay.slot(root, false), input.identity())
                            && (request.startup() != null || request.upgrade() != null))
                        throw new IOException("Cannot verify the installed executable for a startup module rebuild.");
                    if (request.startup() != null && !PreparedDataMatch.verifyData(
                            PreparedPlay.slot(root, false), data, host::checkCancelled))
                        throw new IOException("Cannot verify the installed data for a startup module rebuild.");
                    if (request.upgrade() != null) {
                        for (Path retained : PreparedPlay.retainedSlots(root))
                            if (!PreparedDataMatch.verifyInput(retained, input.identity()))
                                throw new IOException("Cannot verify a retained executable for an incompatible upgrade.");
                    }
                    safeguardSaves(context, request, host);
                    if (request.upgrade() != null) PreparedPlay.replaceUpgrade(root, compiled, edition, request.previous(),
                            request.upgrade(), data, host::checkCancelled);
                    else PreparedPlay.replace(root, compiled, edition, request.previous(), data, host::checkCancelled);
                    if (request.current(context) || request.currentPublishedStock(context, edition))
                        new VitaNativeStorage(context).syncPreparedSelectionLocked(request.title());
                }
            }
            if (shaders != null) ShaderCache.publish(context, request.title(), shaders);
        } finally {
            host.clearPauseMarker();
            host.phase(Phase.CLEANUP);
            try {
                // Only an interrupted review may reuse this checkpoint. Explicit cancellation still clears it.
                if (!sealed || publishing || !host.interruptedByService()) BuildWorkspaceFiles.remove(work);
            } catch (IOException cleanupFailure) {
                // Keep cleanup from replacing the compiler error or a successful publication.
                android.util.Log.w("VitaNativeBuild", "Could not remove prepared build scratch files", cleanupFailure);
            }
        }
    }
}
