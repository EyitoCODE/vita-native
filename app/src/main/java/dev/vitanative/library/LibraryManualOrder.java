package dev.vitanative.library;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ordered exact title IDs, independent of search, filters, revision and display name. */
final class LibraryManualOrder {
    static final String KEY = "library_manual_order";

    private LibraryManualOrder() {}

    static List<String> decode(Object value) {
        if (!(value instanceof String text) || text.isEmpty()) return List.of();
        return clean(List.of(text.split(",", -1)));
    }

    static String encode(Collection<String> ids) { return String.join(",", clean(ids)); }

    static List<String> clean(Collection<String> ids) {
        var result = new LinkedHashSet<String>();
        for (String id : ids) if (LibraryFavourites.validId(id)) result.add(id);
        return List.copyOf(result);
    }

    // Keep absent/unmounted titles in their saved slots. Append new entries in
    // the supplied deterministic alphabetical order, without disturbing older entries.
    static List<String> complete(List<String> saved, List<String> alphabetical) {
        var result = new LinkedHashSet<>(clean(saved));
        result.addAll(clean(alphabetical));
        return List.copyOf(result);
    }

    static List<String> visible(List<String> saved, List<String> alphabetical) {
        Set<String> current = new HashSet<>(clean(alphabetical));
        return complete(saved, alphabetical).stream().filter(current::contains).collect(StreamLists.immutable());
    }

    static List<String> move(List<String> draft, String id, int destination) {
        int from = draft.indexOf(id);
        if (from < 0 || destination < 0 || destination >= draft.size())
            throw new IllegalArgumentException("Invalid move");
        var updated = new ArrayList<>(draft);
        updated.remove(from);
        updated.add(destination, id);
        return List.copyOf(updated);
    }

    static List<String> replaceVisible(List<String> saved, List<String> alphabetical, List<String> draft) {
        List<String> current = clean(alphabetical);
        Set<String> live = new HashSet<>(current);
        if (draft.size() != current.size() || !new HashSet<>(draft).equals(live))
            throw new IllegalArgumentException("Manual order is not a permutation of the reviewed games");
        var next = draft.iterator();
        var result = new ArrayList<String>();
        for (String id : complete(saved, current)) result.add(live.contains(id) ? next.next() : id);
        return List.copyOf(result);
    }

    static Map<String, Integer> ranks(List<String> saved) {
        var ranks = new HashMap<String, Integer>();
        for (String id : clean(saved)) ranks.put(id, ranks.size());
        return Map.copyOf(ranks);
    }
}
