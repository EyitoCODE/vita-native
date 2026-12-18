package dev.vitanative.library;

import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;

final class LibraryPresentation {
    private static final Pattern EXPERIMENTAL_TAG = Pattern.compile("(?i)[\\[(]\\s*experimental\\s*[\\])]");
    private static final Pattern EXPERIMENTAL_WORD = Pattern.compile("(?i)\\bexperimental\\b\\s*[:\\-]?\\s*");
    enum Layout {
        GRID("Grid"), ROW("Row"), COMPACT("Compact"),
        CAROUSEL("Carousel"), COVERS("Covers only");
        final String label;
        Layout(String label) { this.label = label; }

        int columns(int width, float fontScale) {
            if (this == ROW || this == CAROUSEL) return 0;
            if (this == COMPACT || LibraryGrid.stackForText(fontScale)) return 1;
            int pitch = this == COVERS ? 105 : width < 550 ? 145 : 178;
            return Math.max(1, Math.min(6, width / pitch));
        }

        static Layout restore(String value) {
            try { return valueOf(value); } catch (IllegalArgumentException | NullPointerException error) { return GRID; }
        }
    }

    /** Use the same gutters as the row weights so square covers align with the captions. */
    static int coverEdge(int width, int columns, int gap, int inset) {
        int count = Math.max(1, columns);
        return Math.max(1, (width - (count - 1) * gap) / count - 2 * inset);
    }

    enum Sort {
        LAST_PLAYED("Last played"), NAME("Name A\u2013Z"), NEWEST("Recently added"), PLAYTIME("Playtime");
        final String label;
        Sort(String label) { this.label = label; }

        static Sort restore(String value) {
            try { return valueOf(value); } catch (IllegalArgumentException | NullPointerException error) { return NAME; }
        }
    }

    record Item(String id, String title, long played, long added, long playtime) {}

    static Comparator<Item> order(Sort sort) {
        Comparator<Item> byName = Comparator.comparing(
                (Item item) -> visibleName(item.title()), String.CASE_INSENSITIVE_ORDER).thenComparing(Item::id);
        return switch (sort) {
            case NAME -> byName;
            case LAST_PLAYED -> Comparator.comparingLong(Item::played).reversed().thenComparing(byName);
            case NEWEST -> Comparator.comparingLong(Item::added).reversed().thenComparing(byName);
            case PLAYTIME -> Comparator.comparingLong(Item::playtime).reversed().thenComparing(byName);
        };
    }

    static boolean matches(String title, String id, String query) {
        String value = query.trim().toLowerCase(Locale.ROOT);
        return visibleName(title).toLowerCase(Locale.ROOT).contains(value)
                // IDs remain useful for searching same-name regional releases without cluttering tiles.
                || id.toLowerCase(Locale.ROOT).contains(value);
    }

    static String visibleName(String title) {
        String withoutTag = EXPERIMENTAL_TAG.matcher(title).replaceAll("");
        String cleaned = EXPERIMENTAL_WORD.matcher(withoutTag).replaceAll("").trim();
        return cleaned.isEmpty() ? "Untitled game" : cleaned;
    }
}
