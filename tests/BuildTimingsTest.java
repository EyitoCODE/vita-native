package dev.vitanative.library;

public final class BuildTimingsTest {
    private static void expects(String line, String token) {
        if (!line.contains(token)) throw new AssertionError("Missing " + token + " from " + line);
    }

    public static void main(String[] args) {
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
    }
}
