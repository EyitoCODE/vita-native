package dev.vitanative.library;

/** Stable legacy choice indices plus extended governor controls. No frame timing changes. */
final class DynamicResolution {
    static final int OFF = 1, FPS_30 = 2, FPS_60 = 3, FPS_40 = 4, FPS_45 = 5,
            FPS_90 = 6, FPS_120 = 7, CUSTOM = 8;
    static final int MIN_FPS = 15, MAX_FPS = 240, DEFAULT_CUSTOM_FPS = 60;
    static final int SLOW = 1, BALANCED = 2, FAST = 3, DEFAULT_RECOVERY_SECONDS = 5;
    static final int MAX_RECOVERY_SECONDS = 60;

    private DynamicResolution() {}

    static boolean customValid(int fps) { return fps >= MIN_FPS && fps <= MAX_FPS; }
    static int custom(int fps) { return customValid(fps) ? fps : DEFAULT_CUSTOM_FPS; }
    static boolean recoveryValid(int seconds) { return seconds >= 0 && seconds <= MAX_RECOVERY_SECONDS; }
    static int recovery(int seconds) { return recoveryValid(seconds) ? seconds : DEFAULT_RECOVERY_SECONDS; }
    static int speed(int choice) { return choice >= SLOW && choice <= FAST ? choice : BALANCED; }

    static int target(int choice, int custom, boolean extended) {
        if (!extended && choice != FPS_30 && choice != FPS_60) return 0;
        return switch (choice) {
            case FPS_30 -> 30;
            case FPS_40 -> 40;
            case FPS_45 -> 45;
            case FPS_60 -> 60;
            case FPS_90 -> 90;
            case FPS_120 -> 120;
            case CUSTOM -> customValid(custom) ? custom : 0;
            default -> 0;
        };
    }
}
