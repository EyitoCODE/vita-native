package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;

/** Only called at the user's request in the report preview. Does not open a driver ZIP or any log. */
final class CompatibilityContext {
    private CompatibilityContext() {}

    static CompatibilityReportText.Technical capture(Context context, HostedBuild build) {
        var prefs = new UserProfiles(context).settings();
        String prefix = "game." + build.titleId + ".";
        String driver = textPreference(prefs, prefix + "driver_uri", textPreference(prefs, "driver_uri", ""));
        int render = intPreference(prefs, prefix + "render_scale", intPreference(prefs, "render_scale", 0));
        String requested = textPreference(prefs, prefix + "runtime.frame_rate", "");
        String driverSha = null;
        if (!driver.isEmpty()) {
            try {
                byte[] digest = Base64.getDecoder().decode(new GpuDrivers(context).revision(driver));
                if (digest.length == 32) driverSha = PatchPlans.hex(digest);
            } catch (RuntimeException unavailable) { /* Configured custom driver without a known revision. */ }
        }
        PatchPlanPresentation.Stock stock = null;
        Path journal = build.root.resolve(".update");
        if (!Files.exists(journal, LinkOption.NOFOLLOW_LINKS) && build.hasData())
            stock = PatchPlanPresentation.readStock(build.fs.resolve("app0"), build.titleId);
        if (Files.exists(journal, LinkOption.NOFOLLOW_LINKS)) stock = null;
        String runtimeSha = null;
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        if (nativeDir != null) {
            try {
                runtimeSha = PatchArtifacts.fileHash(Paths.get(nativeDir, "libmain.so"), 64L * 1024 * 1024, () -> {});
            } catch (IOException | RuntimeException unavailable) { /* The runtime may not exist on this variant. */ }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
        return new CompatibilityReportText.Technical(stock == null ? null : stock.version(),
                stock == null ? null : stock.appVersion(), runtimeSha, !driver.isEmpty(), driverSha, render, requested);
    }

    private static String textPreference(SharedPreferences prefs, String name, String fallback) {
        try { return prefs.getString(name, fallback); }
        catch (ClassCastException unknown) { return fallback; }
    }

    private static int intPreference(SharedPreferences prefs, String name, int fallback) {
        try { return prefs.getInt(name, fallback); }
        catch (ClassCastException unknown) { return fallback; }
    }
}
