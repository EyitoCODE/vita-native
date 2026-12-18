package dev.vitanative.library;

/** Pure completion policy; the Android foreground-service notification is separate. */
final class BuildResultPolicy {
    private BuildResultPolicy() {}

    static boolean shouldAlert(boolean optedIn, boolean allowed, boolean foreground,
                               BuildAttempt.Outcome outcome, boolean reused) {
        return optedIn && allowed && !foreground
                && (outcome == BuildAttempt.Outcome.FAILED
                    || outcome == BuildAttempt.Outcome.SUCCESS && !reused);
    }
}
