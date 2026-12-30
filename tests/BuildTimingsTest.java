package dev.vitanative.library;

public final class BuildTimingsTest {
    private static void expects(String line, String token) {
        if (!line.contains(token)) throw new AssertionError("Missing " + token + " from " + line);
    }

    public static void main(String[] args) {
        int progress = 0;
        for (int stage = 1; stage <= 8; stage++) {
            for (int fraction : new int[]{-1, 0, 500, 1000, 1400}) {
                int next = BuildProgressEstimate.advance(progress, stage, fraction);
                if (next < progress || next >= 1000) throw new AssertionError("progress before publication");
                progress = next;
            }
        }
        if (progress != 999 || BuildProgressEstimate.advance(910, 2, 1000) != 910) throw new AssertionError();
        expects(BuildProgressEstimate.summary(500, 120_000, false, 2), "50% · 1 of 3 · about 2 min left");
        expects(BuildProgressEstimate.summary(500, 120_000, true, 0), "ETA paused");
        expects(BuildProgressEstimate.summary(0, 900_000, false, 0), "estimating");
        if (BuildProgressEstimate.matches(null, null) || BuildProgressEstimate.matches("next", "old")
                || !BuildProgressEstimate.matches("now", "now")) throw new AssertionError("stale build control");

        var timings = new BuildTimings(10, 30);
        timings.mark(BuildTimings.Phase.PREFLIGHT, 32);
        timings.mark(BuildTimings.Phase.FIRMWARE, 40);
        timings.mark(BuildTimings.Phase.TOOLKIT, 47);
        timings.mark(BuildTimings.Phase.GAME_REUSE, 52);
        timings.mark(BuildTimings.Phase.CLEANUP, 53);
        timings.mark(BuildTimings.Phase.CLEANUP, 54);
        String sample = timings.summary(58, "success");
        for (String token : new String[]{"outcome=success", "queue_ms=20", "build_ms=28",
                "preflight_ms=8", "firmware_ms=7", "toolkit_ms=5", "game_reuse_ms=1",
                "cleanup_ms=5", "other_ms=2"}) expects(sample, token);
        if (sample.contains("game_copy_ms")) throw new AssertionError(sample);
        if (sample.contains("guest_generation_cache")) throw new AssertionError(sample);
        var hit = new BuildTimings(0, 0);
        hit.generationCache(true);
        expects(hit.summary(1, "success"), "guest_generation_cache=1");
        var miss = new BuildTimings(0, 0);
        miss.generationCache(false);
        expects(miss.summary(1, "success"), "guest_generation_cache=0");
        var noOp = new BuildTimings(0, 0);
        noOp.skipReady();
        if (!noOp.readyNoOp()) throw new AssertionError("Ready no-op is not a build");
        reports();
    }

    private static void reports() {
        var completed = new BuildAttempt("private-build-token", 173, 317471, 7,
                BuildAttempt.Outcome.FAILED, BuildFeedback.Cause.TOOL_EXIT, 42);
        var timings = new BuildTimings(10, 30);
        timings.mark(BuildTimings.Phase.GUEST_GENERATION, 32);
        timings.generationCache(false);
        timings.mark(BuildTimings.Phase.STOCK_COMPILE_LINK, 40);
        String valid = "VN_COMPILE_TIMING v1 mode=thin input_ms=1 objects_ms=17 link_setup_ms=2 link_ms=3"
                + " sources=30 cache=on hits=20 compiled=10 peak_workers=4 link_workers=2";
        // Raw log lines, free-form fields, invalid counters and unexpected versions are ignored.
        for (String rejected : new String[]{
                "/storage/emulated/0/secret-game/source.c",
                valid + " log=/data/user/0/private",
                valid.replace("mode=thin", "mode=custom"),
                valid.replace("hits=20", "hits=21"),
                valid.replace("cache=on", "cache=off"),
                valid.replace("objects_ms=17", "objects_ms=9999999999999"),
                valid.replace("v1 ", "v2 "),
        }) {
            timings.compilerReport(rejected);
            expects(timings.shareable(60, completed), "Compiler breakdown: not measured");
        }
        timings.compilerReport(valid);
        expects(timings.shareable(60, completed), "Object misses: reasons not measured");
        String misses = "VN_OBJECT_CACHE v1 missing=7 invalid=2 unreadable=1";
        for (String rejected : new String[]{misses + " paths=/private/work",
                misses.replace("missing=7", "missing=6"), misses.replace("v1", "v2")}) {
            timings.objectCacheReport(rejected);
            expects(timings.shareable(60, completed), "Object misses: reasons not measured");
        }
        timings.objectCacheReport(misses);
        String report = timings.shareable(60, completed);
        expects(report, "Object misses: 7 no matching entry, 2 failed validation, 1 unreadable");
        for (String label : new String[]{"Result: failed", "Reason code: tool_exit", "Tool exit code: 42",
                "Queued: 20", "Build: 30 (includes pauses)", "guest generation: 8", "stock compile link: 20",
                "Generated-source cache: miss", "Object phase: 17", "Linker: 3", "Reused objects: 20/30",
                "Objects compiled: 10", "Peak compiler workers: 4"}) expects(report, label);
        for (String privateText : new String[]{"private-build-token", "317471", "/storage/", "/data/", "secret-game"})
            if (report.contains(privateText)) throw new AssertionError(report);
        expects(report, "Compiler memory: not measured (QA sampling only)");
        String rss = "VN_RSS_TIMING v1 frames=4 complete_frames=3 probe_ms=8 peak_complete_rss_kib=3300";
        for (String rejected : new String[]{rss + " device=private", rss.replace("frames=3", "frames=5"),
                rss.replace("complete_frames=3", "complete_frames=0"), rss.replace("v1", "v2")}) {
            timings.compilerMemoryReport(rejected);
            expects(timings.shareable(60, completed), "Compiler memory: not measured (QA sampling only)");
        }
        timings.compilerMemoryReport(rss);
        expects(timings.shareable(60, completed),
                "peak sampled compiler-tree RSS 3300 KiB; 3/4 complete samples; sampling work 8 ms");
        timings.compilerMemoryReport("VN_RSS_TIMING v1 frames=2 complete_frames=0 probe_ms=3 peak_complete_rss_kib=0");
        expects(timings.shareable(60, completed), "no usable RSS peak; 0/2 complete samples");
        timings.compilerReport(valid);
        expects(timings.shareable(60, completed), "Compiler memory: not measured (QA sampling only)");
        var cold = new BuildTimings(0, 0);
        cold.compilerReport(valid.replace("cache=on hits=20 compiled=10", "cache=unavailable hits=0 compiled=30"));
        expects(cold.shareable(40, completed), "Object cache: unavailable");
        cold.skipReady();
        if (!cold.shareable(40, completed).isEmpty()) throw new AssertionError("No report for reused build");
    }
}
