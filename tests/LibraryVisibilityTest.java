package dev.vitanative.library;

public final class LibraryVisibilityTest {
    public static void main(String[] args) {
        check(false, false, false, false, false, false, "catalog-only / empty folder");
        check(true, false, false, false, false, true, "linked folder or PKG");
        check(false, true, false, false, false, true, "prepared game or native build");
        check(false, false, true, false, false, true, "standalone APK with no app-private data");
        check(false, false, false, true, false, true, "queued or active build");
        check(false, false, false, false, true, true, "disconnected but managed game storage");
        // Keep the contributor's explicit evidence cases, but exercise the chosen view rather than
        // deleting entries from the catalog. Full catalog must never consult the ownership check.
        view(true, false, false, false, false, false, false, "hide catalog-only built-in");
        view(true, true, false, false, false, false, true, "retain discovered source, including newer unknown titles");
        view(true, false, true, false, false, false, true, "retain prepared data before a module exists");
        view(true, false, false, true, false, false, true, "retain independent standalone APK");
        view(true, false, false, false, true, false, true, "retain ZIP-only queued or active build");
        view(true, false, false, false, false, true, true, "retain disconnected managed data");
        if (!LibraryVisibility.showEntry(false, () -> { throw new AssertionError("Full catalog probed ownership"); }))
            throw new AssertionError("Full catalog must keep even a catalog-only built-in");
        hosted(false, false, false, false, false, "ignore an empty private title directory");
        hosted(true, false, false, false, true, "retain stamped local data without a module");
        hosted(false, true, true, false, true, "retain disconnected stamped data without a module");
        hosted(false, true, false, true, true, "retain disconnected older complete build");
        hosted(false, true, false, false, false, "do not trust an unverified disconnected directory");
        var gravityRush = java.util.List.of("PCSA00011", "PCSF00024", "PCSC00002", "PCSD00003", "PCSD00035");
        var asian = gravityRush.stream().filter(LibraryRegion.ASIA::matches).collect(StreamLists.immutable());
        if (!asian.equals(java.util.List.of("PCSD00003", "PCSD00035")))
            throw new AssertionError("Two titles in one region must remain separate");
        if (gravityRush.stream().filter(LibraryRegion.EUROPE::matches).count() != 1
                || gravityRush.stream().filter(LibraryRegion.ALL::matches).count() != 5
                || !LibraryRegion.NORTH_AMERICA.matches("PCSE00240") || !LibraryRegion.EUROPE.matches("PCSB00404")
                || !LibraryRegion.JAPAN.matches("PCSG00150") || !LibraryRegion.ASIA.matches("PCSH00001"))
            throw new AssertionError("Vita region classification");
        if (LibraryRegion.restore("ASIA") != LibraryRegion.ASIA || LibraryRegion.restore("old") != LibraryRegion.ALL
                || LibraryRegion.restore(null) != LibraryRegion.ALL || !LibraryRegion.UNKNOWN.matches("PCSI00001")
                || LibraryRegion.EUROPE.matches("not a title"))
            throw new AssertionError("Unknown region or saved filter is not a known edition");
        catalogView();
        emptyStates();
        folderRelink();
        System.out.println("Library visibility tests passed.");
    }

    private static void catalogView() {
        String na = "PCSA00011", eu = "PCSF00024", jp = "PCSC00002", unrelated = "PCSE00240";
        var older = new LibraryFiles.Entry(new Game(na, "Gravity Rush", "1.00"), null);
        var updated = new LibraryFiles.Entry(new Game(na, "Gravity Rush", "1.01"), null, null, true);
        var europe = new LibraryFiles.Entry(new Game(eu, "Gravity Rush", "1.00"), null);
        var other = new LibraryFiles.Entry(new Game(unrelated, "Muramasa Rebirth", "1.00"), null);
        var scanned = java.util.List.of(older, europe, updated, other);
        var pending = java.util.List.of(new Game(na, "Queued copy", ""), new Game(jp, "Gravity Rush", ""));
        java.util.function.Function<String, String> family = id -> unrelated.equals(id) ? "Muramasa Rebirth" : "Gravity Rush";
        var full = LibraryCatalogView.select(scanned, pending, LibraryRegion.ALL, game -> true, false,
                entry -> { throw new AssertionError("Full catalog should not query ownership"); }, family);
        if (!full.visibleIds().equals(java.util.List.of(na, eu, unrelated, jp)) || full.visible().get(0) != updated)
            throw new AssertionError("Exact-ID deduplication preserves ordered scanned metadata over queued placeholders");
        if (!full.relatedEditions().equals(java.util.Set.of(na, eu, jp)))
            throw new AssertionError("Only known related editions should carry separate labels");

        var filtered = LibraryCatalogView.select(scanned, pending, LibraryRegion.EUROPE,
                game -> {
                    if (!eu.equals(game.titleId())) throw new AssertionError("Region filter precedes build checks");
                    return true;
                }, false, entry -> false, family);
        if (!filtered.visibleIds().equals(java.util.List.of(eu)) || !filtered.relatedEditions().contains(eu))
            throw new AssertionError("A hidden sibling does not remove the visible regional label");

        var mine = LibraryCatalogView.select(scanned, pending, LibraryRegion.ALL,
                game -> !unrelated.equals(game.titleId()), true,
                entry -> entry.localSource() || jp.equals(entry.game().titleId()), family);
        if (!mine.visibleIds().equals(java.util.List.of(na, jp)))
            throw new AssertionError("Combine display filters without deleting any catalog entry");

        var favourites = java.util.Set.of(na, eu, jp);
        var collection = LibraryCatalogView.select(scanned, pending, LibraryRegion.ALL,
                game -> LibraryFavourites.matches(favourites, game.titleId(), true) && !jp.equals(game.titleId()),
                true, LibraryFiles.Entry::localSource, family);
        if (!collection.visibleIds().equals(java.util.List.of(na)))
            throw new AssertionError("Favourites compose with build status and added-game evidence; regional siblings are distinct");
        var favouriteRegion = LibraryCatalogView.select(scanned, pending, LibraryRegion.EUROPE,
                game -> LibraryFavourites.matches(favourites, game.titleId(), true),
                true, LibraryFiles.Entry::localSource, family);
        if (!favouriteRegion.visibleIds().isEmpty())
            throw new AssertionError("A favourite from a different region must not bypass the region/local filters");

        var empty = LibraryCatalogView.select(scanned, pending, LibraryRegion.ASIA, game -> true,
                false, entry -> false, id -> { throw new AssertionError("No label work for an empty result"); });
        if (!empty.visible().isEmpty() || !empty.visibleIds().isEmpty() || !empty.relatedEditions().isEmpty())
            throw new AssertionError("Empty filtered selection should have no rows or labels");
    }

