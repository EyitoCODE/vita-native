package dev.vitanative.library;

import java.util.regex.Pattern;

/** Only accept bounded, path-free file counts from the build worker. */
record BuildFileProgress(String phase, int done, int total) {
    private static final Pattern REPORT = Pattern.compile(
            "VN_FILE_PROGRESS (analyze|translate|compile) ([0-9]{1,7}) ([0-9]{1,7})");

    static BuildFileProgress parse(String line) {
        if (line == null || line.length() > 68) return null;
        var match = REPORT.matcher(line);
        if (!match.matches()) return null;
        int done = Integer.parseInt(match.group(2)), total = Integer.parseInt(match.group(3));
        return total > 0 && done <= total ? new BuildFileProgress(match.group(1), done, total) : null;
    }

    String label() {
        return done + "/" + total + switch (phase) {
            case "analyze" -> " files analyzed";
            case "translate" -> " files translated";
            default -> " files compiled";
        };
    }

    int scale() { return (int) (1000L * done / total); }
}
