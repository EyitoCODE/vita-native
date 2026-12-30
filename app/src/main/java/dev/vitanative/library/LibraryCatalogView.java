package dev.vitanative.library;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** Select presentation rows from an existing snapshot. No scans, writes or launches. */
final class LibraryCatalogView {
    record Selection(List<LibraryFiles.Entry> visible, List<String> visibleIds, Set<String> relatedEditions) {}

    private LibraryCatalogView() {}

    static String removalKey(Game game) {
        return "library.removed." + game.titleId() + "/" + game.version();
    }

    /** Collapse only explicitly related titles, after filters. No family keys reach storage or launches. */
    static List<LibraryFiles.Entry> covers(List<LibraryFiles.Entry> sorted, Function<String,String> family,
                                          Function<String,String> preferred, Set<String> highlighted) {
        var groups = new LinkedHashMap<String,LibraryFiles.Entry>();
        for (var entry : sorted) {
            String id = entry.game().titleId(), label = family.apply(id);
            if (label == null) {
                groups.put("title." + id, entry);
                continue;
            }
            String key = "family." + label;
            var previous = groups.get(key);
            if (previous == null || (!highlighted.contains(previous.game().titleId())
                    && (highlighted.contains(id) || id.equals(preferred.apply(label))))) groups.put(key, entry);
        }
        var selected = new HashSet<String>();
        for (var entry : groups.values()) selected.add(entry.game().titleId());
        var result = new ArrayList<LibraryFiles.Entry>();
        for (var entry : sorted) if (selected.contains(entry.game().titleId())) result.add(entry);
        return result;
    }

    static List<Game> added(List<LibraryFiles.Entry> entries, List<String> requested,
                            Predicate<LibraryFiles.Entry> local) {
        var snapshot = new HashMap<String, LibraryFiles.Entry>();
        for (var e : entries) snapshot.put(e.game().titleId(), e);
        var result = new ArrayList<Game>();
        for (String id : new java.util.LinkedHashSet<>(requested)) {
            var e = snapshot.get(id);
            if (e != null && local.test(e)) result.add(e.game());
        }
        return result;
    }

    static Selection select(List<LibraryFiles.Entry> scanned, List<Game> pending, LibraryRegion region,
                            Predicate<Game> buildFilter, boolean myGamesOnly,
                            Predicate<LibraryFiles.Entry> localEvidence, Function<String, String> familyForId) {
        var candidates = new LinkedHashMap<String, LibraryFiles.Entry>();
        for (var entry : scanned) candidates.put(entry.game().titleId(), entry);
        for (var game : pending) candidates.putIfAbsent(game.titleId(), new LibraryFiles.Entry(game, null));

        var visible = new ArrayList<LibraryFiles.Entry>();
        var ids = new ArrayList<String>();
        for (var entry : candidates.values()) {
            Game game = entry.game();
            if (!region.matches(game.titleId()) || !buildFilter.test(game)
                    || !LibraryVisibility.showEntry(myGamesOnly, () -> localEvidence.test(entry))) continue;
            visible.add(entry);
            ids.add(game.titleId());
        }

        // Family counts come from the complete candidate set, not just the filtered rows.
        var related = new HashSet<String>();
        if (!visible.isEmpty()) {
            var families = new HashMap<String, List<String>>();
            for (String id : candidates.keySet()) {
                String family = familyForId.apply(id);
                if (family != null) families.computeIfAbsent(family, ignored -> new ArrayList<>()).add(id);
            }
            for (var editions : families.values()) if (editions.size() > 1) related.addAll(editions);
        }
        return new Selection(List.copyOf(visible), List.copyOf(ids), Set.copyOf(related));
    }
}
