package dev.vitanative.library;

import java.util.List;

/** Pure layout and D-pad rules for the portrait library, independent of Android views. */
final class LibraryGrid {
    static final int STAY = -1, ADD = -2, ACTIONS = -3;
    enum Direction { LEFT, RIGHT, UP, DOWN }

    private LibraryGrid() {}

    static int columns(int widthDp, int heightDp) {
        if (widthDp >= heightDp) return 0; // Preserve the handheld rail in landscape.
        if (widthDp < 320) return 1;
        if (widthDp < 600) return 2;
        return widthDp < 840 ? 3 : 4;
    }

    static boolean stackForText(float fontScale) { return fontScale >= 1.3f; }

    static int columns(int widthDp, int heightDp, float fontScale) {
        return stackForText(fontScale) ? 1 : columns(widthDp, heightDp);
    }

    static int selection(List<String> ids, String current) {
        return ids.isEmpty() ? STAY : current == null ? 0 : Math.max(0, ids.indexOf(current));
    }

    static int neighbor(int index, int count, int columns, Direction direction) {
        if (index < 0 || index >= count || columns <= 0) return STAY;
        int row = index / columns, column = index % columns;
        return switch (direction) {
            case LEFT -> column == 0 ? STAY : index - 1;
            case RIGHT -> column == columns - 1 || index == count - 1 ? STAY : index + 1;
            case UP -> row == 0 ? ADD : index - columns;
            case DOWN -> (row + 1) * columns >= count ? ACTIONS : Math.min(count - 1, index + columns);
        };
    }
}
