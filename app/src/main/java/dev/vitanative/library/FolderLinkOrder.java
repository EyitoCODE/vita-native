package dev.vitanative.library;

import java.util.ArrayList;
import java.util.List;

/** Builds an exact in-place folder link replacement, without merging or reordering other links. */
final class FolderLinkOrder {
    record Plan(List<String> before, List<String> after) {
        boolean stillApplies(List<String> current) { return before.equals(current); }
    }

    private FolderLinkOrder() {}

    static Plan plan(List<String> links, String original, String replacement) {
        int slot = links.indexOf(original);
        if (slot < 0) throw new IllegalArgumentException("The original link is no longer registered.");
        if (original.equals(replacement)) return new Plan(List.copyOf(links), List.copyOf(links));
        if (links.contains(replacement)) throw new IllegalArgumentException("This folder is already linked in this category.");
        var order = new ArrayList<>(links);
        order.set(slot, replacement);
        return new Plan(List.copyOf(links), List.copyOf(order));
    }
}
