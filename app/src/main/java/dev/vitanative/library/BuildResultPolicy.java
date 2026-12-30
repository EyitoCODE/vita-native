package dev.vitanative.library;

/** Pure completion policy; the Android foreground-service notification is separate. */
final class BuildResultPolicy {
    enum Kind { GAME, UPDATE, PATCH, ENGINE, PREPARED }

    static Kind kind(boolean engine, boolean patch, boolean update) {
        if (engine) return Kind.ENGINE;
        if (patch) return Kind.PATCH;
        if (update) return Kind.UPDATE;
        return Kind.GAME;
    }

    enum SetupNotificationAction { ENABLE, REQUEST, SETTINGS }
    static final String SETUP_NOTIFICATION_REQUESTED = "setup_notification_requested";

    // Called only from the explicit onboarding action. No render/resume request.
    static SetupNotificationAction setupNotificationAction(int sdk, boolean granted, boolean available,
                                                           boolean optedIn, boolean requested, boolean rationale) {
        if (available) return SetupNotificationAction.ENABLE;
        if (sdk >= 33 && !granted && !optedIn && !requested && !rationale)
            return SetupNotificationAction.REQUEST;
        return SetupNotificationAction.SETTINGS;
    }

    private BuildResultPolicy() {}

    static boolean shouldAlert(boolean optedIn, boolean allowed, boolean foreground,
                               BuildAttempt.Outcome outcome, boolean reused) {
        return optedIn && allowed && !foreground
                && (outcome == BuildAttempt.Outcome.FAILED
                    || outcome == BuildAttempt.Outcome.SUCCESS && !reused);
    }
}
