package dev.vitanative.library;

import java.util.Locale;

/** Share only fixed stage labels, vetted advice and a numeric exit code. */
final class BuildFeedback {
    private static final String[] STAGES = {
            "Prepare firmware and tools", "Copy and check game files", "Prepare game executables",
            "Analyze game code", "Translate game code", "Compile native files", "Link native module",
            "Install native build"
    };

    enum Cause { STORAGE, ACCESS, LICENSE, FIRMWARE, PROFILE, INPUT, START, TOOL_EXIT, LOW_MEMORY, INTERRUPTED, UNKNOWN }

    record Hint(String reason, String nextStep) {}

    static String stageName(int step) {
        return step > 0 && step <= STAGES.length ? STAGES[step - 1] : "Before the first build step";
    }

    static String stageText(int step) {
        return step > 0 && step <= STAGES.length
                ? "Step " + step + " of " + STAGES.length + " - " + stageName(step) : stageName(0);
    }

    record ScreenStatus(String headline, String detail) {}

    // Active worker updates share a fixed heading; waiting and terminal advice stays whole.
    static ScreenStatus screenStatus(String text, boolean active) {
        int lineEnd = active ? text.indexOf('\n') : -1;
        if (lineEnd >= 0) {
            String headline = text.substring(0, lineEnd);
            for (int step = 1; step <= STAGES.length; step++) {
                if (stageText(step).equals(headline))
                    return new ScreenStatus(headline, text.substring(lineEnd + 1));
            }
        }
        return new ScreenStatus(text, "");
    }

    static Cause classify(String failure) {
        String s = failure == null ? "" : failure.toLowerCase(Locale.ROOT);
        if (s.contains("free space") || s.contains("free internal space") || s.contains("enospc")
                || s.contains("not enough destination space") || s.contains("no space left on device")
                || s.contains("internal storage") && s.contains("free")) return Cause.STORAGE;
        if (s.contains("couldn't start the build service") || s.contains("could not start an isolated")) return Cause.START;
        if (s.contains("permission denied") || s.contains("could not open the selected file")
                || s.contains("reconnect the game data drive") || s.contains("reconnect the drive containing")
                || s.contains("choose the vita native folder again") || s.contains("cannot read that folder")
                || s.contains("the selected zip could not be opened") || s.contains("cannot be read. choose it again"))
            return Cause.ACCESS;
        if (s.contains("no packaged build profile")) return Cause.PROFILE;
        if (s.contains("selected game license") || s.contains("pfs-encrypted")) return Cause.LICENSE;
        if (s.contains("set up firmware") || s.contains("firmware could not")) return Cause.FIRMWARE;
        if (s.contains("archive is for a different title") || s.contains("invalid elf")
                || s.contains("missing param.sfo")) return Cause.INPUT;
        if (s.contains("compiler returned an incomplete build")) return Cause.TOOL_EXIT;
        return Cause.UNKNOWN;
    }

    static Hint hint(String failure) { return hint(classify(failure), 0); }

