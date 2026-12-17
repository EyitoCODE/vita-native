package dev.vitanative.library;

/** Fixed fields for the previewed report. No files, URIs, raw logs or device identifiers are collected. */
final class CompatibilityReportText {
    enum Result {
        PLAYABLE("Playable"), IN_GAME("Gameplay has issues"),
        BOOTS("Boots only"), FAILED("Won't build or launch");

        final String label;
        Result(String label) { this.label = label; }
    }

    enum FailurePhase {
        BUILD("Build"), LAUNCH("Launch"), UNKNOWN("Unknown");

        final String label;
        FailurePhase(String label) { this.label = label; }
    }

    private CompatibilityReportText() {}

    static String subject(String title, String name) {
        return "Vita Native compatibility - " + titleId(title) + " - " + line(name);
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
        String result = buffer.toString().strip();
        return result.isEmpty() ? "Unknown" : result;
    }
}
