package dev.vitanative.library;

/** View-only, profile-wide cover geometry. Artwork and exported images are never rewritten. */
enum LibraryCoverShape {
    SHARP, SLIGHT, ROUNDED, SQUARE, BUBBLE;

    static final String KEY = "library_cover_shape";
    static final String SCALE = "library_cover_percent";
    static int percent(Object saved) {
        return saved instanceof Integer value && (value == 70 || value == 85) ? value : 100;
    }

    static final LibraryCoverShape DEFAULT = SLIGHT;
    record Size(int width, int height) {}

    static LibraryCoverShape restore(Object value) {
        if (value instanceof String name) try { return valueOf(name); }
        catch (IllegalArgumentException ignored) {}
        return DEFAULT;
    }

    boolean squareFootprint() { return this == SQUARE || this == BUBBLE; }

    /** Fit within the available space. Rectangular choices have a portrait 4:5 aspect ratio,
     * while square and bubble use the same edge. Tiny windows retain positive dimensions. */
    Size fit(int maximumWidth, int maximumHeight) {
        int w = Math.max(1, maximumWidth), h = Math.max(1, maximumHeight);
        if (squareFootprint()) {
            int edge = Math.min(w, h);
            return new Size(edge, edge);
        }
        int height = Math.max(1, (int) Math.min(h, (long) w * 5 / 4));
        int width = Math.max(1, Math.min(w, (int) ((long) height * 4 / 5)));
        return new Size(width, height);
    }

    float corner(int width, int height) {
        int edge = Math.max(1, Math.min(width, height));
        return switch (this) {
            case SHARP, SQUARE -> 0;
            case SLIGHT -> Math.min(12f, edge * .09f);
            case ROUNDED -> edge * .28f;
            case BUBBLE -> edge * .5f;
        };
    }
}
