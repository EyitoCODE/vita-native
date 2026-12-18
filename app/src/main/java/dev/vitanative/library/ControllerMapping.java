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

    static List<Binding> owners(List<Binding> bindings, String except, String button) {
        if (button == null || button.isBlank() || "none".equals(button)) return List.of();
        return bindings.stream().filter(binding -> !binding.key().equals(except) && button.equals(binding.button())).toList();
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
