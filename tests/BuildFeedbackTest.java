package dev.vitanative.library;

public final class BuildFeedbackTest {
    public static void main(String[] args) {
        String fake = "permission denied for /data/user/0/private/game.zip and content://example/user/email@example.test";
        String summary = BuildFeedback.clipboardSummary(2, BuildFeedback.classify(fake), 0);
        require(summary.contains("Step 2 of 8") && summary.contains("could not access")
                && summary.contains("Reconnect"), "Expected actionable summary");
        require(!summary.contains("/data/") && !summary.contains("content://") && !summary.contains("@")
                && !summary.contains("game.zip"), "Summary included raw diagnostics");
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
        System.out.println("Build feedback privacy, messaging and accessible status tests passed.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
