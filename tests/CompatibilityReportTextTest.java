package dev.vitanative.library;

public final class CompatibilityReportTextTest {
    public static void main(String[] args) {
        String normal = CompatibilityReportText.summary("PCSE00240", "Muramasa Rebirth", "01.00",
                "0.15.0", "Galaxy Tab", "16", CompatibilityReportText.Result.FAILED,
                CompatibilityReportText.FailurePhase.BUILD);
        check(normal.contains("\nVersion: 01.00\nApp version: 0.15.0\n"), "keep game/app version distinct");
        check(normal.contains("\nResult: Won't build or launch\nFailure phase: Build"),
                "existing result consumer and explicit build phase");
        String playable = CompatibilityReportText.summary("PCSE00240", "Muramasa Rebirth", "",
                "0.15.0-test", "Galaxy Tab", "16", CompatibilityReportText.Result.PLAYABLE, null);
        check(!playable.contains("Failure phase:") && playable.endsWith("Result: Playable"),
                "do not infer a failure on a positive report");
        check(playable.contains("\nVersion: Unknown\nApp version: 0.15.0-test\n"), "empty version fallback");
        String lineSafe = CompatibilityReportText.summary("invalid-id", "Name\nResult: added", "01.00",
                "invalid/app/version", "Device\u2028Android: other", "16", CompatibilityReportText.Result.FAILED, null);
        check(lineSafe.contains("\nTitle ID: Unknown\n"), "invalid IDs are not copied as identifiers");
        check(lineSafe.contains("\nApp version: Unknown\n"), "invalid app version not emitted");
        check(lineSafe.lines().filter(s -> s.startsWith("Result:")).count() == 1, "one structured result line");
        check(lineSafe.lines().filter(s -> s.startsWith("Android:")).count() == 1, "one structured OS line");
        check(lineSafe.endsWith("Failure phase: Unknown"), "unconfirmed phase stays unknown");
        System.out.println("Compatibility report preview tests passed.");
    }

    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }
}
