package dev.vitanative.library;

public final class UpdateCheckScheduleTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = UpdateCheckSchedule.SUCCESS_INTERVAL;
    private static final long WAIT = UpdateCheckSchedule.RETRY_INTERVAL;

    public static void main(String[] args) {
        expect(true, NOW, 0, 0, "first foreground");
        expect(false, NOW, NOW, 0, "fresh attempt blocks immediate repeat");
        expect(false, NOW, NOW - WAIT + 1, 0, "offline retry is rate-limited");
        expect(true, NOW, NOW - WAIT, 0, "offline retry no longer waits all day");
        expect(false, NOW, NOW - DAY + 1, NOW - DAY + 1, "success keeps daily cadence");
        expect(true, NOW, NOW - DAY, NOW - DAY, "successful check is due at one day");
        expect(false, NOW, NOW - WAIT + 1, NOW - DAY, "recent failure controls retry even after older success");
        expect(true, NOW, NOW - WAIT, NOW - DAY, "older success does not suppress retry");
        expect(true, NOW, NOW + 2000, 0, "clock rollback grants one new foreground attempt");
        expect(true, NOW, NOW - 1000, NOW + 3000, "future success does not block forever");
        expect(false, 0, 0, 0, "invalid wall clock does not repeatedly make requests");
        System.out.println("Foreground update schedule tests passed.");
    }

    private static void expect(boolean expected, long now, long attempt, long success, String message) {
        if (UpdateCheckSchedule.due(now, attempt, success) != expected) throw new AssertionError(message);
    }
}
