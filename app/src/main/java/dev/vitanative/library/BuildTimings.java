package dev.vitanative.library;

import java.util.Locale;

/** Monotonic timings for one worker. Values are local and intentionally exclude game or device identifiers. */
final class BuildTimings {
    enum Phase {
        PREFLIGHT, FIRMWARE, TOOLKIT, GAME_COPY, GAME_REUSE, GAME_UPDATE, EXECUTABLES,
        GUEST_GENERATION, COMPILER_SETUP, STOCK_COMPILE_LINK, PATCH_COMPILE_LINK, PACKAGE_IMAGES, VARIANTS,
        SHADERS, VERIFY_PUBLISH, CLEANUP
    }

    private final long queueMs, startedAt;
    private final long[] elapsed = new long[Phase.values().length];
    private final boolean[] visited = new boolean[elapsed.length];
    private long enteredAt;
    private Phase active, lastWork;
    private boolean readyNoOp;
    private Boolean generationCache;

    BuildTimings(long queuedAt, long startedAt) {
        this.startedAt = startedAt;
        queueMs = startedAt - queuedAt;
    }

    void mark(Phase next, long now) {
        if (active == next) return;
        if (active != null) elapsed[active.ordinal()] += now - enteredAt;
        active = next;
        enteredAt = now;
        if (active != null) {
            visited[active.ordinal()] = true;
            if (active != Phase.CLEANUP) lastWork = active;
        }
    }

    void skipReady() { readyNoOp = true; }

    boolean readyNoOp() { return readyNoOp; }

    void generationCache(boolean hit) { generationCache = hit; }

    String summary(long now, String outcome) {
        mark(null, now);
        long total = now - startedAt;
        long measured = 0;
        var text = new StringBuilder("v1 outcome=").append(outcome)
                .append(" queue_ms=").append(queueMs)
                .append(" build_ms=").append(total);
        for (Phase phase : Phase.values()) {
            int i = phase.ordinal();
            if (!visited[i]) continue;
            measured += elapsed[i];
            text.append(' ').append(key(phase)).append("_ms=").append(elapsed[i]);
        }
        if (generationCache != null) text.append(" guest_generation_cache=").append(generationCache ? 1 : 0);
        return text.append(" other_ms=").append(total - measured)
                .append(" last_work=").append(lastWork == null ? "none" : key(lastWork)).toString();
    }

    private static String key(Phase phase) {
        return phase.name().toLowerCase(Locale.ROOT);
    }
}
