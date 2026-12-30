package dev.vitanative.library;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** Bounded, versioned queue history. Only structured values, never diagnostic logs or paths. */
final class BuildQueueHistory {
    private static final String VERSION = "1";
    private static final int MAX_ENCODED = 32 * 1024;
    private static final int MAX_NAME = 160;
    private static final java.util.regex.Pattern TITLE = java.util.regex.Pattern.compile("[A-Z]{4}[0-9]{5}");
    private static final java.util.regex.Pattern CONTROL = java.util.regex.Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private final BuildQueueRecent<Entry> recent = new BuildQueueRecent<>();

    enum Status { SUCCESS, FAILED, CANCELLED, INTERRUPTED, REMOVED }

    record Entry(String id, String name, BuildResultPolicy.Kind kind, Status status,
                 BuildFeedback.Cause cause, int step, int exit, boolean reused, String attemptToken) {
        Entry(String id, String name, BuildResultPolicy.Kind kind, Status status,
              BuildFeedback.Cause cause, int step, int exit, boolean reused) {
            this(id, name, kind, status, cause, step, exit, reused, null);
        }

        Entry {
            if (!TITLE.matcher(id).matches() || kind == null || status == null || cause == null
                    || step < 0 || step > 8 || exit < 0 || exit > 255)
                throw new IllegalArgumentException("Invalid result");
            if (attemptToken != null && (!BuildAttempt.validToken(attemptToken) || !finished(status)))
                throw new IllegalArgumentException("Invalid result correlation");
            String label = name == null ? "" : CONTROL.matcher(name.substring(0, Math.min(MAX_NAME, name.length())))
                    .replaceAll(" ").strip();
            name = label.isEmpty() ? id : label;
        }

        static Entry finished(String id, String name, BuildResultPolicy.Kind kind,
                              BuildAttempt completed, boolean reused) {
            var status = Status.valueOf(completed.outcome().name());
            String token = kind != BuildResultPolicy.Kind.ENGINE && finished(status)
                    && BuildAttempt.validToken(completed.token()) ? completed.token() : null;
            return new Entry(id, name, kind, status, completed.cause(),
                    Math.max(0, Math.min(8, completed.step())), Math.max(0, Math.min(255, completed.exitCode())), reused, token);
        }

        private static boolean finished(Status status) {
            return status == Status.SUCCESS || status == Status.CANCELLED || status == Status.FAILED;
        }

        /** Share only fixed diagnostics, a public title ID, and a validated app version. */
        String failureReport(String appVersion) {
            if (status != Status.FAILED) return "";
            String version = appVersion != null && appVersion.matches("[0-9]{1,8}(?:\\.[0-9]{1,8}){1,3}(?:[-+][A-Za-z0-9][A-Za-z0-9.+-]{0,31})?")
                    ? appVersion : "Unknown";
            return "Vita Native build failure"
                    + "\nApp version: " + version
                    + "\nJob: " + kindLabel(kind)
                    + "\nTitle ID: " + id
                    + "\n" + BuildFeedback.terminalFailure(kind, cause, step, exit, null);
        }

        boolean correlated(String token) {
            return status == Status.FAILED && BuildAttempt.validToken(attemptToken) && attemptToken.equals(token);
        }

        String diagnosticLog(String timing) {
            if (status != Status.FAILED) return "";
            return kindLabel(kind) + " · stage " + step + " · " + cause.name()
                    + (exit == 0 ? "" : " · exit " + exit)
                    + (timing.isEmpty() ? "\nNo phase timings available." : "\n" + timing);
        }

        String detail() {
            return switch (status) {
                case REMOVED -> "Removed from queue.";
                case CANCELLED -> "Build cancelled.";
                case INTERRUPTED -> "Build interrupted.";
                case FAILED -> BuildFeedback.terminalFailure(kind, cause, step, exit, null);
                case SUCCESS -> switch (kind) {
                    case GAME, UPDATE -> "Build complete.";
                    case PREPARED -> "Prepared ELF build complete.";
                    case PATCH -> reused ? "Exact patch build already verified; reused without compiling."
                            : "Separate patch build completed. Stock Play is unchanged.";
                    case ENGINE -> reused ? "Final Fantasy engine already prepared."
                            : "Final Fantasy engine ready. The existing game build and saves are unchanged.";
                };
            };
        }
    }

    static String kindLabel(BuildResultPolicy.Kind kind) {
        return switch (kind) {
            case GAME -> "Game build";
            case PREPARED -> "Prepared ELF";
            case UPDATE -> "Game update";
            case PATCH -> "Patch build";
            case ENGINE -> "Final Fantasy engine";
        };
    }

    void record(Entry e) { recent.record(e.id(), e.kind().name(), e); }
    List<Entry> newestFirst() { return recent.newestFirst(); }

    String encode() {
        var rows = newestFirst();
        var out = new StringBuilder(VERSION);
        for (int i = rows.size() - 1; i >= 0; i--) {
            var e = rows.get(i);
            out.append('\n').append(e.id()).append('|').append(e.kind()).append('|').append(e.status())
                    .append('|').append(e.cause()).append('|').append(e.step()).append('|').append(e.exit())
                    .append('|').append(e.reused() ? '1' : '0').append('|')
                    .append(Base64.getEncoder().encodeToString(e.name().getBytes(StandardCharsets.UTF_8)));
            if (e.attemptToken() != null) out.append('|').append(e.attemptToken());
        }
        return out.toString();
    }

    static BuildQueueHistory decode(String data) {
        var history = new BuildQueueHistory();
        if (data == null || data.length() > MAX_ENCODED || !data.startsWith(VERSION + "\n")) return history;
        for (var line : data.substring(2).split("\n")) {
            if (line.length() > 1024) continue;
            var f = line.split("\\|", -1);
            if ((f.length != 8 && f.length != 9) || !(f[6].equals("0") || f[6].equals("1"))) continue;
            try {
                history.record(new Entry(f[0], new String(Base64.getDecoder().decode(f[7]), StandardCharsets.UTF_8),
                        BuildResultPolicy.Kind.valueOf(f[1]), Status.valueOf(f[2]),
                        BuildFeedback.Cause.valueOf(f[3]), Integer.parseInt(f[4]), Integer.parseInt(f[5]),
                        f[6].equals("1"), f.length == 9 ? f[8] : null));
            } catch (IllegalArgumentException malformed) {
                // A damaged result must not suppress the other rows or break queue display.
            }
        }
        return history;
    }
}
