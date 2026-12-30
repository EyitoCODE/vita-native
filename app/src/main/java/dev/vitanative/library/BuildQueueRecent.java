package dev.vitanative.library;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

/** Main-thread queue feedback. A game update must not replace that game's build result. */
final class BuildQueueRecent<T> {
    private record Key(String titleId, String kind) {}
    private static final int LIMIT = 24;
    private final LinkedHashMap<Key, T> results = new LinkedHashMap<>();

    void record(String titleId, String kind, T result) {
        var key = new Key(titleId, kind);
        results.remove(key);
        results.put(key, result);
        while (results.size() > LIMIT) results.remove(results.keySet().iterator().next());
    }

    void forget(String titleId, String kind) {
        results.remove(new Key(titleId, kind));
    }

    List<T> newestFirst() {
        var copy = new ArrayList<>(results.values());
        Collections.reverse(copy);
        return List.copyOf(copy);
    }
}
