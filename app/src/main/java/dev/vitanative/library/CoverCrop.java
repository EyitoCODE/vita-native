package dev.vitanative.library;

/** Pure cover crop geometry, in coordinates of the quarter-turn rotated source. */
record CoverCrop(Aspect aspect, int turns, int zoom, int horizontal, int vertical) {
    enum Aspect { ORIGINAL, PORTRAIT, SQUARE, LANDSCAPE }
    static final CoverCrop DEFAULT = new CoverCrop(Aspect.ORIGINAL, 0, 100, 50, 50);
    record Plan(float left, float top, float width, float height, int outputWidth, int outputHeight) {}

    CoverCrop {
        if (aspect == null) aspect = Aspect.ORIGINAL;
        turns = Math.floorMod(turns, 4);
        zoom = Math.max(100, Math.min(300, zoom));
        horizontal = Math.max(0, Math.min(100, horizontal));
        vertical = Math.max(0, Math.min(100, vertical));
    }

    CoverCrop rotate() { return new CoverCrop(aspect, turns + 1, zoom, horizontal, vertical); }

    Plan plan(int width, int height) {
        if (width < 1 || height < 1 || width > 8192 || height > 8192)
            throw new IllegalArgumentException("Invalid image dimensions");
        int w = turns % 2 == 0 ? width : height, h = turns % 2 == 0 ? height : width;
        double ratio = switch (aspect) {
            case ORIGINAL -> (double) w / h;
            case PORTRAIT -> 4.0 / 5;
            case SQUARE -> 1;
            case LANDSCAPE -> 16.0 / 9;
        };
        double baseWidth = Math.min(w, h * ratio), baseHeight = Math.min(h, w / ratio);
        double croppedW = baseWidth * 100 / zoom, croppedH = baseHeight * 100 / zoom;
        double x = (w - croppedW) * horizontal / 100, y = (h - croppedH) * vertical / 100;
        double scale = Math.min(1, 512 / Math.max(baseWidth, baseHeight));
        return new Plan((float)x, (float)y, (float)croppedW, (float)croppedH,
                Math.max(1, (int)Math.round(baseWidth * scale)), Math.max(1, (int)Math.round(baseHeight * scale)));
    }
}
