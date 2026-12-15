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
        System.out.println("Build feedback privacy and messaging tests passed.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
