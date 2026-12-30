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
        if(!UpdateVersion.shouldNotify("0.15.2",null,"0.15.3"))throw new AssertionError("new release");
        if(UpdateVersion.shouldNotify("0.15.2","0.15.3","0.15.3"))throw new AssertionError("same dismissed release");
        if(UpdateVersion.shouldNotify("0.15.2","0.15.4","0.15.3"))throw new AssertionError("older than dismissed");
        if(!UpdateVersion.shouldNotify("0.15.2","0.15.3","0.15.4"))throw new AssertionError("newer than dismissed");
        if(!UpdateVersion.shouldNotify("0.15.3","0.15.3","0.15.4"))throw new AssertionError("newer after install");
        if(UpdateVersion.shouldNotify("0.15.4",null,"0.15.4")||UpdateVersion.shouldNotify("0.15.4",null,"0.15.3"))throw new AssertionError("not an upgrade");
        if(UpdateVersion.shouldNotify("0.15.2",null,"0.15.3-rc.1"))throw new AssertionError("prerelease");
        if(!UpdateVersion.shouldNotify("0.15.2","broken","0.15.3"))throw new AssertionError("bad preferences");
        if(!"0.15.10".equals(UpdateVersion.acknowledge("0.15.10","0.15.9"))||!"0.16.0".equals(UpdateVersion.acknowledge("0.15.10","0.16.0")))throw new AssertionError("monotonic dismissal");
        if(!UpdateVersion.shouldNotify("0.2",null,"0.13.0")||UpdateVersion.shouldNotify("0.2",null,"0.12.0"))throw new AssertionError("legacy release order");
        if(UpdateVersion.shouldPrompt("0.15.2",null,"0.15.3","0.15.3"))throw new AssertionError("affirmative suppressed only this process");
        if(!UpdateVersion.shouldPrompt("0.15.2",null,null,"0.15.3"))throw new AssertionError("affirmative may retry next process");
        if(!UpdateVersion.shouldPrompt("0.15.2",null,"0.15.3","0.15.4"))throw new AssertionError("higher release after attempt");
        System.out.println("Foreground update schedule tests passed.");
    }

    private static void expect(boolean expected, long now, long attempt, long success, String message) {
        if (UpdateCheckSchedule.due(now, attempt, success) != expected) throw new AssertionError(message);
    }
}
