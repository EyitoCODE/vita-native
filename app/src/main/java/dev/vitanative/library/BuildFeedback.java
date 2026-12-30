package dev.vitanative.library;

import java.util.Locale;

/** Share only fixed stage labels, vetted advice and a numeric exit code. */
final class BuildFeedback {
    private static final String[] STAGES = {
            "Prepare firmware and tools", "Copy and check game files", "Prepare game executables",
            "Analyze game code", "Translate game code", "Compile native files", "Link native module",
            "Install native build"
    };

    enum Cause { STORAGE, ACCESS, LICENSE, FIRMWARE, PROFILE, INPUT, MISSING_SOURCE, UPDATE_SOURCE, DRIVE, START, TOOL_EXIT, LOW_MEMORY, INTERRUPTED, UNKNOWN }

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
        if (s.contains("not enough private space") || s.contains("space for extraction")
                || s.contains("free space") || s.contains("free internal space") || s.contains("enospc")
                || s.contains("not enough destination space") || s.contains("no space left on device") || s.contains("not enough storage")
                || s.contains("free internal storage") || s.contains("disk quota exceeded") || s.contains("edquot")
                || s.contains("internal storage") && s.contains("free")) return Cause.STORAGE;
        if (s.contains("couldn't start the build service") || s.contains("could not start an isolated")) return Cause.START;
        if (s.contains("permission denied") || s.contains("could not open the selected file")
                || s.contains("reconnect the game data drive") || s.contains("reconnect the drive containing")
                || s.contains("choose the vita native folder again") || s.contains("cannot read that folder")
                || s.contains("the selected zip could not be opened") || s.contains("cannot be read. choose it again")
                || s.contains("could not open the selected plain elf") || s.contains("selected elf could not be reopened")
                || s.contains("could not list the selected game folder") || s.contains("could not read the selected game input")
                || s.contains("file provider stopped responding") || s.contains("archive unavailable"))
            return Cause.ACCESS;
        if (s.contains("no packaged build profile")) return Cause.PROFILE;
        if (s.contains("selected game license") || s.contains("pfs-encrypted")) return Cause.LICENSE;
        if (s.contains("set up firmware") || s.contains("set up verified firmware") || s.contains("firmware could not")
                || s.contains("no firmware archive found")) return Cause.FIRMWARE;
        if (s.equals("the queued update file is missing or unreadable.")) return Cause.UPDATE_SOURCE;
        if (s.equals("reconnect local storage.")) return Cause.DRIVE;
        if (s.contains("archive is for a different title") || s.contains("invalid elf")
                || s.contains("missing param.sfo") || s.contains("missing sce_sys/param.sfo")
                || s.contains("does not match this revision") || s.contains("does not match this title id")
                || s.contains("integrity verification") || s.contains("already-unprotected arm elf")
                || s.contains("changed size") || s.contains("incomplete") && s.contains("folder listing")
                || s.contains("invalid game executable") || s.contains("one already-plain entry")
                || s.contains("select the base game instead of an update or add-on")
                || s.contains("select one plain game executable") || s.contains("choose a vita pkg file")
                || s.contains("missing game revision") || s.contains("selected document is empty")
                || s.contains("elf load segment") || s.contains("unsupported or incomplete vita elf program header")
                || s.contains("load segment is truncated") || s.contains("missing or incomplete elf module information")
                || s.contains("elf memory exceeds") || s.contains("truncated elf header")
                || s.endsWith("exceeds the 8 gib package limit.") || s.contains("exceeds the 2 gib staging limit")
                || s.contains("selected plain elf inputs are too large")
                || s.contains("game file changed during review")) return Cause.INPUT;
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
                    "Review the source, title ID, region, revision and input limits before selecting the complete base game again.");
            case MISSING_SOURCE -> new Hint("A readable game source is missing.",
                    "Open this game's Build setup and select the complete game folder or archive again.");
            case UPDATE_SOURCE -> new Hint("The queued update file is missing or unreadable.",
                    "Reconnect the source drive if needed, then select the update archive again.");
            case DRIVE -> new Hint("The game or build drive is not available.",
                    "Reconnect the drive and check its access in Settings > Library > Folders before retrying.");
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

    // Prepared scratch logs are removed. Use fixed text, not exception paths or stock advice.
    static Hint preparedHint(Cause cause, int step, String failure) {
        return switch (failure == null ? "" : failure) {
            case "Game data or firmware changed. Review the source again.",
                 "Reviewed startup selection or executable changed.",
                 "The reviewed firmware or staged build changed.",
                 "The reviewed profile or storage location changed.",
                 "The prepared build target changed or needs local storage.",
                 "The reviewed build destination changed.",
                 "The prepared build destination changed.",
                 "The prepared build destination changed during the pause.",
                 "The reviewed profile or location changed during the pause.",
                 "The reviewed rebuild destination changed.",
                 "The reviewed existing game changed." ->
                    new Hint("The reviewed game files, firmware, profile or storage location changed.",
                            "Check the selected profile and location. Review the original source and startup selection again.");
            case "Compiled startup modules differ from the reviewed selection." ->
                    new Hint("The compiler returned a different set of startup modules. The build was not installed.",
                            "Review the selected startup modules. Report this mismatch if it happens again.");
            case "Cannot verify the installed executable for a startup module rebuild.",
                 "Cannot verify the installed data for a startup module rebuild." ->
                    new Hint("The installed build has no verified source checksum. Its data and saves were kept.",
                            "Keep the existing installation. Review the original matching game separately.");
            case "Select an already-unprotected ARM ELF file." ->
                    new Hint("The selected executable was not a supported plain ARM ELF.",
                            "Select a plain ARM ELF file for the main executable and each module.");
            case "The selected plain ELF inputs are too large.",
                 "ELF memory exceeds the 128 MiB compiler limit.",
                 "The Vita startup modules exceed the prepared input limit.",
                 "The PKG exceeds the 8 GiB package limit.",
                 "Game input exceeds the 2 GiB staging limit." ->
                    new Hint("The selected input exceeds a prepared compiler limit.",
                            "Check the supported source format and its size limits. Repeating the same input may fail again.");
            case "Choose an unused prepared build title ID." ->
                    new Hint("That title ID is already in use.",
                            "Keep the existing build. Choose a different unused title or review rebuilding the installed edition.");
            case "Could not open the selected plain ELF.", "File provider stopped responding." ->
                    new Hint("Android could not read an ELF file.", "Reopen the picker and select it again.");
            case "Selected document is unavailable or too large.",
                 "Selected document exceeds the staging budget." ->
                    new Hint("A selected document could not be staged within the available limits.",
                            "Reconnect the storage if needed. Check the selected file size and free internal space, then review it again.");
            case "Licensed PKG installer unavailable.", "This build lacks the licensed PKG installer." ->
                    new Hint("This app install does not include the licensed PKG installer.",
                            "Review supported game input formats. Retrying the same PKG will not add installer support.");
            default -> switch (cause) {
                case TOOL_EXIT -> step == 2 || step == 3
                        ? new Hint("A tool stopped while preparing the selected game input.",
                                "Review the complete matching base game. For PKG input, use Add a game > Install Vita PKG and select its matching license again. See the available build diagnostics.")
                        : new Hint(hint(cause, step).reason(),
                                "Review the available build diagnostics and selected input; retry only after reviewing the problem.");
                case UNKNOWN -> new Hint("Vita Native could not finish the prepared build.",
                        "Review the selected revision and readable game files. See the available build diagnostics.");
                default -> hint(cause, step);
            };
        };
    }

    static String preparedFailure(Cause cause, int step, int exit, String failure) {
        String phase = step == 1 ? "preparing firmware and tools" : step == 2 ? "preparing game input"
                : step == 3 ? "preparing game executables" : step == 4 ? "analyzing ELF code"
                : step == 5 ? "translating ELF code" : step == 6 ? "compiling"
                : step == 7 ? "linking or preparing shaders" : step == 8 ? "verifying the finished build" : "starting the build";
        Hint hint = preparedHint(cause, step, failure);
        return "Prepared build stopped while " + phase + ". " + hint.reason()
                + (exit > 0 && exit <= 255 ? " (Tool exit code " + exit + ".)" : "")
                + "\nNext: " + hint.nextStep();
    }

    /** Persist only this fixed, generated advice for the exact completed attempt. */
    static String terminalFailure(BuildResultPolicy.Kind kind, Cause cause, int step, int exit, String refusal) {
        if (cause != Cause.STORAGE && "Could not verify the pre-build save backup. Game and saves were kept.".equals(refusal)
                && (kind == BuildResultPolicy.Kind.PREPARED || kind == BuildResultPolicy.Kind.GAME
                || kind == BuildResultPolicy.Kind.UPDATE))
            return "Build stopped before changing the game. The active profile's save safety backup could not be verified."
                    + "\nNext: Open Manage Saves for this title. Check current saves and existing backups; keep the original save and review recovery before retrying.";
        if (kind == BuildResultPolicy.Kind.PREPARED) return preparedFailure(cause, step, exit, refusal);
        if (kind == BuildResultPolicy.Kind.PATCH) return patchFailure(step, cause, exit, refusal);
        if (kind == BuildResultPolicy.Kind.ENGINE) {
            Hint hint = switch (refusal == null ? "" : refusal) {
                case "Keep the existing Final Fantasy build installed first.",
                     "The matching prepared US Final Fantasy executables are not installed." ->
                        new Hint("The matching stock build is needed.", "Keep or install the matching stock build before reviewing the engine again.");
                case "A previous Final Fantasy engine is still retained; no engine was replaced." ->
                        new Hint("A previous engine is still retained; no engine was replaced.",
                                "Review the retained engine before attempting another build.");
                default -> hint(cause, step);
            };
            return "Engine build failed. " + stageText(step) + "\n" + hint.reason()
                    + (exit > 0 && exit <= 255 ? " (Tool exit code " + exit + ".)" : "")
                    + "\nNext: " + hint.nextStep();
        }
        return (step == 0 ? "Build not started. " : "Build failed. ") + stageText(step)
                + "\n" + detail(cause, step, exit) + "\nNext: " + hint(cause, step).nextStep();
    }

    enum Fix { NONE, STORAGE, FOLDERS }
    static Fix fix(Cause cause) {
        return switch (cause) {
            case STORAGE -> Fix.STORAGE;
            case ACCESS, DRIVE -> Fix.FOLDERS;
            default -> Fix.NONE;
        };
    }

    static String retryLabel(BuildResultPolicy.Kind kind, Cause cause) {
        return switch (kind) {
            case UPDATE -> "Review update again";
            case PATCH -> "Review patch mix";
            case ENGINE -> "Review engine setup";
            case PREPARED, GAME -> cause == Cause.LICENSE ? "Review game source and license" :
                    cause == Cause.INPUT || cause == Cause.MISSING_SOURCE || cause == Cause.ACCESS ? "Review game source" :
                            "Review build retry";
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
