package dev.vitanative.library;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Per-profile presentation settings. Add cannot be hidden, including malformed/restored preferences. */
record LibraryToolbarOptions(List<Tool> order, Set<Tool> hidden) {
    static final String ORDER = "library_toolbar_order";
    static final String HIDDEN = "library_toolbar_hidden";
    enum Tool { SEARCH, ADD, FILTER, LAYOUT, QUEUE, SETTINGS, GUIDES }

    LibraryToolbarOptions {
        var complete = new LinkedHashSet<>(order);
        complete.addAll(List.of(Tool.values()));
        order = List.copyOf(complete);
        var allowed = EnumSet.noneOf(Tool.class);
        allowed.addAll(hidden);
        allowed.remove(Tool.ADD);
        hidden = Set.copyOf(allowed);
    }

    static LibraryToolbarOptions defaults() {
        return new LibraryToolbarOptions(List.of(Tool.values()), Set.of(Tool.GUIDES));
    }

    static LibraryToolbarOptions restore(Map<String, ?> values) {
        var order = parse(values.get(ORDER));
        var hidden = values.get(HIDDEN) instanceof String
                ? Set.copyOf(parse(values.get(HIDDEN))) : defaults().hidden();
        return new LibraryToolbarOptions(order, hidden);
    }

    private static List<Tool> parse(Object stored) {
        var list = new LinkedHashSet<Tool>();
        if (stored instanceof String text && !text.isEmpty()) {
            for (String value : text.split(",", -1)) {
                try { list.add(Tool.valueOf(value)); }
                catch (IllegalArgumentException ignored) { /* Removed, invalid or future action. */ }
            }
        }
        return List.copyOf(list);
    }

    String encodedOrder() { return order.stream().map(Tool::name).collect(java.util.stream.Collectors.joining(",")); }
    String encodedHidden() {
        return order.stream().filter(hidden::contains).map(Tool::name).collect(java.util.stream.Collectors.joining(","));
    }

    List<Tool> visible() { return order.stream().filter(tool -> !hidden.contains(tool)).collect(StreamLists.immutable()); }

    LibraryToolbarOptions toggle(Tool tool) {
        if (tool == Tool.ADD) return this;
        var next = EnumSet.noneOf(Tool.class);
        next.addAll(hidden);
        if (!next.remove(tool)) next.add(tool);
        return new LibraryToolbarOptions(order, next);
    }

    LibraryToolbarOptions move(Tool tool, int to) {
        int from = order.indexOf(tool);
        if (from < 0 || to < 0 || to >= order.size()) throw new IllegalArgumentException("Invalid toolbar position");
        var next = new ArrayList<>(order);
        next.remove(from);
        next.add(to, tool);
        return new LibraryToolbarOptions(next, hidden);
    }

    // The final overflow control is included in count. Wrap instead of requiring
    // horizontal scroll, so Add remains physically on the screen in any order.
    static int columns(int availablePx, int buttonPx, int paddingPx, int count) {
        if (buttonPx <= 0 || count <= 0) throw new IllegalArgumentException("Invalid toolbar dimensions");
        return Math.max(1, Math.min(count, Math.max(0, availablePx - paddingPx) / buttonPx));
    }

    static int verticalNeighbor(int index, int count, int columns, boolean down) {
        if (columns <= 0 || index < 0 || index >= count) return -1;
        int row = index / columns;
        if (down) return (row + 1) * columns < count ? Math.min(index + columns, count - 1) : -1;
        return row > 0 ? index - columns : -1;
    }
}
