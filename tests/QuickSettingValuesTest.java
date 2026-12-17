package dev.vitanative.library;

import java.util.Map;

public final class QuickSettingValuesTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        var prior = Map.of("runtime.frame_rate", "0", "fps_overlay", "3", "runtime.input_mode", "auto");
        check(QuickSettingValues.changes(prior, prior).isEmpty(), "unchanged options must not be written");
        var live = QuickSettingValues.changes(prior, Map.of("fps_overlay", "4", "runtime.frame_rate", "0"));
        check(live.equals(Map.of("fps_overlay", "4")), "FPS only uses the new persisted value");
        check(!QuickSettingValues.needsRestart(live), "overlay mode applies live");
        var restart = QuickSettingValues.changes(prior, Map.of("runtime.frame_rate", "60",
                "runtime.input_mode", "pad", "hosted.save_path", "not a preference", "render_scale", "99"));
        check(restart.equals(Map.of("runtime.frame_rate", "60", "runtime.input_mode", "pad")),
                "only known values survive validation");
        check(QuickSettingValues.needsRestart(restart), "timing and input changes require restart");
        check(QuickSettingValues.option("runtime.aspect").accepts("fit"), "fit follows the launcher schema");
        check(QuickSettingValues.option("lsfg").accepts("3"), "ZeroFG retains its launcher value");
    }
}
