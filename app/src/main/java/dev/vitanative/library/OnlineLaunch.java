package dev.vitanative.library;

/** UI-only check for a bounded, local launch profile. Never probes servers or changes networking. */
final class OnlineLaunch {
    private OnlineLaunch() {}

    static boolean available(String launch, boolean experimental) {
        boolean listed = false, checked = false;
        for (String line : launch.split("\\R")) {
            if (line.startsWith("env RECOMP_GAME_OPTIONS=")) {
                String flags = line.substring("env RECOMP_GAME_OPTIONS=".length());
                listed = java.util.Arrays.asList(flags.split(",")).contains("online");
            } else if (line.startsWith("env RECOMP_ONLINE_NEEDS=")
                    && !line.substring("env RECOMP_ONLINE_NEEDS=".length()).isBlank()) {
                return false;
            } else if (line.startsWith("env RECOMP_ONLINE=")) {
                // A forced value bypasses the user's preference in the runtime.
                return false;
            } else if (line.equals("env VITA_NATIVE_ONLINE_VERSION_CHECKED=1")) {
                checked = true;
            }
        }
        return listed && (!experimental || checked);
    }
}
