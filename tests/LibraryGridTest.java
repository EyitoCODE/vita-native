package dev.vitanative.library;

import java.util.List;
import static dev.vitanative.library.LibraryGrid.Direction;

public final class LibraryGridTest {
    public static void main(String[] args) {
        expect(1, LibraryGrid.columns(300, 680), "narrow portrait");
        expect(2, LibraryGrid.columns(390, 844), "phone portrait");
        expect(3, LibraryGrid.columns(800, 1280), "tablet portrait");
        expect(4, LibraryGrid.columns(900, 1200), "wide tablet portrait");
        expect(0, LibraryGrid.columns(960, 420), "handheld rail");
        expect(2, LibraryGrid.columns(390, 844, 1.29f), "standard text phone");
        expect(1, LibraryGrid.columns(390, 844, 1.3f), "large text phone");
        expect(1, LibraryGrid.columns(960, 420, 2.0f), "large text handheld scrolls vertically");
        expect(0, LibraryGrid.columns(960, 420, 1.0f), "standard text keeps the landscape rail");
        expect(1, LibraryGrid.columns(900, 1200, 1.5f), "large text on a wide tablet");
        expect(LibraryGrid.STAY, LibraryGrid.selection(List.of(), "C"), "empty filter");
        expect(2, LibraryGrid.selection(List.of("A", "B", "C"), "C"), "restore visible game");
        expect(0, LibraryGrid.selection(List.of("A", "B"), "C"), "replace hidden selection");
        expect(0, LibraryGrid.selection(List.of("A"), null), "start at first visible game");
        move(1, 5, 2, Direction.UP, LibraryGrid.ADD);
        move(0, 5, 2, Direction.DOWN, 2);
        move(2, 5, 2, Direction.RIGHT, 3);
        move(2, 5, 2, Direction.LEFT, LibraryGrid.STAY);
        move(3, 5, 2, Direction.RIGHT, LibraryGrid.STAY);
        move(3, 5, 2, Direction.DOWN, 4);
        move(4, 5, 2, Direction.UP, 2);
        move(4, 5, 2, Direction.DOWN, LibraryGrid.ACTIONS);
        move(4, 5, 2, Direction.RIGHT, LibraryGrid.STAY);
        move(0, 1, 1, Direction.DOWN, LibraryGrid.ACTIONS);
        move(3, 5, 5, Direction.DOWN, LibraryGrid.ACTIONS);
        move(0, 0, 2, Direction.DOWN, LibraryGrid.STAY);
        System.out.println("Library layout and controller navigation tests passed.");
    }

    private static void move(int index, int count, int columns, Direction direction, int expected) {
        expect(expected, LibraryGrid.neighbor(index, count, columns, direction), direction + " from " + index);
    }

    private static void expect(int expected, int actual, String reason) {
        if (expected != actual) throw new AssertionError(reason + ": expected " + expected + ", got " + actual);
    }
}
