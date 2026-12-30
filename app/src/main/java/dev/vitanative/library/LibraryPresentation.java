package dev.vitanative.library;

import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;

final class LibraryPresentation {
    private static final Pattern EXPERIMENTAL_TAG = Pattern.compile("(?i)[\\[(]\\s*experimental\\s*[\\])]");
    private static final Pattern EXPERIMENTAL_WORD = Pattern.compile("(?i)\\bexperimental\\b\\s*[:\\-]?\\s*");
    enum Layout {
        GRID("Grid"), ROW("Row"), COMPACT("List"), DENSE("Compact grid"),
        CAROUSEL("Carousel"), COVERS("Covers only");
        final String label;
        Layout(String label) { this.label = label; }

        int columns(int width, float fontScale) {
            if (this == ROW || this == CAROUSEL) return 0;
            if (this == COMPACT || LibraryGrid.stackForText(fontScale)) return 1;
            int pitch = pitch(width);
            return Math.max(1, Math.min(6, width / pitch));
        }

        int pitch(int width) {
            return this == COVERS ? 105 : this == DENSE ? 120 : width < 550 ? 145 : 178;
        }

        static Layout restore(String value) {
            try { return valueOf(value); } catch (IllegalArgumentException | NullPointerException error) { return GRID; }
        }
    }

    // Visual titles are no longer an optional indicator outside explicit Covers only.
    static boolean titleVisible(Layout layout) { return layout != Layout.COVERS; }

    // Narrow/large-text screens retain a right-aligned compact action without squeezing text.
    static boolean stackContinueHeader(int contentWidth, boolean largeText) {
        return contentWidth < 320 || largeText && contentWidth < 540;
    }

    static int continueButtonMaxWidth(int contentWidth, boolean stacked) {
        int available = Math.max(1, contentWidth);
        return Math.min(available, Math.max(48, Math.min(stacked ? 280 : 240,
                stacked ? available : available / 2)));
    }

    // All values in actual pixels: text width includes styling and font scale, while
    // compound padding includes the currently selected artwork width and spacing.
    static int continueCardWidth(int captionWidth, int compoundPadding, int minWidth, int maxWidth) {
        int cap = Math.max(1, maxWidth);
        long requested = (long) Math.max(0, captionWidth) + Math.max(0, compoundPadding);
        return (int) Math.min(cap, Math.max(Math.max(1, minWidth), requested));
    }

    static int continueMeasuredWidth(float leadPx, float namePx, int paddingPx, int artPx,
                                     int gapPx, int shapingSlackPx, int minPx, int maxPx) {
        int caption = (int) Math.ceil(Math.max(0f, Math.max(leadPx, namePx)));
        long extra = (long) Math.max(0, paddingPx) + Math.max(0, artPx)
                + (artPx > 0 ? Math.max(0, gapPx) : 0) + Math.max(0, shapingSlackPx);
        return continueCardWidth(caption, (int) Math.min(Integer.MAX_VALUE, extra), minPx, maxPx);
    }

    static int continueImageMaxEdge(int cardWidth) {
        // Preserve the left caption column even in exceptionally small windows.
        return Math.min(44, Math.max(1, (cardWidth - 26) / 3));
    }

    /** Actual available local screen geometry. Feature is a real Continue entry, never fake data.
     * Manual column choices are respected: fall back to a row feature before sacrificing them. */
    record HomeLayout(int gridWidth, int featureWidth, int featureGap) {
        boolean sideFeature() { return featureWidth > 0; }
    }

    static HomeLayout home(Layout layout, int screenWidth, int screenHeight, int contentWidth,
                           boolean largeText, boolean recent, int visibleCount, LibraryScaling scaling,
                           int gap, int inset) {
        int w = Math.max(1, contentWidth);
        HomeLayout stacked = new HomeLayout(w, 0, 0);
        if (!recent || visibleCount < 1 || largeText || layout != Layout.GRID
                || screenWidth <= screenHeight || w < 540 || screenHeight < 300) return stacked;
        int feature = Math.max(210, Math.round(w * .44f));
        int featureGap = scaling.size(screenWidth > 1050 ? 42 : 28);
        int gridWidth = w - feature - featureGap;
        int fullColumns = scaling.columns(layout, screenWidth, w, gap, inset, 1f);
        int sideColumns = scaling.columns(layout, screenWidth, gridWidth, gap, inset, 1f);
        int manual = scaling.gridColumns();
        if (gridWidth < 240 || sideColumns < Math.min(2, visibleCount)
                || manual > 0 && sideColumns < fullColumns) return stacked;
        return new HomeLayout(gridWidth, feature, featureGap);
    }

    // A tiny default shelf need not reserve empty slots for fictional titles. Explicit
    // column choices and all alternate layouts retain their existing sizing behavior.
    static int homeColumns(Layout layout, int columns, int visibleCount, LibraryScaling scaling) {
        return layout == Layout.GRID && columns > 0 && scaling.gridColumns() == 0 && visibleCount > 0
                ? Math.min(columns, visibleCount) : columns;
    }

    static int addToolWidth(int available, int brand, int padding, int button, int count,
                            int labelWidth, boolean stacked) {
        if (stacked || count < 1 || button <= 0) return button;
        int extra = Math.max(0, labelWidth - button);
        return (long)brand + padding + (long)button * count + extra <= available
                ? Math.max(button, labelWidth) : button;
    }

    /** Use the same gutters as the row weights so square covers align with the captions. */
    static int coverEdge(int width, int columns, int gap, int inset) {
        int count = Math.max(1, columns);
        return Math.max(1, (width - (count - 1) * gap) / count - 2 * inset);
    }

    enum Sort {
        LAST_PLAYED("Last played"), NAME("Name A\u2013Z"), NEWEST("Recently added"), PLAYTIME("Playtime"), FAVOURITES_FIRST("Favourites first"), MANUAL("Manual");
        final String label;
        Sort(String label) { this.label = label; }

        static Sort restore(String value) {
            try { return valueOf(value); } catch (IllegalArgumentException | NullPointerException error) { return NAME; }
        }
    }

    record Item(String id, String title, long played, long added, long playtime, boolean favourite, String sortName) {
        Item(String id, String title, long played, long added, long playtime) {
            this(id, title, played, added, playtime, false, null);
        }

        Item(String id, String title, long played, long added, long playtime, boolean favourite) {
            this(id, title, played, added, playtime, favourite, null);
        }

        Item {
            // Normalize once per row rather than running title cleanup in every comparison.
            sortName = visibleName(title);
        }
    }

    static Comparator<Item> order(Sort sort) { return order(sort, java.util.List.of()); }

    static Comparator<Item> order(Sort sort, java.util.List<String> customOrder) {
        Comparator<Item> byName = Comparator.comparing(
                Item::sortName, String.CASE_INSENSITIVE_ORDER).thenComparing(Item::id);
        return switch (sort) {
            case NAME -> byName;
            case LAST_PLAYED -> Comparator.comparingLong(Item::played).reversed().thenComparing(byName);
            case NEWEST -> Comparator.comparingLong(Item::added).reversed().thenComparing(byName);
            case PLAYTIME -> Comparator.comparingLong(Item::playtime).reversed().thenComparing(byName);
            case FAVOURITES_FIRST -> Comparator.comparing(Item::favourite).reversed().thenComparing(byName);
            case MANUAL -> {
                var ranks = LibraryManualOrder.ranks(customOrder);
                yield Comparator.comparingInt((Item item) -> ranks.getOrDefault(item.id(), Integer.MAX_VALUE))
                        .thenComparing(byName);
            }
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
