package dev.vitanative.library;

import static dev.vitanative.library.FrontendLaunch.Route.*;

public final class FrontendLaunchTest {
    public static void main(String[] args) {
        var shortcut = new FrontendLaunch.Shortcut("PCSE00240");
        check(shortcut.link().equals("vitanative://play/PCSE00240"), "stable VIEW link");
        check(shortcut.fileName(false).equals("PCSE00240.psvita")
                && shortcut.contents(false).equals(shortcut.link() + "\n"), "marker format");
        check(shortcut.fileName(true).equals("PCSE00240.dpt")
                && shortcut.contents(true).equals("# Daijishou Player Template\n[vita_game_id] PCSE00240\n"),
                "same Daijisho template");
        check("PCSF00024".equals(FrontendLaunch.titleId("pcsf-00024")), "regional ID normalization");
        check("PCSA00011".equals(FrontendLaunch.markerTitle("/games/pcsa-00011.PSVITA")), "marker basename");
        check("PCSE00240".equals(FrontendLaunch.markerTitle("PCSE00240.vitanative")), "legacy marker");
        check(FrontendLaunch.markerTitle("PCSA00011 copy.psvita") == null, "a renamed marker does not guess");
        check(FrontendLaunch.titleId("PCSE0240") == null && FrontendLaunch.titleId(null) == null, "invalid ID");
        try {
            new FrontendLaunch.Shortcut("pcse00240");
            throw new AssertionError("Exports require a canonical title ID");
        } catch (IllegalArgumentException expected) {}
        check(FrontendLaunch.route(true, false, true, false) == OPEN, "installed title doesn't need discovery");
        check(FrontendLaunch.route(false, false, false, false) == WAIT_FOR_CATALOG, "wait for first scan");
        check(FrontendLaunch.route(false, false, true, false) == CATALOG_UNAVAILABLE, "failed first scan ends waiting");
        check(FrontendLaunch.route(false, true, true, true) == OPEN, "retained playable route after later refresh failure");
        check(FrontendLaunch.route(false, true, false, false) == UNSUPPORTED, "loaded catalog has no supported path");
        System.out.println("Frontend shortcut formats and cold-launch fallback passed.");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
