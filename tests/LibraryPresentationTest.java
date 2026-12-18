package dev.vitanative.library;

import java.util.List;

public final class LibraryPresentationTest {
    public static void main(String[] args) {
        var a = new LibraryPresentation.Item("PCSA00001", "Zebra", 50, 10, 5);
        var b = new LibraryPresentation.Item("PCSA00002", "Alpha (Experimental)", 40, 30, 9);
        var c = new LibraryPresentation.Item("PCSA00003", "Alpha", 0, 0, 10);
        var all = List.of(a, c, b);
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.NAME)).toList().equals(List.of(b,c,a)));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.LAST_PLAYED)).toList().equals(List.of(a,b,c)));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.NEWEST)).toList().equals(List.of(b,a,c)));
        check(all.stream().sorted(LibraryPresentation.order(LibraryPresentation.Sort.PLAYTIME)).toList().equals(List.of(c,b,a)));
        check(LibraryPresentation.matches(b.title(), b.id(), "  ALPHA "));
        check(LibraryPresentation.matches(b.title(), b.id(), "pcsa00002"));
        check(!LibraryPresentation.matches(b.title(), b.id(), "experimental"));
        check(LibraryPresentation.visibleName("Experimental: Game").equals("Game"));
        check(LibraryPresentation.Layout.restore("ROW").columns(400,1.0f) == 0);
        check(LibraryPresentation.Layout.CAROUSEL.columns(700,1.0f) == 0);
        check(LibraryPresentation.Layout.restore("COLUMN") == LibraryPresentation.Layout.GRID);
        check(LibraryPresentation.Layout.COMPACT.columns(700,1.0f) == 1);
        check(LibraryPresentation.Layout.GRID.columns(700,1.0f) > 1);
        check(LibraryPresentation.Layout.COVERS.columns(700,1.0f) > LibraryPresentation.Layout.GRID.columns(700,1.0f));
        check(LibraryPresentation.Layout.GRID.columns(700,1.5f) == 1);
        check(LibraryPresentation.Layout.GRID.columns(850,1.0f) == 4);
        check(LibraryPresentation.Layout.GRID.columns(320,1.0f) == 2);
        check(LibraryPresentation.coverEdge(800,4,12,4) == 183);
        check(LibraryPresentation.coverEdge(296,2,8,4) == 136);
        check(LibraryPresentation.Layout.restore(null) == LibraryPresentation.Layout.GRID);
        check(LibraryPresentation.Sort.restore("removed") == LibraryPresentation.Sort.NAME);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
