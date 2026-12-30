package dev.vitanative.library;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Effective values supplied by the caller; never reads or writes preferences. */
final class ControllerMapping {
    record Binding(String key, String label, String button) {}
    record Move(Binding binding, String after) {}

    private ControllerMapping() {}

    // A primary and its optional modifier are one assignment. An alternate is independent.
    record Shared(int first, int second, int button) {}

    static List<Shared> overlaps(int[] layout) {
        var shared = new ArrayList<Shared>();
        for (int a = 9; a < layout.length; a += 3)
            for (int b = a + 3; b < layout.length; b += 3)
                for (int i = a; i < a + 3; i++)
                    for (int j = b; j < b + 3; j++)
                        if (layout[i] != 0 && layout[i] == layout[j])
                            shared.add(new Shared(i, j, layout[i]));
        return List.copyOf(shared);
    }

    private static int slot(int index) { return index % 3 == 2 ? index - 2 : index; }

    static int[] replace(int[] layout, int displaced) {
        int[] result = layout.clone();
        int start = slot(displaced);
        result[start] = 0;
        if (start % 3 == 0) result[start + 2] = 0;
        return result;
    }

    /** Swap a single changed assignment with its unchanged owner. Never split a chord. */
    static int[] swap(int[] before, int[] layout, Shared pair) {
        int a = slot(pair.first()), b = slot(pair.second());
        boolean first = changed(before, layout, a), second = changed(before, layout, b);
        if (first == second) return null;
        int from = first ? a : b, to = first ? b : a;
        if (before[from] == 0 || before[to] == 0) return null;
        int oldModifier = from % 3 == 0 ? before[from + 2] : 0;
        int otherModifier = to % 3 == 0 ? before[to + 2] : 0;
        if (oldModifier != 0 && to % 3 != 0 || otherModifier != 0 && from % 3 != 0) return null;
        int[] result = layout.clone();
        result[from] = before[to];
        result[to] = before[from];
        if (from % 3 == 0) result[from + 2] = otherModifier;
        if (to % 3 == 0) result[to + 2] = oldModifier;
        // Avoid swaps that immediately recreate an overlap between these actions.
        for (Shared next : overlaps(result))
            if (next.first() / 3 == a / 3 && next.second() / 3 == b / 3) return null;
        return result;
    }

    private static boolean changed(int[] before, int[] after, int start) {
        return before[start] != after[start] || start % 3 == 0 && before[start + 2] != after[start + 2];
    }

    static List<Binding> owners(List<Binding> bindings, String except, String button) {
        if (button == null || button.isBlank() || "none".equals(button)) return List.of();
        return bindings.stream().filter(binding -> !binding.key().equals(except) && button.equals(binding.button())).collect(java.util.stream.Collectors.toList());
    }

    static Map<String, List<Binding>> duplicates(List<Binding> bindings) {
        var result = new LinkedHashMap<String, List<Binding>>();
        for (var binding : bindings) {
            var assigned = owners(bindings, "", binding.button());
            if (assigned.size() > 1) result.putIfAbsent(binding.button(), assigned);
        }
        return result;
    }

    /** Match the existing button-capture swap order. Manual choices can still intentionally share buttons. */
    static List<Move> capture(List<Binding> bindings, String key, String button) {
        var selected = bindings.stream().filter(binding -> binding.key().equals(key)).findFirst().orElseThrow();
        if (button.equals(selected.button())) return List.of();
        var changes = new ArrayList<Move>();
        String previous = selected.button();
        for (var other : owners(bindings, key, button)) {
            if (!previous.equals(other.button())) changes.add(new Move(other, previous));
            previous = "none";
        }
        changes.add(new Move(selected, button));
        return List.copyOf(changes);
    }
}
