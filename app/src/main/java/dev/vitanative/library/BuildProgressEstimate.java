package dev.vitanative.library;

/** Stage-weighted estimate, never a completion signal. Only successful publication finishes a job. */
final class BuildProgressEstimate {
    private static final int[] START = {0, 5, 105, 135, 230, 380, 900, 980, 1000};

    static int advance(int last, int stage, int fraction) {
        if (stage < 1 || stage > 8) return last;
        int lo = START[stage-1], span = START[stage] - lo;
        return Math.max(last, Math.min(999, lo + span * Math.max(0, Math.min(fraction, 1000)) / 1000));
    }

    static String summary(int value, long elapsedMs, boolean paused, int waiting) {
        int scale = Math.max(0, Math.min(value, 1000));
        String position = " · 1 of " + (1 + Math.max(0, waiting));
        String prefix = (scale / 10) + "%" + position;
        if (scale == 1000) return prefix;
        if (paused) return prefix + " · ETA paused";
        if (elapsedMs < 5_000 || scale < 10) return prefix + " · estimating time left";
        long seconds = Math.max(1, Math.min(elapsedMs / 1000, 86_400L * 30) * (1000 - scale) / scale);
        return prefix + (seconds < 60 ? " · about " + seconds + " s left"
                : " · about " + ((seconds + 59) / 60) + " min left");
    }

    static boolean matches(String current, String requested) {
        return current != null && !current.isEmpty() && current.equals(requested);
    }

    private BuildProgressEstimate() {}
}