    static Hint hint(Cause cause, int stage) {
        return switch (cause) {
            case STORAGE -> new Hint("Not enough build storage.",
                    "Free space on internal storage. If you build to a selected drive, check its free space too.");
            case ACCESS -> new Hint("Android could not access a selected file or folder.",
                    "Reconnect the game drive if you use one. Then select the file or folder again to renew access.");
            case LICENSE -> new Hint("The selected game files did not pass the license check.",
                    "Check that the local license matches the base game, not an update or add-on.");
            case FIRMWARE -> new Hint("The firmware could not be prepared or read.",
                    "Open Firmware setup and prepare the official PS Vita 3.74 firmware again.");
            case PROFILE -> new Hint("This game edition has no bundled build profile.",
                    "Check the supported title ID and region before selecting another edition.");
            case INPUT -> new Hint("The selected input did not pass the game-file checks.",
                    "Confirm the title ID and select the complete base game for that region and version.");
            case START -> new Hint("Android could not start the build process.",
                    "Reopen Vita Native and try the build again.");
            case LOW_MEMORY -> new Hint("Android reported that it stopped Vita Native under memory pressure.",
                    "Close other apps before retrying the build.");
            case INTERRUPTED -> new Hint("The build was interrupted. Android did not confirm a cause.",
                    "Reopen the build screen and retry. If it happens again, open the build log if available.");
            case TOOL_EXIT -> stage == 6
                    ? new Hint("The compiler did not finish this step.", "Open the build log and look for the first compiler error.")
                    : stage == 7
                    ? new Hint("A tool stopped while preparing the native module.", "Open the build log and look for the first linking or shader error.")
                    : stage == 2 || stage == 3
                    ? new Hint("A tool stopped while preparing the game files.",
                            "Check the region, game files, and matching license. Open the build log for details.")
                    : new Hint("A build tool stopped before finishing this step.", "Open the build log for the first error.");
            case UNKNOWN -> new Hint("Vita Native could not finish this step.", "Open the build log if available for more detail.");
        };
    }

    static String detail(Cause cause, int step, int exit) {
        String text = hint(cause, step).reason();
        return exit > 0 && exit <= 255 ? text + " (Tool exit code " + exit + ".)" : text;
    }

    // Patch scratch logs can disappear on a failed build. Never point the user at the
    // stock build log or display an exception message containing a private path or URI.
    static String patchFailure(int step, Cause cause, int exit, String refusal) {
        Hint hint = switch (refusal == null ? "" : refusal) {
            case "Close the stock game or finish its recovery, then try again." ->
                    new Hint("This title is busy.", "Close the stock game or finish storage recovery, then retry.");
            case "Set up verified firmware before using patches." ->
                    hint(Cause.FIRMWARE, step);
            case "Free at least 2 GB of internal storage." ->
                    new Hint("The separate build needs at least 2 GB of free internal storage.",
                            "Free internal storage, then build the selected mix again.");
            case "An exact cached patch artifact failed validation; it was not overwritten." ->
                    new Hint("The existing patch build failed verification and was not overwritten.",
                            "Use stock Play for now. Retrying the same mix cannot repair an invalid cache.");
            case "Selected patches no longer match this stock title, revision or executable.",
                 "The saved patch selection changed. Verify it and build again.",
                 "The generated executable did not match the patch plan." ->
                    new Hint("The patch does not match the current game files or selection.",
                            "Verify the exact title and game version, then verify and save the patch selection again.");
            case "Switch back to the profile that selected these patches.",
                 "The selected profile changed. Nothing was installed." ->
                    new Hint("The selected Vita Native profile changed.",
                            "Switch back to the profile that selected the patches and verify the mix again.");
            case "Build the generated stock title first." ->
                    new Hint("A ready stock build is needed.", "Build the stock game first, then try the patch mix.");
            default -> switch (cause) {
                case TOOL_EXIT -> new Hint(hint(cause, step).reason(),
                        "Retry the selected mix. If it fails again, note this step and tool exit code.");
                case UNKNOWN -> new Hint("Vita Native could not finish the separate build.",
                        "Retry the selected mix. If it fails again, note the step shown above.");
                default -> hint(cause, step);
            };
        };
        return "Patch build failed. " + stageText(step) + "\n" + hint.reason()
                + (exit > 0 && exit <= 255 ? " (Tool exit code " + exit + ".)" : "")
                + "\nNext: " + hint.nextStep() + "\nStock Play and saves are unchanged.";
    }

    static String clipboardSummary(int step, Cause cause, int exit) {
        return "Vita Native build " + (cause == Cause.INTERRUPTED || cause == Cause.LOW_MEMORY ? "interrupted" : "failed")
                + "\n" + stageText(step) + "\nError: " + detail(cause, step, exit)
                + "\nNext: " + hint(cause, step).nextStep();
    }
}
