package dev.vitanative.library;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** View preferences, never permission to perform a game operation. */
final class LibraryQuickActions {
    static final String KEY = "library_quick_actions";
    enum Action {
        PRIMARY, SETTINGS, FAVOURITE, COVER, SAVES, REMOVE,
        INFO, BUILD, DLC_PATCHES, SHORTCUT, EXPORT, VERIFY, RESET, REORDER
    }

    private LibraryQuickActions() {}

    static Set<Action> defaults() {
        return Set.of(Action.PRIMARY, Action.SETTINGS, Action.FAVOURITE,
                Action.COVER, Action.SAVES, Action.REMOVE);
    }

    static Set<Action> restore(Object pref) {
        if (!(pref instanceof String text)) return defaults();
        var selected = EnumSet.noneOf(Action.class);
        if (!text.isEmpty()) {
            for (String value : text.split(",", -1)) {
                try { selected.add(Action.valueOf(value)); }
                catch (IllegalArgumentException ignored) { /* Future or invalid action. */ }
            }
            if (selected.isEmpty()) return defaults();
        }
        return Set.copyOf(selected); // Explicit empty menu is legitimate; Customize remains accessible.
    }

    static String encode(Set<Action> selected) {
        return java.util.Arrays.stream(Action.values()).filter(selected::contains)
                .map(Action::name).collect(java.util.stream.Collectors.joining(","));
    }

    static List<Action> visible(Set<Action> selected, Set<Action> available) {
        return java.util.Arrays.stream(Action.values())
                .filter(item -> selected.contains(item) && available.contains(item)).collect(StreamLists.immutable());
    }
}