    private static void folderRelink() {
        var stored = new java.util.ArrayList<>(java.util.List.of("default-location", "old-location", "other-location"));
        var selected = FolderLinkOrder.plan(stored, "old-location", "new-location");
        if (!selected.after().equals(java.util.List.of("default-location", "new-location", "other-location")))
            throw new AssertionError("Replacement must preserve order and the current default");
        if (!stored.equals(selected.before())) throw new AssertionError("Review may not mutate existing links");
        var changedDefault = FolderLinkOrder.plan(stored, "default-location", "different-default");
        if (!changedDefault.after().get(0).equals("different-default"))
            throw new AssertionError("Replacing the first link makes only its replacement the new default");
        var renewed = FolderLinkOrder.plan(stored, "old-location", "old-location");
        if (!renewed.before().equals(renewed.after())) throw new AssertionError("Same tree only renews access");
        expectRelinkRejection(stored, "gone", "fresh");
        expectRelinkRejection(stored, "old-location", "other-location");
        stored.add("new-link");
        if (selected.stillApplies(stored) || selected.before().size() != 3)
            throw new AssertionError("Changed folder order must invalidate an immutable preview");
    }

    private static void expectRelinkRejection(java.util.List<String> stored, String old, String next) {
        try {
            FolderLinkOrder.plan(stored, old, next);
            throw new AssertionError("Unexpected folder replacement");
        } catch (IllegalArgumentException expected) { /* Old link remains unchanged. */ }
    }

    private static void emptyStates() {
        var status = new LibraryFolderHealth();
        expect(LibraryFolderHealth.Empty.LOADING, false, false, status, true, false);
        expect(LibraryFolderHealth.Empty.MY_GAMES, true, false, status, true, false);
        expect(LibraryFolderHealth.Empty.FILTER, true, false, status, true, true);
        expect(LibraryFolderHealth.Empty.FILTER, true, false, status, false, false);
        status.observe("linked", LibraryFolderHealth.listing(true, false));
        status.observe("linked", LibraryFolderHealth.listing(true, false));
        expect(LibraryFolderHealth.Empty.PROVIDER_LOADING, true, false, status, true, false);
        if (!status.counts().equals(new LibraryFolderHealth.Counts(0, 1)))
            throw new AssertionError("Do not double-count repeated partial queries");
        status.observe("linked", LibraryFolderHealth.listing(true, true));
        status.observe("remote", LibraryFolderHealth.listing(true, false));
        status.observe("ordinary", LibraryFolderHealth.listing(false, false));
        expect(LibraryFolderHealth.Empty.LOCATIONS_UNAVAILABLE, true, false, status, true, true);
        if (!status.counts().equals(new LibraryFolderHealth.Counts(1, 1)))
            throw new AssertionError("Provider failure takes precedence over loading for one location");
        expect(LibraryFolderHealth.Empty.REFRESH_FAILED, false, true, status, false, false);
        expect(LibraryFolderHealth.Empty.REFRESH_FAILED, true, true, status, true, false);
        expect(LibraryFolderHealth.Empty.MY_GAMES, true, false, new LibraryFolderHealth(), true, false);
    }

    private static void expect(LibraryFolderHealth.Empty expected, boolean loaded, boolean failed,
                               LibraryFolderHealth status, boolean myGames, boolean filtered) {
        var actual = LibraryFolderHealth.empty(loaded, failed, status.counts(), myGames, filtered);
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static void check(boolean linked, boolean prepared, boolean standalone, boolean pending,
                              boolean disconnected, boolean expected, String scenario) {
        if (LibraryVisibility.isMyGame(linked, prepared, standalone, pending, disconnected) != expected)
            throw new AssertionError(scenario);
    }

    private static void view(boolean scoped, boolean linked, boolean prepared, boolean standalone,
                             boolean pending, boolean unavailable, boolean expected, String scenario) {
        boolean visible = LibraryVisibility.showEntry(scoped,
                () -> LibraryVisibility.isMyGame(linked, prepared, standalone, pending, unavailable));
        if (visible != expected) throw new AssertionError(scenario);
    }

    private static void hosted(boolean prepared, boolean disconnected, boolean stamped, boolean complete,
                               boolean expected, String scenario) {
        if (LibraryVisibility.includeHostedExperiment(prepared, disconnected, stamped, complete) != expected)
            throw new AssertionError(scenario);
    }
}
