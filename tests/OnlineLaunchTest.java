package dev.vitanative.library;

public final class OnlineLaunchTest {
    public static void main(String[] args) {
        String advertised = "env RECOMP_GAME_OPTIONS=ssao,online\n";
        String checked = "env VITA_NATIVE_ONLINE_VERSION_CHECKED=1\n";
        check(OnlineLaunch.available(advertised, false), "bundled supported");
        check(!OnlineLaunch.available("env RECOMP_GAME_OPTIONS=offline\n", false), "unsupported");
        check(!OnlineLaunch.available(advertised + "env RECOMP_ONLINE_NEEDS=1.12\n", false), "version blocked");
        check(!OnlineLaunch.available(advertised + "env RECOMP_ONLINE=0\n", false), "forced switch has no effect");
        check(!OnlineLaunch.available(advertised, true), "legacy experimental build lacks version proof");
        check(OnlineLaunch.available(advertised + checked, true), "checked experimental build");
        check(!OnlineLaunch.available(checked, true), "marker alone does not enable online");
        check(!OnlineLaunch.available(advertised + checked + "env RECOMP_ONLINE_NEEDS=1.12\n", true),
                "version block wins over marker");
    }

    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }
}
