package dev.vitanative.library;

import android.content.Context;
import android.os.Process;
import android.util.AtomicFile;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/** Strict diagnostic allowlist: no exception messages, raw log lines, paths,
 * account identifiers, tokens, thread names or arbitrary stack text are exported. */
public final class CrashEvidence {
    private static final int LOG_TAIL = 64 * 1024;
    private static final long MATCH_WINDOW = 60_000L;
    private static boolean installed;
    private CrashEvidence() {}

    public static synchronized void install(Context context) {
        if (installed) return;
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (previous == null) return; // Never replace Android's termination path.
        Context app = context.getApplicationContext();
        try {
            Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
                try { recordJava(app, error); }
                catch (Throwable ignored) { /* crash capture must not prevent the system handler */ }
                finally { previous.uncaughtException(thread, error); }
            });
            installed = true;
        } catch (SecurityException unavailable) { /* Keep Android exit history as fallback. */ }
    }

    static String exceptionKind(Throwable error) {
        if (error instanceof OutOfMemoryError) return "out-of-memory";
        if (error instanceof StackOverflowError) return "stack-overflow";
        if (error instanceof LinkageError) return "native-linkage";
        if (error instanceof SecurityException) return "security";
        if (error instanceof NullPointerException) return "null-reference";
        if (error instanceof IllegalArgumentException) return "invalid-argument";
        if (error instanceof IllegalStateException) return "invalid-state";
        if (error instanceof java.io.IOException) return "io";
        return error instanceof Error ? "other-error" : "other-exception";
    }

    private static AtomicFile javaSlot(Context context, int pid) {
        // Bounded retention; collisions omit details instead of attaching a different process.
        return new AtomicFile(new File(context.getCacheDir(), "redacted-java-exit-" + (pid % 64) + ".txt"));
    }

    private static void recordJava(Context context, Throwable error) throws java.io.IOException {
        int pid = Process.myPid();
        AtomicFile slot = javaSlot(context, pid);
        String record = pid + "|" + System.currentTimeMillis() + "|" + exceptionKind(error);
        var out = slot.startWrite();
        try {
            out.write(record.getBytes(StandardCharsets.US_ASCII));
            slot.finishWrite(out);
        } catch (java.io.IOException | RuntimeException failure) {
            slot.failWrite(out);
            throw failure;
        }
    }

    static String javaDetails(Context context, int pid, long exitTime) {
        if (pid <= 0) return "";
        try (var in = javaSlot(context, pid).openRead()) {
            byte[] bytes = StreamReads.read(in, 128);
            if (bytes.length >= 128) return "";
            String value = new String(bytes, StandardCharsets.US_ASCII);
            if (!value.matches("[1-9][0-9]{0,9}[|][0-9]{1,19}[|](out-of-memory|stack-overflow|native-linkage|security|null-reference|invalid-argument|invalid-state|io|other-error|other-exception)")) return "";
            String[] fields = value.split("[|]");
            long time = Long.parseLong(fields[1]);
            if (!fields[0].equals(Integer.toString(pid)) || time > exitTime || exitTime - time > MATCH_WINDOW)
                return "";
            return "\nJava failure category: " + fields[2];
        } catch (Exception unavailable) { return ""; }
    }

    public static boolean hasLogs(File folder) {
        Path root = folder.toPath();
        return Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                && (Files.isRegularFile(root.resolve("session.log"), LinkOption.NOFOLLOW_LINKS)
                || Files.isRegularFile(root.resolve("session.prev.log"), LinkOption.NOFOLLOW_LINKS));
    }

    /** Only counters for a fixed vocabulary are reconstructed from the bounded
     * tail. Even a malicious line containing credentials can never be exported. */
    public static String logSummary(File folder, long noLaterThan) {
        Path root = folder.toPath();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return "";
        StringBuilder report = new StringBuilder();
        for (String name : new String[]{"session.log", "session.prev.log"}) {
            Path path = root.resolve(name);
            try {
                var attrs = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                long modified = attrs.lastModifiedTime().toMillis();
                if (!attrs.isRegularFile() || (noLaterThan > 0 &&
                        (modified > noLaterThan || noLaterThan - modified > 24 * 60 * 60 * 1000L))) continue;
                try (var channel = Files.newByteChannel(path, java.util.Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                    long length = channel.size();
                    channel.position(Math.max(length - LOG_TAIL, 0));
                    ByteBuffer buffer = ByteBuffer.allocate((int)Math.min(length, LOG_TAIL));
                    while (buffer.hasRemaining() && channel.read(buffer) > 0) { }
                    if (noLaterThan > 0 && (channel.size() != length
                            || Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis() != modified)) continue;
                    String tail = new String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8);
                    if (length > LOG_TAIL) {
                        int newline = tail.indexOf('\n');
                        tail = newline == -1 ? "" : tail.substring(newline + 1);
                    }
                    report.append("\n").append(name.equals("session.log") ? "Recent runtime log" : "Previous runtime log")
                            .append(" (bounded tail; process correlation not guaranteed):\n")
                            .append(classify(tail));
                }
            } catch (java.io.IOException | RuntimeException unavailable) { /* omit unverified logs */ }
        }
        return report.toString();
    }

    // Build100 writes a fixed numeric record to its private, bounded session
    // log. Never export the line itself, even when it appears well formed.
    private static final java.util.regex.Pattern FRACTIONAL_INIT =
            java.util.regex.Pattern.compile("gpu: experimental fractional COLOR-only request ([0-9]{1,4})x([0-9]{1,4}) \\(guest-visible DS and collapsed axes remain native\\)");
    private static final String FRACTIONAL_REJECT =
            "gpu: experimental fractional request unsupported; legacy integer rendering retained";
    private static final java.util.regex.Pattern FRACTIONAL_COUNTS =
            java.util.regex.Pattern.compile("gpu-fractional-v1 actual=([0-9]{1,5})x([0-9]{1,5})"
                    + " color_scenes=([0-9]{1,12}) native_scenes=([0-9]{1,12}) allocation_fallbacks=([0-9]{1,12})"
                    + " f16_admitted=([0-9]{1,12}) f16_native=([0-9]{1,12}) f16_direct_hits=([0-9]{1,12})"
                    + " f16_view_fallbacks=([0-9]{1,12}) migrated_first=([0-9]{1,12}) migrated_mid=([0-9]{1,12})"
                    + " rational_draws=([0-9]{1,12})");
    private static final java.util.Set<String> FRACTIONAL_FALLBACK_REASONS = java.util.Set.of(
            "fractional visibility requires native raster",
            "private fractional depth write or visibility requires native",
            "point sprites", "raw-word colour with blending", "raw-word target storage", "float target storage",
            "cube map texture", "framebuffer colour (FRAGCOLOR)", "program not translated", "no pipeline",
            "fragment LDST storage-only variant (RECOMP_GPU_FRAG_LDST_MEM=1 opts in)",
            "fragment LDST outside a GPU colour target", "no vertex ring", "draw larger than the vertex ring",
            "no index ring", "no LDST window ring", "fractional sampled axes unsupported",
            "fractional scene axes unsupported");

    private static boolean fractionalError(String line) {
        if (line.equals("gpu: experimental fractional exact guest sync failed; stopping guest")
                || line.equals("gpu: fractional native visibility pipeline unavailable")) return true;
        for (String prefix : new String[]{"gpu: fractional native migration failed (",
                "gpu: fractional native retry still unsupported ("}) {
            if (line.startsWith(prefix) && line.endsWith(")")
                    && FRACTIONAL_FALLBACK_REASONS.contains(line.substring(prefix.length(), line.length()-1)))
                return true;
        }
        return false;
    }

    private static final class FractionalSummary {
        private int width, height, init, errors;
        private long[] counters;
        void accept(String raw) {
            // Fixed ASCII vocabulary; ignore arbitrary extensions, non-ASCII,
            // malformed/truncated lines and values outside the renderer bounds.
            if (raw.length() > 512 || !raw.startsWith("gpu")) return;
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length()-1) : raw;
            var start = FRACTIONAL_INIT.matcher(line);
            if (start.matches()) {
                int w = Integer.parseInt(start.group(1)), h = Integer.parseInt(start.group(2));
                if (w >= 960 && w <= 5760 && h >= 544 && h <= 3264) {
                    init = 1; width = w; height = h;
                }
                return;
            }
            if (line.equals(FRACTIONAL_REJECT)) { init = 2; return; }
            var sample = FRACTIONAL_COUNTS.matcher(line);
            if (sample.matches()) {
                int w = Integer.parseInt(sample.group(1)), h = Integer.parseInt(sample.group(2));
                if (w < 1 || w > 16384 || h < 1 || h > 16384) return;
                long[] values = new long[12];
                values[0] = w; values[1] = h;
                for (int i=2; i<values.length; i++) values[i] = Long.parseLong(sample.group(i+1));
                counters = values;
                return;
            }
            if (fractionalError(line) && errors < LOG_TAIL) errors++;
        }
        void appendTo(StringBuilder safe) {
            if (init == 0 && counters == null && errors == 0) return;
            safe.append("\nFractional trial (recognized records in bounded tail):");
            if (init == 1) safe.append("\nInitialization: accepted, requested ").append(width).append(" x ").append(height);
            else if (init == 2) safe.append("\nInitialization: rejected; legacy integer rendering retained");
            else safe.append("\nInitialization: not in retained tail");
            if (counters != null) {
                safe.append("\nLatest reported internal display: ").append(counters[0]).append(" x ").append(counters[1]);
                String[] labels = {"Admitted color scenes", "Native scenes", "Allocation fallbacks",
                        "F16 admitted", "F16 native", "F16 direct hits", "F16 view fallbacks",
                        "First-draw migrations", "Mid-scene migrations", "Recorded fractional draws"};
                for (int i=0; i<labels.length; i++) safe.append("\n").append(labels[i]).append(": ").append(counters[i+2]);
            }
            safe.append("\nFractional error records (not crash count): ").append(errors);
        }
    }

    // Stage A reason samples have their own larger bound; the original v1
    // parser and its 512-character cap remain unchanged. Native emits one
    // canonical ASCII decimal field per fixed key, in this exact order.
    private static final class FractionalReasonsSummary {
        private static final String PREFIX = "gpu-fractional-reasons-v1 ";
        private static final String[] KEYS = {"frame", "scenes", "color", "private", "guest",
                "no_color", "watch", "fsr_debug", "guest_disabled", "guest_unsupported",
                "private_disabled", "private_unsupported", "ssao", "msaa", "layout", "format",
                "bounds", "alias", "alloc", "preload", "other", "migrate_private_write",
                "migrate_visibility", "migrate_axes", "migrate_program", "migrate_pipeline",
                "migrate_storage", "migrate_ldst", "migrate_other", "migrate_ok", "migrate_fail",
                "retry_fail", "fatal"};
        private static final String[] LABELS = {"Reason sample frame", "Reason-counted scenes",
                "Admitted color-only scenes", "Admitted private-depth scenes", "Admitted guest-depth scenes",
                "Native: no color target", "Native: watched target", "Native: FSR/debug",
                "Native: guest-depth disabled", "Native: guest-depth unsupported", "Native: private-depth disabled",
                "Native: private-depth unsupported", "Native: SSAO", "Native: multisample/scale mode",
                "Native: layout", "Native: format", "Native: bounds", "Native: alias", "Native: allocation",
                "Native: preload", "Native: other", "Migration reason: private-depth write",
                "Migration reason: visibility", "Migration reason: axes", "Migration reason: program",
                "Migration reason: pipeline", "Migration reason: storage", "Migration reason: LDST",
                "Migration reason: other", "Completed migrations", "Failed migrations", "Failed native retries",
                "Fatal synchronization records"};
        private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("0|[1-9][0-9]{0,11}");
        private long[] latest;

        boolean accept(String raw) {
            if (raw.length() > 1536 || !raw.startsWith(PREFIX)) return false;
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length()-1) : raw;
            String[] fields = line.substring(PREFIX.length()).split(" ", -1);
            if (fields.length != KEYS.length) return false;
            long[] values = new long[KEYS.length];
            for (int i=0; i<fields.length; i++) {
                String key = KEYS[i] + "=";
                if (!fields[i].startsWith(key)) return false;
                String decimal = fields[i].substring(key.length());
                if (!NUMBER.matcher(decimal).matches()) return false;
                values[i] = Long.parseLong(decimal);
            }
            // Each scene belongs to exactly one final admission bucket.
            // The twelve-digit cap keeps all sums safely within signed long.
            long scenes=0, migrations=0;
            for (int i=2; i<21; i++) scenes+=values[i];
            for (int i=21; i<29; i++) migrations+=values[i];
            if (scenes!=values[1]) return false;
            long ok=values[29], failed=values[30], retry=values[31], fatal=values[32];
            long incomplete=migrations-ok-failed;
            // An inner flush/transfer may terminate during a migration, before
            // its outcome counter is incremented. Retain that terminal sample;
            // every missing outcome, failure or failed retry requires a fatal.
            if (incomplete<0 || retry>ok || incomplete+failed+retry>fatal) return false;
            latest=values;
            return true;
        }

        void appendTo(StringBuilder safe) {
            if (latest==null) return;
            safe.append("\nFractional admission and migration reasons (latest validated cumulative sample):");
            for (int i=0; i<LABELS.length; i++) safe.append("\n").append(LABELS[i]).append(": ").append(latest[i]);
        }
    }

    static String classify(String tail) {
        String[] labels = {"fatal/abort", "error/failure", "warning", "missing call",
                "unsupported instruction", "Vulkan/device loss", "shader/pipeline", "audio", "memory"};
        int[] counts = new int[labels.length];
        FractionalSummary fractional = new FractionalSummary();
        FractionalReasonsSummary reasons = new FractionalReasonsSummary();
        for (String raw : tail.split("\n")) {
            // Valid numeric samples are telemetry, not generic error keywords.
            if (reasons.accept(raw)) continue;
            fractional.accept(raw);
            String line = raw.toLowerCase(Locale.ROOT);
            if (line.contains("fatal") || line.contains("abort")) counts[0]++;
            if (line.contains("error") || line.contains("fail")) counts[1]++;
            if (line.contains("warn")) counts[2]++;
            if (line.contains("missing-call") || line.contains("missing call") || line.contains("unimplemented")) counts[3]++;
            if (line.contains("unsupported-instruction") || line.contains("unsupported instruction")) counts[4]++;
            if (line.contains("vulkan") || line.contains("vk_error") || line.contains("device lost")) counts[5]++;
            if (line.contains("shader") || line.contains("pipeline")) counts[6]++;
            if (line.contains("audio")) counts[7]++;
            if (line.contains("memory") || line.contains("alloc")) counts[8]++;
        }
        StringBuilder safe = new StringBuilder("Redacted event counts (keyword matches, not diagnoses):");
        for (int i=0; i<labels.length; i++) if (counts[i] != 0) safe.append("\n").append(labels[i]).append(": ").append(counts[i]);
        if (java.util.Arrays.stream(counts).sum() == 0) safe.append(" no recognized events");
        fractional.appendTo(safe);
        reasons.appendTo(safe);
        return safe.toString();
    }

    /** A verified first-stop marker contributes only its fixed reason, never
     * its launch token, PID, time, addresses, or instruction details. */
    static String correlatedStopKind(String validated, String title, int pid, long exitTime) {
        if(validated==null||title==null||!title.matches("PCS[A-I][0-9]{5}")||pid<=0||exitTime<=0)return "";
        if(!validated.matches(title+" pid="+pid+" time=[1-9][0-9]{0,11} (missing-call|unsupported-instruction) pc=0x[0-9a-f]{8} thumb_bit=[01] lr=0x[0-9a-f]{8}"))return "";
        String[] fields=validated.split(" ");
        try {
            long time=Math.multiplyExact(Long.parseLong(fields[2].substring(5)),1000L);
            return time<=exitTime&&exitTime-time<=MATCH_WINDOW?fields[3]:"";
        } catch(RuntimeException invalid) {return "";}
    }

    /** Local compatibility preview only: exact app/title marker already
     * checked by caller. Accept only fixed categories/codes; do not include
     * timestamps, PID, recovery tokens, raw OS descriptions or guest addresses. */
    static String compatibilityExit(String state,String reason,int status,long pssKib,String javaDetail,String stopKind) {
        if(state==null||state.length()>128||!state.matches("PCS[A-I][0-9]{5}[|][0-9]{1,19}[|][0-9]{1,2}[|][0-9]{1,2}[|](loading|loaded)([|][a-f0-9]{32}[|][a-f0-9]{32})?([|](?:[0-9a-z]{2}|--){8})?"))return "No matching evidence";
        if(reason==null||!java.util.Set.of("Java crash","Native crash","App stopped responding","Low memory","Initialization failed").contains(reason))return "No matching evidence";
        String[] p=state.split("[|]");
        StringBuilder text=new StringBuilder(reason).append("\nRuntime libraries at exit: ").append(p[4].equals("loaded")?"loaded":"loading");
        if(reason.equals("Native crash")&&status>=1&&status<=64)text.append("\nOS native exit status: ").append(status);
        if(pssKib>0&&pssKib<=64L*1024*1024)text.append("\nLast reported process PSS: ").append((pssKib+512)/1024).append(" MiB");
        text.append("\nRequested render scale option: ").append(Integer.parseInt(p[2]));
        text.append("\nRequested post AA option: ").append(Integer.parseInt(p[3]));
        if(p.length==6||p.length==8){
            String packed=p[p.length-1];
            String[] names={"scale filter","graphics accuracy","texture budget","dynamic resolution","frame cap FPS","shader warmup","pipeline policy","custom driver requested"};
            for(int i=0;i<names.length;i++){
                String v=packed.substring(2*i,2*i+2);
                if(!v.equals("--"))text.append("\nRequested ").append(names[i]).append(": ").append(Integer.parseInt(v,36));
            }
        }
        if(reason.equals("Java crash")&&javaDetail!=null&&javaDetail.matches("\\nJava failure category: (out-of-memory|stack-overflow|native-linkage|security|null-reference|invalid-argument|invalid-state|io|other-error|other-exception)"))text.append(javaDetail);
        if("missing-call".equals(stopKind)||"unsupported-instruction".equals(stopKind))text.append("\nMatching runtime stop category (latest launch marker): ").append(stopKind);
        return text.toString();
    }

    static String compact(int value) {
        return value >= 0 && value < 1296 ? (value < 36 ? "0" : "") + Integer.toString(value, 36) : "--";
    }
}
