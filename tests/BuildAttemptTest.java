package dev.vitanative.library;

import java.nio.charset.StandardCharsets;

public final class BuildAttemptTest {
    public static void main(String[] args) {
        String id = "84b4e887-7a2d-4edc-b88f-97d017c2c8ab";
        byte[] marker = id.getBytes(StandardCharsets.US_ASCII);
        BuildAttempt active = new BuildAttempt(id, 50, 1000, 6,
                BuildAttempt.Outcome.RUNNING, BuildFeedback.Cause.UNKNOWN, 0);
        require(active.equals(BuildAttempt.decode(active.encode())), "Active checkpoint did not round-trip");
        require(active.matchesExit(50, 1010, 1100, marker), "Matching app process exit was discarded");
        require(!active.matchesExit(51, 1010, 1100, marker), "Unrelated PID matched");
        require(!active.matchesExit(50, 999, 1100, marker), "Older exit matched");
        require(!active.matchesExit(50, 1101, 1100, marker), "Future exit matched");
        require(!active.matchesExit(50, 1010, 1100, null), "Missing app-state marker matched");
        require(!active.matchesExit(50, 1010, 1100, new byte[36]), "Unrelated app attempt matched");

        BuildAttempt failure = active.stage(7).finish(BuildAttempt.Outcome.FAILED, BuildFeedback.Cause.TOOL_EXIT, 1);
        require(failure.equals(BuildAttempt.decode(failure.encode())), "Failed step and numeric code lost");
        var row = BuildQueueHistory.Entry.finished("PCSA00001", "private input",
                BuildResultPolicy.Kind.PREPARED, failure, false);
        var recovered = new BuildQueueRecovery.Entry("PCSA00001", BuildQueueRecovery.Kind.PREPARED,
                BuildQueueRecovery.Stage.ACTIVE, id);
        require(recovered.completedBy(row), "Prepared recovery record must retire on matching terminal identity");
        require(!new BuildQueueRecovery.Entry("PCSA00001", BuildQueueRecovery.Kind.PREPARED,
                BuildQueueRecovery.Stage.WAITING).completedBy(row), "Old history must not erase a new waiting build");

        require(row.correlated(id) && !row.correlated(null) && !row.correlated(java.util.UUID.randomUUID().toString()),
                "retry must match the failed attempt, not just the title");
        require(!row.diagnosticLog("").contains("private input") && row.diagnosticLog("").contains("exit 1")
                && row.diagnosticLog("Queued 100").contains("Queued 100"), "safe expandable build log");

        require(!failure.matchesExit(50, 1010, 1100, marker), "Terminal tool failure must not become an interruption");
        require(!active.finish(BuildAttempt.Outcome.CANCELLED, BuildFeedback.Cause.UNKNOWN, 0).failed(),
                "Cancel must not appear as a failure");
        require(!active.finish(BuildAttempt.Outcome.SUCCESS, BuildFeedback.Cause.UNKNOWN, 0).failed(),
                "Success must not appear as a failure");
        require(BuildAttempt.decode("arbitrary /data/private/path") == null, "Invalid record was accepted");
        System.out.println("Build attempt lifecycle and exit matching tests passed.");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
