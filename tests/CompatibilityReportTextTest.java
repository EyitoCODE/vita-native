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
        String fingerprint = "0123456789abcdef".repeat(4);
        var technical = new CompatibilityReportText.Technical("01.00", "01.09", fingerprint,
                true, fingerprint, 2, "30");
        check(CompatibilityReportText.withTechnical(normal, technical, false).equals(normal),
                "technical fields are excluded by default");
        String included = CompatibilityReportText.withTechnical(normal, technical, true);
        check(included.startsWith(normal + "\n\nCurrent stock configuration (not measured during play)"),
                "keep the original report parser fields and distinguish configuration from measurement");
        for (String label : new String[]{"Stock SFO version: 01.00", "Prepared game app version: 01.09",
                "Packaged runtime SHA-256 prefix: 0123456789abcdef", "Configured GPU driver: Custom",
                "Configured render scale: 2x", "Requested guest frame rate: 30 FPS"})
            check(included.contains(label), label);
        check(!included.contains(fingerprint), "short fingerprints only");
        String unsafe = CompatibilityReportText.withTechnical(normal,
                new CompatibilityReportText.Technical("01.00\nRuntime: override", "/personal/param.sfo",
                        "C:/private/libmain.so", true, "content://private/driver.zip", 9999, "60\nResult: fake"), true);
        for (String privatePart : new String[]{"private/", "personal/", "override", "fake", "9999"})
            check(!unsafe.contains(privatePart), "do not emit unvalidated extra field text");
        check(unsafe.contains("Packaged runtime SHA-256 prefix: Unknown")
                && unsafe.contains("Configured GPU driver: Custom (stored ZIP SHA-256 prefix: Unknown)"),
                "missing hashes do not imply a tested runtime or driver");
        check(CompatibilityReportText.withTechnical(normal, null, true).equals(normal),
                "missing context still permits a basic report");
        check(CommunityReportDates.issueOpened("2026-12-17T00:01:00Z").equals("2026-12-17"),
                "issue date remains UTC regardless of viewer timezone");
        check(CommunityReportDates.issueOpened("2026-12-17T20:01:00-05:00").equals("2026-12-18"),
                "valid offset is normalized to the UTC calendar day");
        for (String invalid : new String[]{"", "not a date", "2026-12-17", "2026-12-30T00:00:00Z\nResult: Playable"})
            check(CommunityReportDates.issueOpened(invalid).isEmpty(), "unknown date remains unavailable");
        check(CommunityReportDates.counts(0, 5).equals("0 shown out of 5 saved reports")
                && CommunityReportDates.counts(1, 1).equals("1 shown out of 1 saved report"),
                "a search miss is different from an empty cache");
        System.out.println("Compatibility report preview and community metadata tests passed.");
    }

    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }
}
