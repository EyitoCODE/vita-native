package dev.vitanative.library;

/** Foreground cadence only. No timers, background requests, or effects on manual checks. */
final class UpdateCheckSchedule {
    static final long SUCCESS_INTERVAL = 24 * 60 * 60 * 1000L;
    static final long RETRY_INTERVAL = 30 * 60 * 1000L;

    private UpdateCheckSchedule() {}

    static String installationKey(String versionName, long versionCode) {
        return versionCode + ":" + String.valueOf(versionName);
    }

    static boolean due(long now, long lastAttempt, long lastSuccess) {
        if (now <= 0) return false;
        // A future timestamp after a clock correction must not suppress updates indefinitely.
        if (lastAttempt > now || lastSuccess > now) return true;
        if (lastSuccess > 0 && lastSuccess >= lastAttempt) {
            return now - lastSuccess >= SUCCESS_INTERVAL;
        }
        return lastAttempt <= 0 || now - lastAttempt >= RETRY_INTERVAL;
    }
}
