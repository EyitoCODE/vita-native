package dev.vitanative.library;

public final class BuildResultPolicyTest {
    private static void check(boolean expected, boolean optedIn, boolean allowed, boolean foreground,
                              BuildAttempt.Outcome outcome, boolean reused) {
        if (expected != BuildResultPolicy.shouldAlert(optedIn, allowed, foreground, outcome, reused)) {
            throw new AssertionError("Unexpected alert decision for " + outcome);
        }
    }

    public static void main(String[] args) {
        for (var outcome : BuildAttempt.Outcome.values()) {
            boolean finished = outcome == BuildAttempt.Outcome.SUCCESS || outcome == BuildAttempt.Outcome.FAILED;
            check(finished, true, true, false, outcome, false);
            check(false, false, true, false, outcome, false);
            check(false, true, false, false, outcome, false);
            check(false, true, true, true, outcome, false);
        }
        check(false, true, true, false, BuildAttempt.Outcome.SUCCESS, true);
        for (int sdk : new int[]{30, 32, 33, 35}) {
            for (boolean optedIn : new boolean[]{false, true}) {
                for (boolean requested : new boolean[]{false, true}) {
                    for (boolean rationale : new boolean[]{false, true}) {
                        for (boolean granted : new boolean[]{false, true}) {
                            for (boolean available : new boolean[]{false, true}) {
                                var expected = available ? BuildResultPolicy.SetupNotificationAction.ENABLE
                                        : sdk >= 33 && !granted && !optedIn && !requested && !rationale
                                        ? BuildResultPolicy.SetupNotificationAction.REQUEST
                                        : BuildResultPolicy.SetupNotificationAction.SETTINGS;
                                if (BuildResultPolicy.setupNotificationAction(sdk, granted, available, optedIn,
                                        requested, rationale) != expected) throw new AssertionError("Setup notification action");
                            }
                        }
                    }
                }
            }
        }
        System.out.println("Build result and 128 setup notification permission policy combinations passed.");
    }
}
