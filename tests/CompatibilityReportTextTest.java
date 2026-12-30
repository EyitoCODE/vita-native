package dev.vitanative.library;

public final class CompatibilityReportTextTest {
    public static void main(String[] args) {
        int cases=0;
        for(int width:new int[]{280,320,360,540,560,592,640,800,1280})for(int height:new int[]{240,360,800})
            for(float font:new float[]{1,1.15f,1.25f,1.3f,1.5f,2}){
                int dialog=DiagnosticPresentationPolicy.dialogWidth(width);
                check(dialog>=1&&dialog<=620&&dialog<=width,"bounded review dialog");
                check(DiagnosticPresentationPolicy.columns(width,height,font)==(width>height&&dialog>=560&&font<=1.25f),
                        "comparison uses stacked labels when constrained");
                cases++;
            }
        check(!DiagnosticPresentationPolicy.columns(640,360,Float.NaN),"invalid scale stays stacked");
        System.out.println("diagnostic review layout "+cases+" cases");
        check(CommunityRating.improved(CommunityRating.BROKEN, CommunityRating.PLAYABLE)
                && !CommunityRating.improved(null, CommunityRating.PLAYABLE)
                && !CommunityRating.improved(CommunityRating.BROKEN, CommunityRating.MIXED)
                && !CommunityRating.improved(CommunityRating.PLAYABLE, CommunityRating.PERFECT),
                "notify only for a transition to playable");

        check(CommunityRating.PERSONAL.get(4) == CommunityRating.PLAYABLE
                && CommunityRating.PERSONAL.get(5) == CommunityRating.PERFECT
                && CommunityRating.personalIndex(-1) == 0 && CommunityRating.personalIndex("5") == 0, "local ratings");
        String state = "PCSE00240|56|1|2|loaded";
        check(DeviceReport.sameBuild(state, "PCSE00240", 56)
                && !DeviceReport.sameBuild(state, "PCSE00240", 5)
                && !DeviceReport.sameBuild(state, "PCSB00240", 56)
                && !DeviceReport.sameBuild(state + "|private", "PCSE00240", 56), "exact crash marker");
        var report = new PerformanceLog.Report("private-profile", "PCSE00240", "session");
        try {
            String header = "elapsed_guest_ns,guest_frame_ns,segment\n";
            String stats = PerformanceLog.previewStatistics(report,
                    (header + "private,20000000,1\n40000000,20000000,1\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            check(stats.contains("Average FPS: 50.00") && !stats.contains("private")
                    && !stats.contains("PCSE00240"), "numeric local preview");
            try {
                PerformanceLog.previewStatistics(report, (header + "0,-1,1\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                throw new AssertionError("invalid frame accepted");
            } catch (java.io.IOException expected) {}
        } catch (java.io.IOException failure) { throw new AssertionError(failure); }

        String local = CompatibilityReportText.localSummary("PCSE00240", "Fixture", "01.00", "0.15.1", 56,
                "Test", "11", CompatibilityReportText.Result.PLAYABLE, null);
        check(local.endsWith("App build: 56\nRegion: North America"), "local build and region");
        String unknown = CompatibilityReportText.localSummary("../input", "Fixture", "", "", 0,
                "Test", "11", CompatibilityReportText.Result.BOOTS, null);
        check(unknown.endsWith("App build: Unknown\nRegion: Unknown region") && !unknown.contains("../input"),
                "no invalid identifier or fabricated build");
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
        check(java.util.Arrays.stream(lineSafe.split("\\R")).filter(s -> s.startsWith("Result:")).count() == 1, "one structured result line");
        check(java.util.Arrays.stream(lineSafe.split("\\R")).filter(s -> s.startsWith("Android:")).count() == 1, "one structured OS line");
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
        var positive = CommunityRating.parse("Vita Native compatibility - PCSE00240 - Example\nResult: Playable");
        check(positive != null && positive.title().equals("PCSE00240")
                && positive.rating() == CommunityRating.PLAYABLE, "known cached report");
        var perfect = CommunityRating.parse("PCSF00240\nResult: Perfect");
        check(perfect != null && perfect.rating() == CommunityRating.PERFECT
                && !perfect.title().equals(positive.title()), "explicit perfect and exact regional title");
        var broken = CommunityRating.parse("PCSE00240\nResult: Won't build or launch");
        check(broken != null && broken.rating() == CommunityRating.BROKEN, "existing failed report maps to broken");
        check(CommunityRating.parse("PCSE00240 PCSF00240\nResult: Perfect") == null, "ambiguous title rejected");
        check(CommunityRating.parse("PCSE00240\nResult: Playable\nResult: Perfect") == null, "ambiguous result rejected");
        check(CommunityRating.parse("PCSE00240\nResult: not a known result") == null, "unknown result is not a rating");
        check(CommunityRating.merge(CommunityRating.PLAYABLE, CommunityRating.BROKEN) == CommunityRating.MIXED,
                "conflicting reports are mixed, never falsely perfect");
        check(CommunityRating.merge(CommunityRating.UNTESTED, CommunityRating.BOOTS) == CommunityRating.BOOTS,
                "untested is not evidence against a reported result");
        System.out.println("Compatibility report preview and community metadata tests passed.");
    }

    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }
}
