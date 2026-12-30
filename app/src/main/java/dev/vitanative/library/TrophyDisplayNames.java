package dev.vitanative.library;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Presentation only: distinguish equal display names belonging to different exact title IDs. */
final class TrophyDisplayNames {
    private TrophyDisplayNames() {}

    private static String key(Game game) { return game.name().trim().toLowerCase(Locale.ROOT); }

    static Set<String> collisions(Iterable<Game> games) {
        var firstId = new HashMap<String,String>();
        var duplicates = new HashSet<String>();
        for (Game game : games) {
            String name = key(game);
            String previous = firstId.putIfAbsent(name, game.titleId());
            if (previous != null && !previous.equals(game.titleId())) duplicates.add(name);
        }
        return Set.copyOf(duplicates);
    }

    static String label(Game game, Set<String> collisions) {
        return collisions.contains(key(game)) ? game.name() + " (" + game.titleId() + ")" : game.name();
    }
}
