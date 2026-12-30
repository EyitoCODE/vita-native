package dev.vitanative.library;

/** Private diagnostic state. Never serialized into a shared error summary. */
record BuildAttempt(String token, int pid, long started, int step, Outcome outcome,
                    BuildFeedback.Cause cause, int exitCode) {
    enum Outcome { RUNNING, SUCCESS, CANCELLED, FAILED, INTERRUPTED }

    static boolean validToken(String token) {
        return token != null && token.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    }

    BuildAttempt stage(int next) {
        return new BuildAttempt(token, pid, started, next, outcome, cause, exitCode);
    }

    BuildAttempt finish(Outcome result, BuildFeedback.Cause why, int exit) {
        return new BuildAttempt(token, pid, started, step, result, why, exit);
    }

    boolean failed() { return outcome == Outcome.FAILED || outcome == Outcome.INTERRUPTED; }

    BuildAttempt recordedCompletion(String title, java.util.List<BuildQueueHistory.Entry> results) {
        if (!validToken(token)) return null;
        for (var result : results) {
            if (title.equals(result.id()) && token.equals(result.attemptToken())) {
                return stage(result.step()).finish(Outcome.valueOf(result.status().name()), result.cause(), result.exit());
            }
        }
        return null;
    }

    boolean matchesExit(int exitPid, long timestamp, long now, byte[] marker) {
        return outcome == Outcome.RUNNING && pid == exitPid && timestamp >= started && timestamp <= now
                && java.util.Arrays.equals(marker, token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    String encode() {
        return "1:" + token + ":" + pid + ":" + started + ":" + step + ":" + outcome.name() + ":"
                + cause.name() + ":" + exitCode;
    }

    static BuildAttempt decode(String value) {
        if (value == null || value.length() > 180) return null;
        String[] f = value.split(":", -1);
        if (f.length != 8 || !"1".equals(f[0]) || !f[1].matches("[a-f0-9-]{36}")) return null;
        try {
            int pid = Integer.parseInt(f[2]), step = Integer.parseInt(f[4]), exit = Integer.parseInt(f[7]);
            long started = Long.parseLong(f[3]);
            if (pid < 1 || started < 1 || step < 0 || step > 8 || exit < 0 || exit > 255) return null;
            return new BuildAttempt(f[1], pid, started, step, Outcome.valueOf(f[5]),
                    BuildFeedback.Cause.valueOf(f[6]), exit);
        } catch (IllegalArgumentException corrupted) {
            return null;
        }
    }
}
