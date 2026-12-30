package dev.vitanative.library;

import java.util.List;

/** A renamed game can be rediscovered only inside its original read grant. */
record LinkedEdition(String title, String revision) {
    static LinkedEdition decode(String value) {
        if (value == null) return null;
        String[] fields = value.split("/", -1);
        return fields.length == 2 && HostedBuild.validTitle(fields[0]) && PreparedPlay.validVersion(fields[1])
                ? new LinkedEdition(fields[0], fields[1]) : null;
    }

    boolean matches(Game game) {
        return title.equals(game.titleId()) && revision.equals(game.version());
    }

    static BuildSourceInfo.ZipGame relocated(BuildSourceInfo.ZipGame original,
                                              List<BuildSourceInfo.ZipGame> candidates) {
        if (!PreparedPlay.validVersion(original.game().version())) return null;
        var identity = new LinkedEdition(original.game().titleId(), original.game().version());
        int index = identity.unique(candidates.stream().map(BuildSourceInfo.ZipGame::game)
                .collect(java.util.stream.Collectors.toList()));
        return index >= 0 && original.game().equals(candidates.get(index).game()) ? candidates.get(index) : null;
    }

    /** Only reviewed sources can represent an explicitly linked ID, even during a rescan. */
    static final class Preferences {
        private final java.util.Map<String, LinkedEdition> first = new java.util.LinkedHashMap<>();
        private final java.util.Set<String> conflicts = new java.util.HashSet<>();

        void add(LinkedEdition link) {
            if (link == null) return;
            var previous = first.putIfAbsent(link.title(), link);
            if (previous != null && !previous.equals(link)) conflicts.add(link.title());
        }
        boolean conflicted(String id) { return conflicts.contains(id); }
        java.util.Collection<LinkedEdition> entries() { return first.values(); }
        boolean allows(String id, String version, boolean reviewed) {
            var expected = first.get(id);
            return expected == null || (reviewed && !conflicted(id) && expected.revision().equals(version));
        }
    }

    int unique(List<Game> candidates) {
        int result = -1;
        for (int i = 0; i < candidates.size(); i++) if (matches(candidates.get(i))) {
            if (result >= 0) return -1;
            result = i;
        }
        return result;
    }
}
