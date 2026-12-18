package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;

final class SetupGuide {
    private static final String[] STEPS = {"Link your games", "Choose storage", "Prepare firmware", "Build a game", "Play and troubleshoot"};
    static int stepCount() { return STEPS.length; }
    static String stepTitle(int step) { return STEPS[step]; }

    static void showSaves(Activity owner) {
        new AlertDialog.Builder(owner).setTitle("Back up or transfer saves")
                .setMessage("Quit the game, then go to Settings > Saves and choose the game. "
                        + "Back up saves keeps a local copy and lets you export a ZIP. To move a save to another device, "
                        + "copy the ZIP there and choose Import saves for the same game. "
                        + "To copy a save from Vita3K, link its storage in Edit setup and use Import Vita3K save on the game's Saves page. "
                        + "Restore and import replace the current save after making a backup.")
                .setPositiveButton("Done", null).show();
    }

    static void show(Activity owner, int step) {
        boolean packages = AndroidBuildService.supportsGameLicense(owner);
        String body = switch (step) {
            case 0 -> "Choose Vita3K or Vita3K Plus and grant access to the folder containing ux0 or its app, license and addcont folders. For a separate library, choose manual setup and link a game folder under Library settings.";
            case 1 -> "Choose internal storage or a writable folder. Keep the source separate. Allow room for a temporary package copy, extracted data, decrypted data and at least 2 GB for build tools.";
            case 2 -> AndroidBuildService.supportsPup(owner)
                    ? "Open Firmware setup → Download official firmware. Vita Native verifies Sony’s PS Vita 3.74 update and prepares it on this device. No PC or decrypted ZIP is needed. Already downloaded it? Choose the full PSVUPDAT.PUP."
                    : "This build accepts a prepared firmware ZIP. For automatic preparation, install the firmware-enabled release and open Firmware setup.";
            case 3 -> packages
                    ? "Choose a game → Build. Select its base PKG, ZIP or folder containing sce_sys and eboot.bin. If asked, choose the matching .rif or work.bin. Choose Build on this device. Install add-ons later from Game settings → DLC."
                    : "Choose a game → Build. Select a decrypted folder or ZIP containing sce_sys and eboot.bin, then choose Build on this device.";
            default -> "Select Play when the build finishes. Use Android Back for quick settings. If a build fails, read the suggested fix and open the build log. Compare the exact title ID and version in Community compatibility before reporting a problem.";
        };
        var dialog = new AlertDialog.Builder(owner).setTitle((step + 1) + " / " + stepCount() + "   " + stepTitle(step))
                .setMessage(body).setNegativeButton("Close", null);
        if (step > 0) dialog.setNeutralButton("Previous", (d, i) -> show(owner, step - 1));
        if (step + 1 < STEPS.length) dialog.setPositiveButton("Next", (d, i) -> show(owner, step + 1));
        else dialog.setPositiveButton("Done", null);
        dialog.show();
    }
}
