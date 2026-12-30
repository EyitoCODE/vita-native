package dev.vitanative.library;

import java.util.Locale;

/** Monotonic timings for one worker. Values are local and intentionally exclude game or device identifiers. */
final class BuildTimings {
    enum Phase {
        PREFLIGHT, FIRMWARE, TOOLKIT, GAME_COPY, GAME_REUSE, GAME_UPDATE, EXECUTABLES,
        GUEST_GENERATION, COMPILER_SETUP, STOCK_COMPILE_LINK, PATCH_COMPILE_LINK, PACKAGE_IMAGES, VARIANTS,
        SHADERS, VERIFY_PUBLISH, CLEANUP, PREPARED_INPUT, PREPARED_COMPILE_LINK
    }

    private final long queueMs, startedAt;
    private final long[] elapsed = new long[Phase.values().length];
    private final boolean[] visited = new boolean[elapsed.length];
    private long enteredAt;
    private Phase active, lastWork;
    private boolean readyNoOp;
    private Boolean generationCache;
    private CompilerSample compiler;
    private CacheMisses cacheMisses;
    private CompilerMemory memory;

    private static final java.util.regex.Pattern COMPILER_MEMORY = java.util.regex.Pattern.compile(
            "VN_RSS_TIMING v1 frames=([0-9]{1,7}) complete_frames=([0-9]{1,7})"
            + " probe_ms=([0-9]{1,12}) peak_complete_rss_kib=([0-9]{1,12})");
    private record CompilerMemory(int frames, int complete, long probeMs, long peakKib) {}


    private static final java.util.regex.Pattern CACHE_MISSES = java.util.regex.Pattern.compile(
            "VN_OBJECT_CACHE v1 missing=([0-9]{1,7}) invalid=([0-9]{1,7}) unreadable=([0-9]{1,7})");
    private record CacheMisses(int missing, int invalid, int unreadable) {}


    private static final java.util.regex.Pattern COMPILER_REPORT = java.util.regex.Pattern.compile(
            "VN_COMPILE_TIMING v1 mode=(standard|thin) input_ms=[0-9]{1,12}"
            + " objects_ms=([0-9]{1,12}) link_setup_ms=[0-9]{1,12} link_ms=([0-9]{1,12})"
            + " sources=([0-9]{1,7}) cache=(off|unavailable|on) hits=([0-9]{1,7})"
            + " compiled=([0-9]{1,7}) peak_workers=([0-9]{1,5}) link_workers=[0-9]{1,5}");

    private record CompilerSample(String mode, long objectsMs, long linkMs, int sources,
                                  String cache, int hits, int compiled, int workers) {}

    void compilerReport(String line) {
        // Accept only the exact numeric event from the primary compiler invocation.
        // Do not copy any tool line verbatim into the shareable report.
        if (line.length() > 300) return;
        var match = COMPILER_REPORT.matcher(line);
        if (!match.matches()) return;
        int sources = Integer.parseInt(match.group(4)), hits = Integer.parseInt(match.group(6));
        int compiled = Integer.parseInt(match.group(7));
        String cache = match.group(5);
        if (hits + compiled != sources || (!"on".equals(cache) && hits != 0)) return;
        cacheMisses = null;
        memory = null;
        compiler = new CompilerSample(match.group(1), Long.parseLong(match.group(2)), Long.parseLong(match.group(3)),
                sources, cache, hits, compiled, Integer.parseInt(match.group(8)));
    }

    void objectCacheReport(String line) {
        if (compiler == null || !"on".equals(compiler.cache()) || line.length() > 96) return;
        var match = CACHE_MISSES.matcher(line);
        if (!match.matches()) return;
        int missing = Integer.parseInt(match.group(1)), invalid = Integer.parseInt(match.group(2));
        int unreadable = Integer.parseInt(match.group(3));
        if (missing + invalid + unreadable == compiler.compiled())
            cacheMisses = new CacheMisses(missing, invalid, unreadable);
    }

    void compilerMemoryReport(String line) {
        if (compiler == null || line.length() > 160) return;
        var match = COMPILER_MEMORY.matcher(line);
        if (!match.matches()) return;
        int frames = Integer.parseInt(match.group(1)), complete = Integer.parseInt(match.group(2));
        long probeMs = Long.parseLong(match.group(3)), peak = Long.parseLong(match.group(4));
        if (complete > frames || (complete == 0 && peak != 0) || (frames == 0 && probeMs != 0)) return;
        memory = new CompilerMemory(frames, complete, probeMs, peak);
    }

    String shareable(long now, BuildAttempt completed) {
        if (readyNoOp || completed.outcome() == BuildAttempt.Outcome.RUNNING) return "";
        mark(null, now);
        var report = new StringBuilder("Vita Native build timings (ms)\n")
                .append("Result: ").append(completed.outcome().name().toLowerCase(Locale.ROOT)).append('\n');
        if (completed.failed()) {
            report.append("Reason code: ").append(completed.cause().name().toLowerCase(Locale.ROOT)).append('\n');
            if (completed.exitCode() > 0 && completed.exitCode() <= 255)
                report.append("Tool exit code: ").append(completed.exitCode()).append('\n');
        }
        report.append("Queued: ").append(queueMs).append("\nBuild: ").append(now - startedAt)
                .append(" (includes pauses)\n");
        for (Phase phase : Phase.values()) if (visited[phase.ordinal()]) {
            report.append(key(phase).replace('_', ' ')).append(": ").append(elapsed[phase.ordinal()]).append('\n');
        }
        report.append("Generated-source cache: ").append(generationCache == null ? "not measured"
                : generationCache ? "hit" : "miss").append('\n');
        if (compiler == null) return report.append("Compiler breakdown: not measured\n")
                .append("Compiler memory: not measured (QA sampling only)").toString();
        String compileScope = visited[Phase.PREPARED_COMPILE_LINK.ordinal()] ? "prepared" : "stock";
        report.append("Primary compiler breakdown (within ").append(compileScope).append(" compile/link):\n")
                .append("Object phase: ").append(compiler.objectsMs()).append("\nLinker: ").append(compiler.linkMs())
                .append("\nMode: ").append(compiler.mode()).append("\nObject cache: ").append(compiler.cache())
                .append("\nReused objects: ").append(compiler.hits()).append('/').append(compiler.sources())
                .append("\nObjects compiled: ").append(compiler.compiled())
                .append("\nPeak compiler workers: ").append(compiler.workers());
        if ("on".equals(compiler.cache())) {
            report.append("\nObject misses: ");
            if (cacheMisses == null) report.append("reasons not measured");
            else report.append(cacheMisses.missing()).append(" no matching entry, ")
                    .append(cacheMisses.invalid()).append(" failed validation, ")
                    .append(cacheMisses.unreadable()).append(" unreadable");
        }
        report.append("\nCompiler memory: ");
        if (memory == null) report.append("not measured (QA sampling only)");
        else {
            if (memory.peakKib() == 0) report.append("no usable RSS peak");
            else report.append("peak sampled compiler-tree RSS ").append(memory.peakKib()).append(" KiB");
            report.append("; ").append(memory.complete()).append('/').append(memory.frames())
                    .append(" complete samples; sampling work ").append(memory.probeMs()).append(" ms");
        }
        return report.toString();
    }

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
