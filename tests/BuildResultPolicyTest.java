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
        System.out.println("Build result notification policy tests passed.");
    }
}
