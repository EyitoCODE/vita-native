package dev.vitanative.library;

/** Pure collection coordinates and restoration guards for accessible game tiles. */
final class LibraryReaderPolicy {
    record Cell(int row, int column, int rows, int columns) {}
    private LibraryReaderPolicy() {}
    static Cell cell(int index, int count, int columns) {
        if (index < 0 || index >= count || count < 1) throw new IllegalArgumentException("Invalid collection item");
        if (columns <= 0) return new Cell(0, index, 1, count);
        int c = Math.min(count, columns);
        return new Cell(index / c, index % c, (count - 1) / c + 1, c);
    }
    static boolean restore(boolean readerActive, boolean sameDestination, boolean sameRoot,
                           boolean attached, boolean uniqueTarget, boolean anotherFocus,
                           long priorInteraction, long currentInteraction) {
        return readerActive && sameDestination && sameRoot && attached && uniqueTarget
                && !anotherFocus && priorInteraction == currentInteraction;
    }
}
