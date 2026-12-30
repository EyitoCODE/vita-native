package dev.vitanative.library;

import java.util.List;
import java.util.Map;

/** Library-only appearance. The fixed dark palette and image brightness ceiling keep captions readable. */
record LibraryBackground(Mode mode, Tone first, Tone second, int brightness, int blur, String wallpaper) {
    static final String MODE = "library_background_mode", FIRST = "library_background_first",
            SECOND = "library_background_second", BRIGHTNESS = "library_background_brightness",
            BLUR = "library_background_blur", WALLPAPER = "library_background_wallpaper";
    enum Mode { SOLID, GRADIENT, WALLPAPER, ARTWORK }
    enum Tone {
        NAVY(BrandColors.BACKGROUND), MIDNIGHT(BrandColors.DEEP), CHARCOAL(0xff202329),
        FOREST(0xff0b2926), PLUM(0xff262039), BLACK(0xff000000);
        final int color;
        Tone(int color) { this.color = color; }
    }

    LibraryBackground {
        if (brightness != 10 && brightness != 30) brightness = 20;
        if (blur != 0 && blur != 6 && blur != 26) blur = 14;
        if (wallpaper == null || !wallpaper.startsWith("content://") || wallpaper.length() > 2048) wallpaper = "";
    }

    static LibraryBackground defaults() { return new LibraryBackground(Mode.SOLID, Tone.NAVY, Tone.MIDNIGHT, 20, 14, ""); }
    static LibraryBackground restore(Map<String, ?> prefs) {
        return new LibraryBackground(value(Mode.class, prefs.get(MODE), Mode.SOLID),
                value(Tone.class, prefs.get(FIRST), Tone.NAVY), value(Tone.class, prefs.get(SECOND), Tone.MIDNIGHT),
                prefs.get(BRIGHTNESS) instanceof Integer b ? b : 20,
                prefs.get(BLUR) instanceof Integer r ? r : 14,
                prefs.get(WALLPAPER) instanceof String uri ? uri : "");
    }

    private static <E extends Enum<E>> E value(Class<E> type, Object stored, E fallback) {
        if (stored instanceof String name) try { return Enum.valueOf(type, name); }
        catch (IllegalArgumentException ignored) { /* Invalid or future value. */ }
        return fallback;
    }

    static List<String> keys() { return List.of(MODE, FIRST, SECOND, BRIGHTNESS, BLUR, WALLPAPER); }
    Mode effectiveMode(boolean highContrast) { return highContrast ? Mode.SOLID : mode; }
    int baseColor(boolean highContrast) { return highContrast ? 0xff000000 : first.color; }
    int shadeAlpha() { return 255 - Math.round(255 * brightness / 100f); }

    /** Separable clamped box blur. Input is flattened RGB, output opaque; no platform-specific blur API. */
    static int[] blurPixels(int[] source, int width, int height, int radius) {
        if (width <= 0 || height <= 0 || (long) width * height != source.length || radius < 0 || radius > 32)
            throw new IllegalArgumentException("Invalid background blur");
        if (radius == 0) return source.clone();
        int[] horizontal = new int[source.length], result = new int[source.length];
        pass(source, horizontal, width, height, radius, false);
        pass(horizontal, result, width, height, radius, true);
        return result;
    }

    private static void pass(int[] source, int[] out, int width, int height, int radius, boolean vertical) {
        int lines = vertical ? width : height, length = vertical ? height : width;
        int stride = vertical ? width : 1, window = 2 * radius + 1;
        for (int line = 0; line < lines; line++) {
            int start = vertical ? line : line * width;
            int r = 0, g = 0, b = 0;
            for (int j = -radius; j <= radius; j++) {
                int pixel = source[start + clamp(j, length) * stride];
                r += (pixel >>> 16) & 255; g += (pixel >>> 8) & 255; b += pixel & 255;
            }
            for (int x = 0; x < length; x++) {
                out[start + x * stride] = 0xff000000 | (r / window << 16) | (g / window << 8) | b / window;
                int old = source[start + clamp(x - radius, length) * stride];
                int next = source[start + clamp(x + radius + 1, length) * stride];
                r += ((next >>> 16) & 255) - ((old >>> 16) & 255);
                g += ((next >>> 8) & 255) - ((old >>> 8) & 255);
                b += (next & 255) - (old & 255);
            }
        }
    }

    private static int clamp(int x, int size) { return Math.max(0, Math.min(size - 1, x)); }
}
