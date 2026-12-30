package dev.vitanative.library;

/** Fixed fields for the previewed report. No files, URIs, raw logs or device identifiers are collected. */
final class CompatibilityReportText {
    enum Result {
        PERFECT("Perfect"), PLAYABLE("Playable"), IN_GAME("Gameplay has issues"),
        BOOTS("Boots only"), FAILED("Won't build or launch"), UNTESTED("Untested");

        final String label;
        Result(String label) { this.label = label; }
    }

    enum FailurePhase {
        BUILD("Build"), LAUNCH("Launch"), UNKNOWN("Unknown");

        final String label;
        FailurePhase(String label) { this.label = label; }
    }

    record Technical(String sfoVersion, String preparedVersion, String runtimeSha, boolean customDriver,
                     String driverSha, int renderScale, String requestedFps) {}

    private CompatibilityReportText() {}

    static String withTechnical(String summary, Technical context, boolean include) {
        if (!include || context == null) return summary;
        String scale = context.renderScale() == 0 ? "Default"
                : context.renderScale() >= 1 && context.renderScale() <= 6 ? context.renderScale() + "x" : "Unknown";
        String frameRate = switch (context.requestedFps() == null ? "" : context.requestedFps()) {
            case "", "0" -> "Game default";
            case "30", "60", "90", "120" -> context.requestedFps() + " FPS";
            default -> "Unknown";
        };
        String driver = !context.customDriver() ? "System"
                : "Custom (stored ZIP SHA-256 prefix: " + shaPrefix(context.driverSha()) + ")";
        return summary + "\n\nCurrent stock configuration (not measured during play)"
                + "\nStock SFO version: " + version(context.sfoVersion())
                + "\nPrepared game app version: " + version(context.preparedVersion())
                + "\nPackaged runtime SHA-256 prefix: " + shaPrefix(context.runtimeSha())
                + "\nConfigured GPU driver: " + driver
                + "\nConfigured render scale: " + scale
                + "\nRequested guest frame rate: " + frameRate;
    }

    private static String shaPrefix(String value) {
        return value != null && value.matches("[a-f0-9]{64}") ? value.substring(0, 16) : "Unknown";
    }

    static String subject(String title, String name) {
        return "Vita Native compatibility - " + titleId(title) + " - " + line(name);
    }

    static String localSummary(String title, String name, String gameVersion, String appVersion, long build,
                               String device, String android, Result result, FailurePhase phase) {
        return summary(title, name, gameVersion, appVersion, device, android, result, phase)
                + "\nApp build: " + (build > 0 ? Long.toString(build) : "Unknown")
                + "\nRegion: " + LibraryRegion.forTitle(title).defaultLabel;
    }

    static String summary(String title, String name, String gameVersion, String appVersion,
                          String device, String android, Result result, FailurePhase phase) {
        return "Game: " + line(name) + "\nTitle ID: " + titleId(title)
                + "\nVersion: " + version(gameVersion) + "\nApp version: " + version(appVersion)
                + "\nDevice: " + line(device) + "\nAndroid: " + version(android) + "\nResult: " + result.label
                + (result == Result.FAILED ? "\nFailure phase: "
                        + (phase == null ? FailurePhase.UNKNOWN.label : phase.label) : "");
    }

    private static String titleId(String value) {
        return value != null && value.matches("PCS[A-I][0-9]{5}") ? value : "Unknown";
    }

    private static String version(String value) {
        return value != null && value.length() <= 48 && value.matches("[0-9][0-9A-Za-z.+_-]*") ? value : "Unknown";
    }

    private static String line(String value) {
        if (value == null) return "Unknown";
        StringBuilder buffer = new StringBuilder();
        value.codePoints().limit(96)
                .map(cp -> Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT
                        || Character.getType(cp) == Character.LINE_SEPARATOR
                        || Character.getType(cp) == Character.PARAGRAPH_SEPARATOR ? ' ' : cp)
                .forEach(buffer::appendCodePoint);
        String result = buffer.toString().trim();
        return result.isEmpty() ? "Unknown" : result;
    }
}
