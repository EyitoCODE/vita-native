package dev.vitanative.library;

import java.util.List;
import java.util.Map;

/** Profile-scoped geometry in dp. Android text scaling remains independent and is never reduced. */
record LibraryScaling(int interfacePercent, int toolbarDp, int spacingDp, int gridColumns, int marginDp) {
    static final String INTERFACE = "library_scale_interface", TOOLBAR = "library_scale_toolbar";
    static final String SPACING = "library_scale_spacing", COLUMNS = "library_scale_columns", MARGIN = "library_scale_margin";
    static final LibraryScaling DEFAULT = new LibraryScaling(0, 0, 0, 0, 0);

    LibraryScaling {
        if (interfacePercent != 90 && interfacePercent != 100 && interfacePercent != 115 && interfacePercent != 130)
            interfacePercent = 0;
        if (toolbarDp != 48 && toolbarDp != 56 && toolbarDp != 64 && toolbarDp != 72) toolbarDp = 0;
        if (spacingDp != 4 && spacingDp != 8 && spacingDp != 12 && spacingDp != 16 && spacingDp != 24) spacingDp = 0;
        if (gridColumns < 1 || gridColumns > 6) gridColumns = 0;
        if (marginDp != 8 && marginDp != 16 && marginDp != 24 && marginDp != 32 && marginDp != 48) marginDp = 0;
    }

    static List<String> keys() { return List.of(INTERFACE, TOOLBAR, SPACING, COLUMNS, MARGIN); }

    static LibraryScaling restore(Map<String, ?> settings) {
        return new LibraryScaling(number(settings, INTERFACE), number(settings, TOOLBAR), number(settings, SPACING),
                number(settings, COLUMNS), number(settings, MARGIN));
    }
    private static int number(Map<String, ?> settings, String key) {
        return settings.get(key) instanceof Integer value ? value : 0;
    }

    int size(int base) { return Math.round(base * (interfacePercent == 0 ? 100 : interfacePercent) / 100f); }
    int toolbar(int availableWidth) {
        int wanted = toolbarDp == 0 ? Math.max(48, size(48)) : toolbarDp;
        return Math.max(48, Math.min(wanted, Math.max(48, availableWidth - 6)));
    }
    int margin(int width, int defaultMargin) {
        int wanted = marginDp == 0 ? size(defaultMargin) : marginDp;
        return Math.min(wanted, Math.max(0, (width - 128) / 2));
    }
    int gap(int width) { return spacingDp == 0 ? Math.max(4, size(width < 480 ? 8 : 12)) : spacingDp; }
    int rowGap(int width) { return spacingDp == 0 ? Math.max(4, size(8)) : gap(width); }
    int railWidth(int base, int contentWidth) { return Math.max(1, Math.min(size(base), contentWidth)); }

    int columns(LibraryPresentation.Layout layout, int screenWidth, int contentWidth,
                int gap, int inset, float fontScale) {
        if (layout == LibraryPresentation.Layout.ROW || layout == LibraryPresentation.Layout.CAROUSEL) return 0;
        if (layout == LibraryPresentation.Layout.COMPACT || LibraryGrid.stackForText(fontScale)) return 1;
        int pitch = layout.pitch(screenWidth);
        int automatic = Math.max(1, Math.min(6, screenWidth / Math.max(1, size(pitch))));
        int wanted = gridColumns == 0 ? automatic : gridColumns;
        // Keep even dense covers usable, after actual outer margins and all internal gaps.
        int minimum = (layout == LibraryPresentation.Layout.COVERS ? 72
                : layout == LibraryPresentation.Layout.DENSE ? 80 : 96) + 2 * inset;
        int fits = Math.max(1, (contentWidth + gap) / Math.max(1, minimum + gap));
        return Math.max(1, Math.min(wanted, fits));
    }
}
