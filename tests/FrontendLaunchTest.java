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
        check(FrontendLaunch.notificationRoute(false, true, true, true)
                == FrontendLaunch.NotificationRoute.CATALOG_UNAVAILABLE, "failed refresh must not use a retained title");
        check(FrontendLaunch.notificationRoute(true, false, false, false)
                == FrontendLaunch.NotificationRoute.TITLE_MISSING, "missing title must not use the startup placeholder");
        check(FrontendLaunch.notificationRoute(true, true, false, false)
                == FrontendLaunch.NotificationRoute.BUILD, "new title follows normal build route");
        check(FrontendLaunch.notificationRoute(true, true, true, false)
                == FrontendLaunch.NotificationRoute.ALREADY_READY, "stale Build Now must not play");
        check(FrontendLaunch.notificationRoute(true, true, false, true)
                == FrontendLaunch.NotificationRoute.NOT_READY, "stale Play must not start a build");
        check(FrontendLaunch.notificationRoute(true, true, true, true)
                == FrontendLaunch.NotificationRoute.PLAY, "ready completion follows normal play route");
        frontendReturnPolicy();
        frontendTemplatePolicy();
        externalBuildPolicy();
        System.out.println("Frontend shortcut formats, cold-launch fallback, notification and return routing passed.");
    }

    private static void externalBuildPolicy() {
        check(FrontendLaunch.requiresBuildReview(false, false), "unbuilt request requires review");
        check(FrontendLaunch.requiresBuildReview(true, true), "already-waiting unbuilt request never becomes Play after scan");
        check(!FrontendLaunch.requiresBuildReview(true, false), "fresh ready request can play");
        check(FrontendLaunch.externalBuildRoute(false, false, false, false, false, true, true)
                == FrontendLaunch.ExternalBuildRoute.MISSING_TITLE, "unknown title cannot synthesize a build");
        check(FrontendLaunch.externalBuildRoute(true, false, false, true, false, true, true)
                == FrontendLaunch.ExternalBuildRoute.RECONNECT, "storage must reconnect");
        check(FrontendLaunch.externalBuildRoute(true, false, true, false, false, true, true)
                == FrontendLaunch.ExternalBuildRoute.QUEUE, "existing job never submits a duplicate");
        check(FrontendLaunch.externalBuildRoute(true, false, false, false, true, true, true)
                == FrontendLaunch.ExternalBuildRoute.RECORDED_UNAVAILABLE, "recorded unavailable build never repairs implicitly");
        check(FrontendLaunch.externalBuildRoute(true, false, false, false, false, true, true)
                == FrontendLaunch.ExternalBuildRoute.REVIEW_PREPARED, "prepared route review");
        check(FrontendLaunch.externalBuildRoute(true, false, false, false, false, false, true)
                == FrontendLaunch.ExternalBuildRoute.REVIEW_FULL, "full-builder route review");
        check(FrontendLaunch.externalBuildRoute(true, false, false, false, false, false, false)
                == FrontendLaunch.ExternalBuildRoute.UNSUPPORTED, "unsupported route cannot start setup/play");
        check(FrontendLaunch.externalBuildRoute(true, true, false, false, false, false, true)
                == FrontendLaunch.ExternalBuildRoute.READY, "title became ready while review was pending");
        var first = new FrontendLaunch.BuildReview("default", "PCSE00240", "01.00",
                FrontendLaunch.ExternalBuildRoute.REVIEW_PREPARED, "content://local/s", "content://local/a", "one/", false);
        check(!first.equals(new FrontendLaunch.BuildReview("default", "PCSE00240", "01.00",
                FrontendLaunch.ExternalBuildRoute.REVIEW_PREPARED, "content://local/s", "content://local/a", "two/", false)),
                "changed archive root invalidates review");
        check(!first.equals(new FrontendLaunch.BuildReview("other", "PCSE00240", "01.00",
                FrontendLaunch.ExternalBuildRoute.REVIEW_PREPARED, "content://local/s", "content://local/a", "one/", false)),
                "changed profile invalidates review");
        var ready = new FrontendLaunch.ReadyReview("default", "PCSE00240", "01.00");
        check(ready.matches("default", "PCSE00240", "01.00") && !ready.matches("default", "PCSE00240", "02.00")
                && !ready.matches("other", "PCSE00240", "01.00"), "ready-only exact edition/profile");
    }

    private static void frontendTemplatePolicy() {
        var shortcut = new FrontendLaunch.Shortcut("PCSE00240");
        String component = "dev.vitanative.library/.LibraryActivity";
        var es = new FrontendTemplates.Template(FrontendTemplates.Target.ES_DE, shortcut, component);
        var daijisho = new FrontendTemplates.Template(FrontendTemplates.Target.DAIJISHO, shortcut, component);
        check(es.command().equals("%ACTION%=dev.vitanative.library.PLAY %EXTRA_title_id%=%BASENAME%")
                && es.text().contains(component) && es.markerName().equals("PCSE00240.psvita"), "ES-DE template");
        check(daijisho.command().contains("--es title_id {tags.vita_game_id}")
                && daijisho.markerName().equals("PCSE00240.dpt"), "Daijisho template");
        check(es.verify(es.markerName(), es.markerText().replace("\n", "\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8))
                == FrontendTemplates.Verification.MARKER_MATCH, "marker normalized line endings");
        check(es.verify("renamed.psvita", es.markerText().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                == FrontendTemplates.Verification.MARKER_NAME_MISMATCH, "marker name check");
        check(es.verify(es.templateName(), es.text().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                == FrontendTemplates.Verification.TEMPLATE_MATCH, "template exact check");
        check(es.verify(es.markerName(), daijisho.markerText().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                == FrontendTemplates.Verification.NOT_MATCHED, "wrong frontend format");
        var other = new FrontendTemplates.Template(FrontendTemplates.Target.ES_DE, shortcut, "dev.vitanative.debug/.LibraryActivity");
        check(es.verify(es.templateName(), other.text().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                == FrontendTemplates.Verification.NOT_MATCHED, "wrong installed component");
        check(es.verify(es.markerName(), new byte[FrontendTemplates.MAX_TEXT_BYTES + 1])
                == FrontendTemplates.Verification.TOO_LARGE, "bounded verification");
        var metadata = es.metadata("Game \"Quoted\"\nLine", "North America", "1.00", true);
        check(metadata.contains("PCSE00240.png") && metadata.contains("\\\"Quoted\\\"")
                && metadata.contains("\\u000a") && !metadata.contains("profile") && !metadata.contains("save"),
                "safe metadata and JSON escaping");
        check(es.metadata("Game", "North America", "1.00", false).contains("\"artwork\": null"),
                "missing artwork accurately represented");
        try {
            new FrontendTemplates.Template(FrontendTemplates.Target.ES_DE, shortcut, "malicious component; command");
            throw new AssertionError("unsafe component accepted");
        } catch (IllegalArgumentException expected) {}
    }

    private static void frontendReturnPolicy() {
        var es = FrontendReturn.Origin.ES_DE;
        var daijisho = FrontendReturn.Origin.DAIJISHO;
        check(FrontendReturn.origin(es.packageName, daijisho.packageName, true) == es,
                "OS caller wins over conflicting or explicitly supplied referrer");
        check(FrontendReturn.origin(daijisho.packageName, null, false) == daijisho,
                "Daijisho package recognized");
        check(FrontendReturn.origin(null, es.packageName, false) == es,
                "legacy framework referrer when no caller or injected extra");
        check(FrontendReturn.origin(null, es.packageName, true) == null,
                "arbitrary incoming referrer extras not accepted");
        check(FrontendReturn.origin("com.android.shell", es.packageName, false) == null,
                "shell or other unknown caller must not become ES-DE");
        check(FrontendReturn.origin(null, "org.es_de.frontend.fake", false) == null
                && FrontendReturn.origin(null, null, false) == null, "no prefix matching or guessed caller");
        var request = new FrontendReturn.Request(daijisho, "default", "PCSE00240");
        var session = FrontendReturn.Session.create(request).forHosted(true);
        check(session.matches("default", "PCSE00240", session.token(), "default"),
                "hosted exit restores the originating frontend");
        check(!session.matches("other", "PCSE00240", session.token(), "default")
                && !session.matches("default", "PCSE00240", session.token(), "other")
                && !session.matches("default", "PCSF00024", session.token(), "default")
                && !session.matches("default", "PCSE00240", null, "default"),
                "profile/title/token mismatches never redirect");
        var other = FrontendReturn.Session.create(new FrontendReturn.Request(es, "default", "PCSE00240")).forHosted(true);
        check(!session.matches("default", "PCSE00240", other.token(), "default"),
                "new launch cannot be redirected by an older token");
        check(!session.forHosted(false).matches("default", "PCSE00240", session.token(), "default"),
                "standalone launches do not accept a hosted exit event");
        check(session.forHosted(true).request().origin() == daijisho
                && session.forHosted(true).token().equals(session.token()), "restart preserves origin and token");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
