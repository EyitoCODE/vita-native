package dev.vitanative.library;

public final class BuildFeedbackTest {
    public static void main(String[] args) {
        String fake = "permission denied for /data/user/0/private/game.zip and content://example/user/email@example.test";
        for (var kind : java.util.List.of(BuildResultPolicy.Kind.PREPARED, BuildResultPolicy.Kind.GAME, BuildResultPolicy.Kind.UPDATE)) {
            String detail = BuildFeedback.terminalFailure(kind, BuildFeedback.Cause.UNKNOWN, 8, 0,
                    "Could not verify the pre-build save backup. Game and saves were kept.");
            require(detail.contains("Manage Saves") && detail.contains("before changing the game"), "Save backup failure advice");
            String low = BuildFeedback.terminalFailure(kind, BuildFeedback.Cause.STORAGE, 8, 0,
                    "Could not verify the pre-build save backup. Game and saves were kept.");
            require(!low.contains("review recovery before retrying"), "Storage failure retains storage advice");
        }
        String summary = BuildFeedback.clipboardSummary(2, BuildFeedback.classify(fake), 0);
        require(summary.contains("Step 2 of 8") && summary.contains("could not access")
                && summary.contains("Reconnect"), "Expected actionable summary");
        require(!summary.contains("/data/") && !summary.contains("content://") && !summary.contains("@")
                && !summary.contains("game.zip"), "Summary included raw diagnostics");
        require(BuildFeedback.classify("A selected game file failed ZIP integrity verification.") == BuildFeedback.Cause.INPUT,
                "Invalid game content should not be blamed on compiler support");
        require(BuildFeedback.classify("Empty game input or not enough private space for extraction.") == BuildFeedback.Cause.STORAGE,
                "Extraction space");
        String unknown = BuildFeedback.clipboardSummary(99, BuildFeedback.classify("arbitrary secret identifier"), 0);
        require(unknown.contains("Before the first build step") && !unknown.contains("secret"), "Unexpected fallback");
        require(BuildFeedback.hint("Free up at least 2 GB of internal storage.").reason().contains("storage"),
                "Storage failure classification");
        require(BuildFeedback.hint("The selected game license is too large.").reason().contains("license"),
                "License failure classification");
        require(BuildFeedback.classify("Killed: SIGKILL (137), worker in /memory/game") == BuildFeedback.Cause.UNKNOWN,
                "A killed child or path must not be called low memory");
        String compiler = BuildFeedback.clipboardSummary(6, BuildFeedback.Cause.TOOL_EXIT, 137);
        require(compiler.contains("Compile native files") && compiler.contains("exit code 137")
                && compiler.contains("first compiler error") && !compiler.contains("memory"), "Wrong child exit advice");
        String linked = BuildFeedback.clipboardSummary(7, BuildFeedback.Cause.TOOL_EXIT, 1);
        require(linked.contains("Link native module") && linked.contains("linking"), "Wrong link advice");
        String interrupted = BuildFeedback.clipboardSummary(6, BuildFeedback.Cause.INTERRUPTED, 0);
        require(interrupted.contains("interrupted") && interrupted.contains("did not confirm a cause")
                && !interrupted.contains("exit code"), "Unknown interruptions need cautious wording");
        require(BuildFeedback.clipboardSummary(6, BuildFeedback.Cause.LOW_MEMORY, 0).contains("Android reported"),
                "Explicit Android memory pressure should be attributed");
        require(BuildFeedback.classify("Reconnect the game data drive and check Vita Native's All files access.")
                == BuildFeedback.Cause.ACCESS, "Missing direct-drive recovery");
        require(BuildFeedback.classify("The selected ZIP cannot be read. Choose it again or reconnect its drive.")
                == BuildFeedback.Cause.ACCESS, "Unreadable ZIP must offer a new picker grant");
        require(BuildFeedback.classify("java.io.IOException: No space left on device")
                == BuildFeedback.Cause.STORAGE, "Mid-build storage failure");
        String patchLink = BuildFeedback.patchFailure(7, BuildFeedback.Cause.TOOL_EXIT, 139, null);
        require(patchLink.contains("Link native module") && patchLink.contains("139")
                && patchLink.contains("Stock Play and saves") && !patchLink.contains("build log"), "Wrong patch tool advice");
        String invalidCache = BuildFeedback.patchFailure(0, BuildFeedback.Cause.UNKNOWN, 0,
                "An exact cached patch artifact failed validation; it was not overwritten.");
        require(invalidCache.contains("was not overwritten") && invalidCache.contains("cannot repair"), "Unsafe cache advice");
        String patchPrivate = BuildFeedback.patchFailure(1, BuildFeedback.Cause.UNKNOWN, 0, fake);
        require(!patchPrivate.contains("content:") && !patchPrivate.contains("game.zip") && !patchPrivate.contains("@"),
                "Patch refusal leaked raw diagnostics");
        String patchStorage = BuildFeedback.patchFailure(0, BuildFeedback.Cause.STORAGE, 0,
                "Free at least 2 GB of internal storage.");
        require(patchStorage.contains("2 GB") && patchStorage.contains("Free internal storage"), "Patch storage advice");
        String compile = BuildFeedback.stageText(6);
        var first = BuildFeedback.screenStatus(compile + "\nCompiler workers: 1 / 8", true);
        var next = BuildFeedback.screenStatus(compile + "\nCompiler workers: 8 / 8", true);
        require(first.headline().equals(compile) && next.headline().equals(first.headline())
                && !next.detail().equals(first.detail()), "Worker updates must not change the live headline");
        require(BuildFeedback.screenStatus(BuildFeedback.stageText(7) + "\nLinking", true).headline()
                .equals(BuildFeedback.stageText(7)), "Linking changes the live headline");
        require(BuildFeedback.screenStatus("Build paused.", true).detail().isEmpty()
                && BuildFeedback.screenStatus("Build paused.", true).headline().equals("Build paused."),
                "Pause stays in the live headline");
        String failed = "Failed at: " + compile + "\n\nReconnect the drive and retry.";
        require(BuildFeedback.screenStatus(failed, false).headline().equals(failed)
                && BuildFeedback.screenStatus(failed, false).detail().isEmpty(), "Full terminal advice stays live");
        String unknownState = "Waiting\nReconnect the drive.";
        require(BuildFeedback.screenStatus(unknownState, true).headline().equals(unknownState)
                && BuildFeedback.screenStatus(compile + "\nOld detail", false).detail().isEmpty(),
                "Only known active step headings are split");
        var diagnostic = new PreparedCompilerDiagnostics();
        diagnostic.accept("Prepared input was not generated: This generator only accepts self-contained inputs without external imports.");
        diagnostic.accept("Prepared build failed: Command '/data/user/0/private/game.elf /tmp/analyze.py' returned non-zero exit status 1.");
        diagnostic.accept("  File \"/data/user/0/private/analyze.py\", line 123, in main");
        diagnostic.accept("KeyError: private@example.com content://secret/file.rif");
        diagnostic.accept("4 functions, 9 imports, 32 instructions, 1 unsupported -> /data/private/game.elf");
        diagnostic.accept("import entry of size 0x20 at 0x42");
        String report = diagnostic.report();
        require(report.contains("without external imports") && report.contains("analyze.py:123")
                && report.contains("KeyError") && report.contains("9 imports") && report.contains("0x20"),
                "Compiler diagnostic loses useful evidence");
        require(!report.contains("/data/") && !report.contains("content://") && !report.contains("@")
                && !report.contains("game.elf") && !report.contains("file.rif"), "Compiler diagnostic leaks raw data");
        var unknownDiagnostic = new PreparedCompilerDiagnostics();
        unknownDiagnostic.accept("secret /storage/emulated/0/secret.rif " + "x".repeat(20000));
        require(unknownDiagnostic.report().equals("Compiler returned no recognized diagnostic."), "Unrecognized output leaked");
        require(BuildFeedback.classify("Not enough storage for the prepared compiler.") == BuildFeedback.Cause.STORAGE,
                "Prepared storage diagnosis");
        require(BuildFeedback.classify("Free internal storage for PKG extraction and compilation.") == BuildFeedback.Cause.STORAGE,
                "PKG storage diagnosis");
        require(BuildFeedback.classify("Could not open the selected plain ELF.") == BuildFeedback.Cause.ACCESS,
                "ELF file-provider diagnosis");
        require(BuildFeedback.classify("Set up verified firmware before using patches.") == BuildFeedback.Cause.FIRMWARE,
                "Verified firmware diagnosis");
        require(BuildFeedback.classify("Select the base game instead of an update or add-on.") == BuildFeedback.Cause.INPUT,
                "Input edition mismatch");
        for (var kind : BuildResultPolicy.Kind.values()) {
            var row = new BuildQueueHistory.Entry("PCSA00011", "Synthetic", kind,
                    BuildQueueHistory.Status.FAILED, BuildFeedback.Cause.TOOL_EXIT, 6, 42, false);
            require(row.detail().contains("Next:") && row.detail().contains("42")
                    && row.failureReport("0.15.2").contains("Next:"), "Missing terminal advice for " + kind);
            String safe = BuildFeedback.terminalFailure(kind, BuildFeedback.Cause.UNKNOWN, 4, 0, fake);
            require(!safe.contains("/data/") && !safe.contains("content://") && !safe.contains("@")
                    && !safe.contains("game.zip"), "Terminal message included private exception for " + kind);
        }
        var pkg = BuildFeedback.preparedFailure(BuildFeedback.Cause.TOOL_EXIT, 2, 1, null);
        require(pkg.contains("preparing game input") && pkg.contains("matching license")
                && !pkg.contains("reading ELF") && !pkg.contains("compiler stopped"), "Unconfirmed PKG input error mislabelled");
        String changed = BuildFeedback.preparedFailure(BuildFeedback.Cause.UNKNOWN, 0, 0,
                "The reviewed profile or storage location changed.");
        require(changed.contains("changed") && changed.contains("selected profile") && changed.contains("Review"), "Lost exact safe re-review reason");
        String cache = BuildFeedback.terminalFailure(BuildResultPolicy.Kind.PATCH, BuildFeedback.Cause.UNKNOWN, 0, 0,
                "An exact cached patch artifact failed validation; it was not overwritten.");
        require(cache.contains("cannot repair") && cache.contains("not overwritten"), "Unsafe cache retry");
        require(BuildFeedback.fix(BuildFeedback.Cause.STORAGE) == BuildFeedback.Fix.STORAGE
                && BuildFeedback.fix(BuildFeedback.Cause.DRIVE) == BuildFeedback.Fix.FOLDERS
                && BuildFeedback.fix(BuildFeedback.Cause.ACCESS) == BuildFeedback.Fix.FOLDERS
                && BuildFeedback.fix(BuildFeedback.Cause.TOOL_EXIT) == BuildFeedback.Fix.NONE,
                "Only safe settings fix routes may be suggested");
        require(BuildFeedback.retryLabel(BuildResultPolicy.Kind.PREPARED, BuildFeedback.Cause.LICENSE).contains("license")
                && BuildFeedback.retryLabel(BuildResultPolicy.Kind.UPDATE, BuildFeedback.Cause.STORAGE).contains("update"),
                "Relevant review labels");
        System.out.println("Build feedback privacy, messaging and accessible status tests passed.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
