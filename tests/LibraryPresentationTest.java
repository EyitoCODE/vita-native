package dev.vitanative.library;

import java.util.List;

public final class LibraryPresentationTest {
    public static void main(String[] args) throws Exception {
        detailsLayoutPolicy();
        String shaderA = "a".repeat(64), shaderB = "b".repeat(64);
        String scope = ShaderRefreshOffer.dismissalKey("default", "PCSA99999", "01.00");
        check(scope != null);
        check(!scope.equals(ShaderRefreshOffer.dismissalKey("default", "PCSA99999", "02.00")));
        check(!scope.equals(ShaderRefreshOffer.dismissalKey("default", "PCSA99998", "01.00")));
        check(!scope.equals(ShaderRefreshOffer.dismissalKey("12345678-abcd-abcd-abcd-123456789abc", "PCSA99999", "01.00")));
        check(ShaderRefreshOffer.dismissalKey("../bad", "PCSA99999", "01.00") == null);
        check(ShaderRefreshOffer.dismissalKey("default", "../bad", "01.00") == null);
        check(ShaderRefreshOffer.dismissalKey("default", "PCSA99999", "") == null);
        check(!ShaderRefreshOffer.shouldOffer(false, shaderA, null));
        check(!ShaderRefreshOffer.shouldOffer(true, null, null));
        check(!ShaderRefreshOffer.shouldOffer(true, "bad", null));
        check(ShaderRefreshOffer.shouldOffer(true, shaderA, null));
        check(!ShaderRefreshOffer.shouldOffer(true, shaderA, shaderA));
        check(ShaderRefreshOffer.shouldOffer(true, shaderB, shaderA));
        check(ShaderRefreshOffer.shouldOffer(true, shaderA, 7));
        System.out.println("Shader refresh offer exact profile/title/revision and Later identity fixtures passed.");
        String external=FolderGrantDiagnostic.EXTERNAL;
        java.util.function.BooleanSupplier never=()->{throw new AssertionError("External IDs must not query a provider");};
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:Vita/GAME",true,true,never)==4);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:Vita/GAME",true,false,never)==2);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:Vita",true,true,never)==3);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME/Title",external,"primary:Vita",true,false,never)==1);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:",true,false,never)==1);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:Vita/DLC",true,true,never)==0);
        check(FolderGrantDiagnostic.rank(external,"primary:VitaOther/GAME",external,"primary:Vita",true,true,never)==0);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:Vita/GA",true,true,never)==0);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"other:Vita",true,true,never)==0);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME","other.authority","primary:Vita",true,true,never)==0);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:Vita",false,true,never)==0);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/../Other",external,"primary:Vita",true,true,never)==0);
        check(FolderGrantDiagnostic.rank(external,"primary:Vita/GAME",external,"primary:vita",true,true,never)==0);
        check(FolderGrantDiagnostic.rank("opaque.provider","child","opaque.provider","parent",true,true,()->true)==3);
        check(FolderGrantDiagnostic.rank("opaque.provider","parent-child","opaque.provider","parent",true,true,()->false)==0);
        check(FolderGrantDiagnostic.rank("opaque.provider","child","opaque.provider","parent",true,true,()->{throw new SecurityException();})==0);
        check(FolderGrantDiagnostic.label(3).contains("enclosing folder") && FolderGrantDiagnostic.label(0).contains("renewal"));
        System.out.println("Persisted folder grant diagnostics: exact/parent, boundary, authority, revoked and provider-proof checks passed.");
        var memo=new CatalogMetadataMemo<String,String>();
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        for(int i=0;i<100;i++){String id="doc-"+i;memo.get(id,()->{reads.incrementAndGet();return id;});}
        for(int i=0;i<100;i++){String id="doc-"+i;if(!memo.get(id,()->{reads.incrementAndGet();return "changed";}).equals(id))throw new AssertionError("snapshot changed");}
        if(reads.get()!=100)throw new AssertionError("duplicate provider opens");
        var refreshed=new CatalogMetadataMemo<String,String>();
        if(!refreshed.get("doc-0",()->"new edition").equals("new edition"))throw new AssertionError("cross-refresh stale");
        try{memo.get("unavailable",()->{throw new java.io.IOException("offline");});throw new AssertionError("expected failure");}catch(java.io.IOException expected){}
        if(!memo.get("unavailable",()->"reconnected").equals("reconnected"))throw new AssertionError("negative caching");
        for(int i=101;i<300;i++){String key="doc-"+i;memo.get(key,()->key);}
        var extra=new java.util.concurrent.atomic.AtomicInteger();memo.get("above-cap",()->{extra.incrementAndGet();return "a";});memo.get("above-cap",()->{extra.incrementAndGet();return "b";});
        if(extra.get()!=2)throw new AssertionError("cap did not bound memo");
        var invalidReads=new java.util.concurrent.atomic.AtomicInteger();
        var freshMemo=new CatalogMetadataMemo<String,String>();
        freshMemo.get("bad",()->{invalidReads.incrementAndGet();return "invalid";},v->false);
        freshMemo.get("bad",()->{invalidReads.incrementAndGet();return "valid";},v->true);
        if(invalidReads.get()!=2)throw new AssertionError("invalid presentation record cached");
        System.out.println("100 synthetic documents: 200 discovery+presentation reads baseline, 100 with memo; refresh, reconnect, invalid record and cap PASS.");

        check(GameShortcuts.belongsTo("PCSA99999", "play-PCSA99999"));
        check(GameShortcuts.belongsTo("PCSA99999", "vita_game_PCSA99999"));
        check(!GameShortcuts.belongsTo("PCSA99999", "play-PCSA99998"));
        check(!GameShortcuts.belongsTo("../bad", "play-../bad"));
        check(LibraryNavigation.defaults().defaultDirections());
        check(!LibraryNavigation.defaults().rebind(LibraryNavigation.Action.DOWN, LibraryNavigation.Button.Y).defaultDirections());
        check(GameShortcuts.needsArtwork(19, null, true));
        check(!GameShortcuts.needsArtwork(19, 19L, true));
        check(GameShortcuts.needsArtwork(21, 19L, true));
        check(!GameShortcuts.needsArtwork(21, 19L, false));
        check(!GameShortcuts.needsArtwork(0, 19L, true));
        var identity = LinkedEdition.decode("PCSA00001/01.00");
        var renamed = new Game("PCSA00001", "Renamed", "01.00");
        var otherRevision = new Game("PCSA00001", "Same name", "02.00");
        var choices = new LinkedEdition.Preferences();
        check(choices.allows(identity.title(), otherRevision.version(), false));
        choices.add(identity);
        choices.add(identity);
        check(choices.allows(identity.title(), renamed.version(), true));
        check(!choices.allows(identity.title(), renamed.version(), false));
        check(!choices.allows(identity.title(), otherRevision.version(), true));
        choices.add(new LinkedEdition(identity.title(), otherRevision.version()));
        check(choices.conflicted(identity.title()) && !choices.allows(identity.title(), renamed.version(), true));
        var oldZip = new BuildSourceInfo.ZipGame("old/", renamed);
        var movedZip = new BuildSourceInfo.ZipGame("new/", renamed);
        check(LinkedEdition.relocated(oldZip, List.of(movedZip)).equals(movedZip));
        check(LinkedEdition.relocated(oldZip, List.of(oldZip, movedZip)) == null);
        check(LinkedEdition.relocated(oldZip, List.of(new BuildSourceInfo.ZipGame("new/", otherRevision))) == null);
        check(!LibraryCatalogView.removalKey(renamed).equals(LibraryCatalogView.removalKey(otherRevision)));
        check(LibraryCatalogView.removalKey(renamed).equals(LibraryCatalogView.removalKey(
                new Game("PCSA00001", "New display name", "01.00"))));
        var publisher = LibraryDetailsOptions.Field.PUBLISHER;
        check(!publisher.key(renamed).equals(publisher.key(otherRevision)));
        check(publisher.clean("A\nB\u202eC").equals("A B C"));
        check(publisher.clean("x".repeat(101)).length() == 100);

        check(identity.unique(List.of(renamed, otherRevision)) == 0);
        check(identity.unique(List.of(renamed, renamed)) == -1);
        check(identity.unique(List.of(otherRevision)) == -1);
        check(LinkedEdition.decode("PCSA00001/../broken") == null);

        var jp = new LibraryFiles.Entry(new Game("PCSG00001", "Family", "01.00"), null);
        var eu = new LibraryFiles.Entry(new Game("PCSB00001", "Family", "01.02"), null);
        var solo = new LibraryFiles.Entry(new Game("PCSA00009", "Family", "01.00"), null);
        var scanned = List.of(jp, solo, eu);
        java.util.function.Function<String,String> family = id -> id.endsWith("9") ? null : "Related";
        check(LibraryCatalogView.covers(scanned, family, f -> "PCSB00001", java.util.Set.of()).equals(List.of(solo, eu)));
        check(LibraryCatalogView.covers(scanned, family, f -> "PCSB00001", java.util.Set.of("PCSG00001")).equals(List.of(jp, solo)));
        check(LibraryCatalogView.covers(List.of(jp), family, f -> "PCSB00001", java.util.Set.of()).equals(List.of(jp)));
        check(LibraryCatalogView.added(scanned, List.of("gone", "PCSB00001", "PCSA00009", "PCSB00001", "PCSG00001"),
                e -> e != solo).equals(List.of(eu.game(), jp.game())));

        check(LibraryPlaytime.plus(100, 25) == 125);
        check(LibraryPlaytime.plus(Long.MAX_VALUE - 1, 2) == Long.MAX_VALUE);
        try { LibraryPlaytime.plus(10, -1); throw new AssertionError(); }
        catch (IllegalArgumentException expected) {}
        check(LibraryFeedback.keys().size() == 16);
        check(LibraryResetPolicy.keys(LibraryResetPolicy.Scope.PREFERENCES).containsAll(LibraryFeedback.keys()));
        check(!LibraryFeedback.vibrate(false, true, true, 1));
        check(!LibraryFeedback.vibrate(true, false, true, -1));
        check(!LibraryFeedback.vibrate(true, true, false, 1));
        check(LibraryFeedback.vibrate(true, true, false, -1));
        check(LibraryFeedback.vibrate(true, false, true, 1));
        check(LibraryFeedback.level(-1) == 0 && LibraryFeedback.level(120) == 100);
        var a = new LibraryPresentation.Item("PCSA00001", "Zebra", 50, 10, 5);
        var b = new LibraryPresentation.Item("PCSA00002", "Alpha (Experimental)", 40, 30, 9);
        var c = new LibraryPresentation.Item("PCSA00003", "Alpha", 0, 0, 10);
        var all = List.of(a, c, b);
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.NAME)).collect(java.util.stream.Collectors.toList()).equals(List.of(b,c,a)));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.LAST_PLAYED)).collect(java.util.stream.Collectors.toList()).equals(List.of(a,b,c)));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.NEWEST)).collect(java.util.stream.Collectors.toList()).equals(List.of(b,a,c)));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.PLAYTIME)).collect(java.util.stream.Collectors.toList()).equals(List.of(c,b,a)));
        var first = new LibraryPresentation.Item(a.id(), a.title(), a.played(), a.added(), a.playtime(), true);
        var second = new LibraryPresentation.Item(c.id(), c.title(), c.played(), c.added(), c.playtime(), true);
        var favouritesFirst = List.of(first, b, second);
        check(favouritesFirst.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.FAVOURITES_FIRST))
                .collect(java.util.stream.Collectors.toList()).equals(List.of(second, first, b)));
        check(LibraryPresentation.Sort.restore("FAVOURITES_FIRST") == LibraryPresentation.Sort.FAVOURITES_FIRST);
        // A title ID survives new display names/revisions, without marking its
        // related regional editions or another profile's collection.
        var profileA = LibraryFavourites.change(java.util.Set.of(), a.id(), true);
        var profileB = LibraryFavourites.change(java.util.Set.of(), b.id(), true);
        check(profileA.equals(java.util.Set.of(a.id())) && profileB.equals(java.util.Set.of(b.id())));
        check(LibraryFavourites.matches(profileA, a.id(), true));
        check(!LibraryFavourites.matches(profileA, b.id(), true));
        check(LibraryFavourites.matches(profileA, b.id(), false));
        check(LibraryFavourites.change(profileA, a.id(), false).isEmpty() && profileA.contains(a.id()));
        check(LibraryFavourites.clean(java.util.Set.of(a.id(), "invalid")).equals(profileA));
        check(LibraryFavourites.change(profileA, a.id(), true).equals(profileA));
        check(LibraryPresentation.matches(b.title(), b.id(), "  ALPHA "));
        check(LibraryPresentation.matches(b.title(), b.id(), "pcsa00002"));
        check(!LibraryPresentation.matches(b.title(), b.id(), "experimental"));
        check(LibraryPresentation.visibleName("Experimental: Game").equals("Game"));
        check(LibraryPresentation.Layout.restore("ROW").columns(400,1.0f) == 0);
        check(LibraryPresentation.Layout.CAROUSEL.columns(700,1.0f) == 0);
        check(LibraryPresentation.Layout.restore("COLUMN") == LibraryPresentation.Layout.GRID);
        check(LibraryPresentation.Layout.DENSE.columns(700, 1f) > LibraryPresentation.Layout.GRID.columns(700, 1f));
        check(LibraryCoverShape.percent(85) == 85 && LibraryCoverShape.percent("70") == 100);
        check(LibraryResetPolicy.keys(LibraryResetPolicy.Scope.LAYOUT).contains(LibraryCoverShape.SCALE));
        check(LibraryPresentation.Layout.COMPACT.columns(700,1.0f) == 1);
        check(LibraryPresentation.Layout.GRID.columns(700,1.0f) > 1);
        check(LibraryPresentation.Layout.COVERS.columns(700,1.0f) > LibraryPresentation.Layout.GRID.columns(700,1.0f));
        check(LibraryPresentation.Layout.GRID.columns(700,1.5f) == 1);
        check(LibraryPresentation.Layout.GRID.columns(850,1.0f) == 4);
        check(LibraryPresentation.Layout.GRID.columns(320,1.0f) == 2);
        check(LibraryPresentation.coverEdge(800,4,12,4) == 183);
        check(LibraryPresentation.coverEdge(296,2,8,4) == 136);
        for (var layout : LibraryPresentation.Layout.values())
            check(LibraryPresentation.titleVisible(layout) == (layout != LibraryPresentation.Layout.COVERS));
        for (int width : new int[]{80, 160, 239, 240, 280, 360, 449, 450, 640, 896, 1280})
            for (boolean large : new boolean[]{false, true}) {
                boolean stacked = LibraryPresentation.stackContinueHeader(width, large);
                int max = LibraryPresentation.continueButtonMaxWidth(width, stacked);
                check(max >= 48 && max <= width && max <= (stacked ? 280 : 240));
                int art = LibraryPresentation.continueImageMaxEdge(max);
                check(art > 0 && art <= 44 && max - 26 - art > 0);
                int previous = 0;
                for (int measured : new int[]{0, 12, 32, 56, 100, 140, 200, 1000, Integer.MAX_VALUE}) {
                    int fit = LibraryPresentation.continueCardWidth(measured, art + 26, 48, max);
                    check(fit >= 48 && fit <= max && fit >= previous);
                    check(fit == (int) Math.min(max, Math.max(48L, (long) measured + art + 26)));
                    previous = fit;
                }
                if (!stacked) check(max <= width / 2);
            }
        check(LibraryPresentation.stackContinueHeader(319, false));
        check(!LibraryPresentation.stackContinueHeader(320, false));
        check(LibraryPresentation.stackContinueHeader(539, true));
        check(!LibraryPresentation.stackContinueHeader(540, true));
        check(!LibraryPresentation.stackContinueHeader(640, true));
        check(LibraryPresentation.continueImageMaxEdge(240) == 44);
        check(LibraryPresentation.continueImageMaxEdge(80) == 18);
        check(LibraryPresentation.continueCardWidth(68, 70, 48, 240) == 138);
        check(LibraryPresentation.continueCardWidth(170, 70, 48, 240) == 240);
        check(LibraryPresentation.continueCardWidth(300, 70, 48, 240) == 240);
        check(LibraryPresentation.continueCardWidth(0, 0, 48, 32) == 32);
        check(LibraryPresentation.continueCardWidth(Integer.MAX_VALUE, 70, 48, 240) == 240);
        // Actual style-measure inputs are independent, not two lines treated as one.
        // Explicit artwork allocation protects against pre-attachment compound padding=0.
        for (int density : new int[]{1,2,3,4}) {
            int capPx = 240 * density;
            int shortFit = LibraryPresentation.continueMeasuredWidth(68*density, 45*density,
                    20*density,44*density,6*density,2*density,48*density,capPx);
            int gravityFit = LibraryPresentation.continueMeasuredWidth(68*density, 96*density,
                    20*density,44*density,6*density,2*density,48*density,capPx);
            check(shortFit == 140*density && gravityFit == 168*density);
            check(gravityFit - 70*density >= 96*density);
            check(LibraryPresentation.continueMeasuredWidth(68*density, 500*density,
                    20*density,44*density,6*density,2*density,48*density,capPx) == capPx);
            check(LibraryPresentation.continueMeasuredWidth(68*density, 96*density,
                    20*density,0,6*density,2*density,48*density,capPx) == 118*density);
        }
        check(LibraryPresentation.continueMeasuredWidth(68.2f, 96.3f,
                20,44,6,2,48,240) == 169);
        System.out.println("Compact Continue header bounds, explicit artwork reservation and all six title modes passed.");
        check(LibraryPresentation.Layout.restore(null) == LibraryPresentation.Layout.GRID);
        check(LibraryPresentation.Sort.restore("removed") == LibraryPresentation.Sort.NAME);
        check(LibraryPresentation.Sort.restore("MANUAL") == LibraryPresentation.Sort.MANUAL);
        var detailDefaults = LibraryDetailsOptions.restore(java.util.Map.of());
        check(detailDefaults.visible().size() == LibraryDetailsOptions.Part.values().length);
        check(LibraryDetailsOptions.restore(java.util.Map.of(LibraryDetailsOptions.KEY, "unknown")).equals(detailDefaults));
        var hiddenAll = LibraryDetailsOptions.restore(java.util.Map.of(LibraryDetailsOptions.KEY, ""));
        check(hiddenAll.visible().isEmpty());
        check(LibraryDetailsOptions.restore(java.util.Map.of(LibraryDetailsOptions.KEY, hiddenAll.encode())).equals(hiddenAll));
        for (var part : LibraryDetailsOptions.Part.values()) {
            var sole = LibraryDetailsOptions.restore(java.util.Map.of(LibraryDetailsOptions.KEY, part.name()));
            check(sole.visible().equals(java.util.Set.of(part)));
            check(LibraryDetailsOptions.restore(java.util.Map.of(LibraryDetailsOptions.KEY, sole.encode())).equals(sole));
        }
        check(LibraryDetailsOptions.cleanDescription("  First\nSecond\t\u202e  ").equals("First\nSecond"));
        check(LibraryDetailsOptions.cleanDescription("x".repeat(1800)).length() == 1600);
        String screenshotKey = LibraryDetailsOptions.screenshotKey(a.id());
        check(LibraryDetailsOptions.isScreenshotKey(screenshotKey));
        check(!screenshotKey.equals(LibraryDetailsOptions.screenshotKey(b.id())));
        check(LibraryDetailsOptions.screenshotRefs(java.util.Set.of("content://local/image", "https://not-local", 42))
                .equals(java.util.Set.of("content://local/image")));
        check(LibraryDetailsOptions.screenshotRefs(java.util.Set.of("content://a", "content://b", "content://c",
                "content://d", "content://e")).size() == LibraryDetailsOptions.MAX_SCREENSHOTS);
        var direct = LibraryTileSelection.Mode.DIRECT;
        var details = LibraryTileSelection.Mode.DETAILS;
        var normal = LibraryTileSelection.Route.PRIMARY;
        var detailPage = LibraryTileSelection.Route.OPEN_DETAILS;
        check(LibraryTileSelection.restore(null) == direct);
        check(LibraryTileSelection.restore("invalid") == direct);
        check(LibraryTileSelection.restore(true) == direct);
        check(LibraryTileSelection.restore("DETAILS") == details);
        check(LibraryTileSelection.route(direct, true, false) == normal);
        check(LibraryTileSelection.route(details, true, false) == detailPage);
        check(LibraryTileSelection.route(details, false, false) == normal); // existing unbuilt review
        check(LibraryTileSelection.route(details, true, true) == normal); // storage recovery, not details
        check(LibraryTileSelection.route(details, false, true) == normal);
        check(LibraryTileSelection.sameEdition("PCSE00001", "1.00", "PCSE00001", "1.00"));
        check(!LibraryTileSelection.sameEdition("PCSE00001", "1.00", "PCSF00001", "1.00"));
        check(!LibraryTileSelection.sameEdition("PCSE00001", "1.00", "PCSE00001", "1.01"));
        var defaults = LibraryQuickActions.defaults();
        var QA = LibraryQuickActions.Action.values();
        check(defaults.equals(java.util.Set.of(LibraryQuickActions.Action.PRIMARY,
                LibraryQuickActions.Action.SETTINGS, LibraryQuickActions.Action.FAVOURITE,
                LibraryQuickActions.Action.COVER, LibraryQuickActions.Action.SAVES, LibraryQuickActions.Action.REMOVE)));
        check(LibraryQuickActions.restore(null).equals(defaults));
        check(LibraryQuickActions.restore(42).equals(defaults));
        check(LibraryQuickActions.restore("Unknown").equals(defaults));
        check(LibraryQuickActions.restore("").isEmpty());
        check(LibraryQuickActions.restore(LibraryQuickActions.encode(defaults)).equals(defaults));
        var custom = LibraryQuickActions.restore("VERIFY,SHORTEST,INFO,VERIFY,PRIMARY");
        check(custom.equals(java.util.Set.of(LibraryQuickActions.Action.PRIMARY,
                LibraryQuickActions.Action.INFO, LibraryQuickActions.Action.VERIFY)));
        check(LibraryQuickActions.visible(custom, java.util.Set.of(LibraryQuickActions.Action.INFO,
                LibraryQuickActions.Action.VERIFY, LibraryQuickActions.Action.REMOVE))
                .equals(List.of(LibraryQuickActions.Action.INFO, LibraryQuickActions.Action.VERIFY)));
        check(LibraryQuickActions.visible(java.util.Set.of(), java.util.Set.copyOf(List.of(QA))).isEmpty());
        var artwork = LibraryCoverOptions.restore(java.util.Map.of());
        check(artwork.enabled().isEmpty());
        check(LibraryCoverOptions.keys().size() == 7);
        for (var indicator : LibraryCoverOptions.Indicator.values()) {
            var single = LibraryCoverOptions.restore(java.util.Map.of(indicator.key, true));
            check(single.enabled().equals(java.util.Set.of(indicator)));
            check(LibraryCoverOptions.restore(java.util.Map.of(indicator.key, "true")).enabled().isEmpty());
        }
        var two = LibraryCoverOptions.restore(java.util.Map.of(
                LibraryFavourites.STAR, true, LibraryCoverOptions.Indicator.UPDATE.key, true));
        check(two.shows(LibraryCoverOptions.Indicator.FAVOURITE));
        check(two.shows(LibraryCoverOptions.Indicator.UPDATE) && !two.shows(LibraryCoverOptions.Indicator.TITLE));
        check(LibraryCoverOptions.newerLinkedUpdate("1.02", "1.10"));
        check(!LibraryCoverOptions.newerLinkedUpdate("1.10", "1.09"));
        check(!LibraryCoverOptions.newerLinkedUpdate("01.02", "1.02"));
        check(!LibraryCoverOptions.newerLinkedUpdate("", "1.02"));
        check(!LibraryCoverOptions.newerLinkedUpdate("1.00", "not a version"));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.MANUAL))
                .collect(java.util.stream.Collectors.toList()).equals(List.of(b,c,a)));
        final String absent = "PCSF00004";
        final String otherEdition = "PCSE00002";
        var known = LibraryManualOrder.decode(a.id() + "," + absent + "," + b.id() + "," + a.id() + ",invalid");
        check(known.equals(List.of(a.id(), absent, b.id())));
        check(LibraryManualOrder.decode(99).isEmpty());
        var alphabetical = List.of(b.id(), c.id(), a.id());
        var visible = LibraryManualOrder.visible(known, alphabetical);
        check(visible.equals(List.of(a.id(), b.id(), c.id())));
        var moved = LibraryManualOrder.move(visible, c.id(), 0);
        check(moved.equals(List.of(c.id(), a.id(), b.id())));
        check(visible.equals(List.of(a.id(), b.id(), c.id())));
        var saved = LibraryManualOrder.replaceVisible(known, alphabetical, moved);
        check(saved.equals(List.of(c.id(), absent, a.id(), b.id())));
        check(LibraryManualOrder.decode(LibraryManualOrder.encode(saved)).equals(saved));
        check(LibraryManualOrder.complete(saved, List.of(otherEdition, b.id(), c.id(), a.id()))
                .equals(List.of(c.id(), absent, a.id(), b.id(), otherEdition)));
        check(LibraryManualOrder.visible(saved, List.of(absent, b.id(), c.id(), a.id())).equals(saved));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.MANUAL, saved))
                .collect(java.util.stream.Collectors.toList()).equals(List.of(c,a,b)));
        check(List.of(b,a).stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.MANUAL, saved))
                .collect(java.util.stream.Collectors.toList()).equals(List.of(a,b))); // filtered view respects global order
        check(LibraryManualOrder.visible(List.of(b.id()), alphabetical).equals(List.of(b.id(), c.id(), a.id())));
        try {
            LibraryManualOrder.replaceVisible(known, alphabetical, List.of(c.id(), c.id(), b.id()));
            throw new AssertionError("Duplicate or missing game accepted");
        } catch (IllegalArgumentException expected) { /* stale or invalid draft */ }
    }

    private static void detailsLayoutPolicy() {
        for (int width : new int[]{1, 240, 320, 360, 400, 539, 540, 576, 640, 896, 1024, 1600}) {
            for (float font : new float[]{1f, 1.15f, 1.3f, 1.5f, 2f}) {
                for (boolean landscape : new boolean[]{false,true}) {
                    var plan=GameDetailsLayout.choose(width,landscape?360:640,landscape,font);
                    boolean split=landscape&&width>=540&&font<=1.3f;
                    if (plan.split()!=split || plan.cardDp()<1 || plan.bodyDp()<1
                            || plan.coverWidthDp()<1 || plan.coverHeightDp()<1
                            || plan.coverWidthDp()>plan.cardDp()
                            || plan.coverHeightDp()>(split?208:160))
                        throw new AssertionError("Details geometry "+width+"/"+font);
                    if (split && (plan.cardDp()+plan.bodyDp()+GameDetailsLayout.GAP_DP!=width
                            || plan.bodyDp()<320 || plan.cardDp()>280))
                        throw new AssertionError("Details pane width");
                    if (!split && (plan.cardDp()!=width||plan.bodyDp()!=width))
                        throw new AssertionError("Stacked details");
                    if ((plan.bodyDp()>=420&&font<=1.3f?2:1)!=plan.overviewColumns())
                        throw new AssertionError("Overview group column safety");
                    for (var shape : LibraryCoverShape.values()) {
                        var size=shape.fit(plan.coverWidthDp(),plan.coverHeightDp());
                        if(size.width()<1||size.height()<1||size.width()>plan.coverWidthDp()
                                ||size.height()>plan.coverHeightDp())
                            throw new AssertionError("Cover fit");
                    }
                }
            }
        }
        for(int height:new int[]{240,300,360,420,480,720}) {
            var plan=GameDetailsLayout.choose(576,height,true,1f);
            if(plan.coverHeightDp()>Math.max(48,Math.min(208,height-264)))
                throw new AssertionError("Short landscape cover displaces core actions");
        }
        if(GameDetailsLayout.choose(576,360,true,1f).coverHeightDp()>96)
            throw new AssertionError("Handheld cover leaves space for name, status and play");
        if(GameDetailsLayout.editorPreviewDp(240)<96||GameDetailsLayout.editorPreviewDp(900)>224)
            throw new AssertionError("Editor preview bounds");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
