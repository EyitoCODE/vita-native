package dev.vitanative.library;

public final class BuildFeedbackTest {
    public static void main(String[] args) {
        String fake = "permission denied for /data/user/0/private/game.zip and content://example/user/email@example.test";
        String summary = BuildFeedback.clipboardSummary("PCSE00240", 2, fake);
        require(summary.contains("PCSE00240") && summary.contains("Step 2 of 8")
                && summary.contains("could not access") && summary.contains("Reconnect"), "Expected actionable summary");
        require(!summary.contains("/data/") && !summary.contains("content://") && !summary.contains("@")
                && !summary.contains("game.zip"), "Clipboard included raw diagnostics");
        String unknown = BuildFeedback.clipboardSummary("invalid:title", 99, "arbitrary secret identifier");
        require(unknown.contains("Before the first build step") && !unknown.contains("invalid:")
                && !unknown.contains("secret"), "Unexpected fallback");
        require(BuildFeedback.hint("Free up at least 2 GB of internal storage.").reason().contains("storage"),
                "Storage failure classification");
        require(BuildFeedback.hint("The selected game license is too large.").reason().contains("license"),
                "License failure classification");
        System.out.println("Build feedback privacy and messaging tests passed.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
