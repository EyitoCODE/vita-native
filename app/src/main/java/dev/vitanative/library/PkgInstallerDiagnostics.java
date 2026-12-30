package dev.vitanative.library;

/** Fixed presentation-only PKG input phases and one bounded subprocess marker.
 * No raw output, paths, license contents or exception messages enter the report. */
final class PkgInstallerDiagnostics {
    enum Phase {
        BUDGET("Checking installer availability and staging storage."),
        COPY_PACKAGE("Copying the selected package."),
        COPY_LICENSE("Copying the selected license."),
        PACKAGE_HEADER("Checking the package header."),
        TOOLKIT("Preparing the bundled installer."),
        EXTRACT("Extracting the selected package."),
        LICENSE_PREPARATION("Checking the selected license and preparing game files."),
        OUTPUT("Validating the prepared game files."),
        CLEANUP("Cleaning up the local staging files.");
        final String label;
        Phase(String label) { this.label=label; }
    }
    private enum Reason {
        INVALID_PACKAGE("The installer reported an invalid or unsupported package."),
        METADATA_MISMATCH("The installer reported mismatched package metadata."),
        ACCESS("The installer reported an input access failure."),
        STORAGE("The installer reported a storage failure."),
        INVALID_LICENSE("The installer reported an invalid license."),
        LICENSE_MISMATCH("The installer reported that the license did not match."),
        PREPARATION("The installer reported that game-file preparation failed."),
        EXECUTABLE_FORMAT("The installer reported an unsupported executable format."),
        UNKNOWN("The installer could not identify a specific reason.");
        final String label;
        Reason(String label) { this.label=label; }
    }
    private static final String PREFIX = "VN_PKG_ERROR v1 reason=";
    private final Phase phase;
    private boolean seen, ambiguous;
    private Reason reason;

    PkgInstallerDiagnostics(Phase phase) {
        if (phase != Phase.EXTRACT && phase != Phase.LICENSE_PREPARATION)
            throw new IllegalArgumentException("Not an installer subprocess phase.");
        this.phase=phase;
    }
    void accept(String line) {
        // A marker belongs only to the current process; reject duplicates and malformed marker lines.
        if (line == null || !line.startsWith("VN_PKG_ERROR")) return;
        if (seen) { ambiguous=true; return; }
        seen=true;
        if (line.length() > 64 || !line.startsWith(PREFIX)) { ambiguous=true; return; }
        reason = switch (line.substring(PREFIX.length())) {
            case "invalid_package" -> Reason.INVALID_PACKAGE;
            case "metadata_mismatch" -> Reason.METADATA_MISMATCH;
            case "access" -> Reason.ACCESS;
            case "storage" -> Reason.STORAGE;
            case "invalid_license" -> Reason.INVALID_LICENSE;
            case "license_mismatch" -> Reason.LICENSE_MISMATCH;
            case "preparation" -> Reason.PREPARATION;
            case "executable_format" -> Reason.EXECUTABLE_FORMAT;
            case "unknown" -> Reason.UNKNOWN;
            default -> null;
        };
        // License-specific and post-extraction preparation reasons cannot be attributed to extraction.
        if (phase == Phase.EXTRACT && (reason == Reason.INVALID_LICENSE || reason == Reason.LICENSE_MISMATCH
                || reason == Reason.PREPARATION || reason == Reason.EXECUTABLE_FORMAT)) reason=null;
    }
    String report() {
        return stopped(phase) + "\n" + (!ambiguous && reason!=null ? reason.label
                : "Installer returned no recognized reason.");
    }
    static String stopped(Phase phase) {
        return phase == null ? "" : "PKG input stage: " + phase.label;
    }
}
