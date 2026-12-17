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
