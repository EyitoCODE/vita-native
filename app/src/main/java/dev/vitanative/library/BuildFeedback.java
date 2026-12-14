package dev.vitanative.library;

import java.util.Locale;

/** Only vetted text enters the clipboard. Keep raw exceptions and tool output in local diagnostics. */
final class BuildFeedback {
    private static final String[] STAGES = {
            "Prepare firmware and tools", "Copy and check game files", "Prepare game executables",
            "Analyze game code", "Translate game code", "Compile native files", "Link native module",
            "Install native build"
    };

    record Hint(String reason, String nextStep) {}

    static String stageName(int step) {
        return step > 0 && step <= STAGES.length ? STAGES[step - 1] : "Before the first build step";
    }

    static String stageText(int step) {
        return step > 0 && step <= STAGES.length
                ? "Step " + step + " of " + STAGES.length + " — " + stageName(step) : stageName(0);
    }

    static Hint hint(String failure) {
        String s = failure == null ? "" : failure.toLowerCase(Locale.ROOT);
        if (s.contains("free space") || s.contains("free internal space") || s.contains("enospc")
                || s.contains("internal storage") && s.contains("free"))
            return new Hint("Not enough build storage.", "Free space on internal storage and the selected game drive.");
        if (s.contains("permission") || s.contains("denied") || s.contains("could not open"))
            return new Hint("Android could not access a selected file or folder.",
                    "Reconnect removable storage, then select the file or folder again.");
        if (s.contains("license") || s.contains("pfs"))
            return new Hint("The selected game files did not pass the license check.",
                    "Check that the local license matches the base game, not an update or add-on.");
        if (s.contains("firmware"))
            return new Hint("The firmware could not be prepared or read.",
                    "Open Firmware setup and prepare the official PS Vita 3.74 firmware again.");
        if (s.contains("no packaged build profile"))
            return new Hint("This game edition has no bundled build profile.",
                    "Check the supported title ID and region before selecting another edition.");
        if (s.contains("elf") || s.contains("executable") || s.contains("different title")
                || s.contains("base game") || s.contains("param.sfo") || s.contains("archive") || s.contains("zip"))
            return new Hint("The selected input did not pass the game-file checks.",
                    "Confirm the title ID and select the complete base game for that region and version.");
        if (s.contains("killed") || s.contains("memory") || s.contains("outofmemory"))
            return new Hint("The build may have run out of memory.",
                    "Close other apps and retry with more free memory.");
        if (s.contains("couldn't start the build service") || s.contains("could not start an isolated"))
            return new Hint("Android could not start the build process.", "Reopen Vita Native and try the build again.");
        if (s.contains("incomplete build") || s.contains("compiler"))
            return new Hint("The compiler did not finish the native module.",
                    "Review the build log locally for the first compiler error.");
        return new Hint("The build stopped unexpectedly.", "Review the build log locally for more detail.");
    }

    static String clipboardSummary(String titleId, int step, String failure) {
        Hint hint = hint(failure);
        String title = titleId != null && titleId.matches("PCS[A-I][0-9]{5}") ? "Title ID: " + titleId + "\n" : "";
        return "Vita Native build failed\n" + title + stageText(step) + "\nError: " + hint.reason()
                + "\nNext: " + hint.nextStep();
    }
}
