package dev.vitanative.library;

/** Wait for the entire runtime process, not just the PID observed by the old Activity. */
final class GameRestartGuard {
    enum Decision { WAIT, START, EXPIRED }

    static boolean occupiesRuntime(int ownUid, int uid, String processName, String expectedName) {
        return ownUid == uid && expectedName.equals(processName);
    }

    static Decision decide(boolean processListKnown, boolean runtimeOccupied, long now, long deadline) {
        if (now >= deadline) return Decision.EXPIRED;
        return processListKnown && !runtimeOccupied ? Decision.START : Decision.WAIT;
    }

    private GameRestartGuard() {}
}
