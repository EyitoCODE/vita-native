package dev.vitanative.library;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Launcher-only immutable palette. Raw user RGB persists; derived semantic
 * colours are precomputed for legibility, never written to game rendering. */
final class LibraryTheme {
    static final String MODE = "library_theme_mode", ACCENT = "library_theme_accent",
            TINT = "library_theme_tint", OPACITY = "library_theme_opacity";
    enum Mode { DARK, LIGHT, AMOLED, SYSTEM }
    private static final int MINT = 0xff6af2cf, NIGHT = 0xff080f1e;
    private static final double[] LINEAR = linearTable();
    static final LibraryTheme DEFAULT = new LibraryTheme(Mode.DARK, MINT, NIGHT, 100);

    record Swatch(String name, int rgb) {}
    private static final List<Swatch> ACCENTS = List.of(
            new Swatch("Mint", MINT), new Swatch("Vita Blue", BrandColors.ACCENT),
            new Swatch("Sky", 0xff5cb8ff), new Swatch("Lavender", 0xffb5a2ff),
            new Swatch("Amber", 0xffffbf62), new Swatch("Rose", 0xffffafac));
    private static final List<Swatch> TINTS = List.of(
            new Swatch("Night", NIGHT), new Swatch("Navy", BrandColors.BACKGROUND),
            new Swatch("Slate", 0xff223653), new Swatch("Forest", 0xff0b2926),
            new Swatch("Plum", 0xff262039), new Swatch("Charcoal", 0xff202329));
    static List<Swatch> swatches(boolean accent) { return accent ? ACCENTS : TINTS; }

    private record Palette(int background, int deep, int panel, int surface, int outline,
                           int accent, int active, int highlight, int text, int subtle,
                           int primary, int onPrimary, int controlOutline) {}
    private final Mode mode;
    private final int accent, tint, opacity;
    private final Palette day, night;

    LibraryTheme(Mode mode, int accent, int tint, int opacity) {
        this.mode = mode == null ? Mode.DARK : mode;
        this.accent = (accent >>> 24) == 255 ? accent : MINT;
        this.tint = (tint >>> 24) == 255 ? tint : NIGHT;
        this.opacity = opacity == 80 || opacity == 90 ? opacity : 100;
        day = palette(effective(false));
        night = effective(true) == effective(false) ? day : palette(effective(true));
    }

    Mode mode() { return mode; }
    int accent() { return accent; }
    int tint() { return tint; }
    int opacity() { return opacity; }
    @Override public boolean equals(Object other) {
        return other instanceof LibraryTheme t && mode == t.mode && accent == t.accent
                && tint == t.tint && opacity == t.opacity;
    }
    @Override public int hashCode() { return Objects.hash(mode, accent, tint, opacity); }
    @Override public String toString() { return exportCode(); }

    static List<String> keys() { return List.of(MODE, ACCENT, TINT, OPACITY); }
    static LibraryTheme restore(Map<String, ?> values) {
        Mode mode = Mode.DARK;
        if (values.get(MODE) instanceof String name) try { mode = Mode.valueOf(name); }
        catch (IllegalArgumentException ignored) {}
        // Missing values take the approved mint/night defaults. A stored
        // legacy blue or navy (even the original default) is explicit data,
        // never silently replaced by a migration.
        return new LibraryTheme(mode, number(values, ACCENT, DEFAULT.accent),
                number(values, TINT, DEFAULT.tint), number(values, OPACITY, 100));
    }
    private static int number(Map<String, ?> values, String key, int fallback) {
        return values.get(key) instanceof Integer n ? n : fallback;
    }
    Mode effective(boolean systemDark) { return mode == Mode.SYSTEM ? (systemDark ? Mode.DARK : Mode.LIGHT) : mode; }

    private Palette palette(Mode mode) {
        boolean light = mode == Mode.LIGHT, oled = mode == Mode.AMOLED;
        boolean standardTint = tint == NIGHT, standardAccent = accent == MINT;
        int bg, deep, panel, surface, outline, selected, active;
        if (light) {
            bg = standardTint ? 0xfff8fafc : mix(0xfff8fafc, tint, 5);
            deep = standardTint ? 0xfff2f5f8 : mix(0xfff2f5f8, tint, 7);
            panel = standardTint ? 0xffffffff : mix(0xffffffff, tint, 4);
            surface = standardTint ? 0xffedf2f8 : mix(0xffedf2f8, tint, 8);
            outline = mix(0xffbac5d6, tint, 12);
            selected = mix(0xfff3f7ff, accent, 14);
            active = mix(0xffedf2f8, accent, 20);
        } else {
            bg = oled ? 0xff000000 : standardTint ? NIGHT : mix(NIGHT, tint, 16);
            deep = oled ? 0xff000000 : standardTint ? 0xff060d19 : mix(0xff060d19, tint, 10);
            panel = oled ? mix(0xff111111, tint, 8) : standardTint ? 0xff121e34 : mix(0xff121e34, tint, 10);
            surface = oled ? mix(0xff1d1d1d, tint, 8) : standardTint ? 0xff16223a : mix(0xff16223a, tint, 10);
            outline = standardTint ? 0xff344660 : mix(0xff344660, tint, 12);
            selected = standardAccent ? 0xff1c3844 : mix(0xff16223a, accent, 15);
            active = standardAccent ? 0xff223653 : mix(0xff223653, accent, 12);
        }

        // Include both extreme backdrops at the selected translucency. Any
        // opaque artwork/gradient pixel lies between them in each channel.
        int[] ordinaryFaces = new int[]{bg, deep, panel, surface, selected, active,
                composite(withOpacity(panel), 0xff000000), composite(withOpacity(panel), 0xffffffff),
                composite(withOpacity(surface), 0xff000000), composite(withOpacity(surface), 0xffffffff)};
        // Explicit library background tones remain user-selectable. Light
        // mode washes them toward its base; include that darkest possible
        // wash when deriving text and focus colours.
        var tones = LibraryBackground.Tone.values();
        int[] faces = java.util.Arrays.copyOf(ordinaryFaces, ordinaryFaces.length + tones.length);
        for (int i = 0; i < tones.length; i++)
            faces[ordinaryFaces.length + i] = backgroundFor(mode, bg, tones[i].color);
        int text = legible(light ? 0xff101c2c : 0xfff1f5ff, faces, 4.5, !light);
        int subtle = legible(light ? 0xff38495e : 0xffb5c4dc, faces, 4.5, !light);
        int highlight = legible(accent, faces, 4.5, !light);
        int primary = legible(accent, faces, 3.0, !light);
        int primaryText = contrastRatio(NIGHT, primary) >= 4.5 ? NIGHT
                : contrastRatio(0xff000000, primary) >= contrastRatio(0xffffffff, primary) ? 0xff000000 : 0xffffffff;
        int strongOutline = legible(light ? 0xff667588 : 0xff7385a2, faces, 3.0, !light);
        return new Palette(bg, deep, panel, surface, outline, selected, active, highlight,
                text, subtle, primary, primaryText, strongOutline);
    }

    private Palette chosen(boolean systemDark) { return systemDark ? night : day; }
    int primaryFill(boolean systemDark) { return chosen(systemDark).primary(); }
    int primaryText(boolean systemDark) { return chosen(systemDark).onPrimary(); }
    int controlOutline(boolean systemDark) { return chosen(systemDark).controlOutline(); }
    int color(int semantic, boolean systemDark) {
        Palette p = chosen(systemDark);
        return switch (semantic) {
            case BrandColors.BACKGROUND -> p.background();
            case BrandColors.DEEP -> p.deep();
            case BrandColors.PANEL -> p.panel();
            case BrandColors.SURFACE -> p.surface();
            case BrandColors.OUTLINE -> p.outline();
            case BrandColors.ACCENT -> p.accent();
            case BrandColors.ACTIVE -> p.active();
            case BrandColors.HIGHLIGHT -> p.highlight();
            case BrandColors.TEXT -> p.text();
            case BrandColors.SUBTLE -> p.subtle();
            case BrandColors.PRIMARY -> p.primary();
            case BrandColors.ON_PRIMARY -> p.onPrimary();
            case BrandColors.CONTROL_OUTLINE -> p.controlOutline();
            default -> semantic;
        };
    }
    private int withOpacity(int color) {
        return (color & 0x00ffffff) | ((255 * opacity / 100) << 24);
    }
    int panel(int semantic, boolean systemDark) {
        int mapped = color(semantic, systemDark);
        return semantic == BrandColors.PANEL || semantic == BrandColors.SURFACE ? withOpacity(mapped) : mapped;
    }
    /** The historical navy background enum is a semantic default sentinel;
     * explicit tint preferences and other chosen background tones stay intact. */
    int background(int tone, boolean systemDark) {
        return backgroundFor(effective(systemDark), color(BrandColors.BACKGROUND, systemDark), tone);
    }
    private static int backgroundFor(Mode mode, int base, int tone) {
        if (tone == BrandColors.BACKGROUND) return base;
        if (mode == Mode.LIGHT) return mix(base, tone, 8);
        if (mode == Mode.AMOLED) return mix(0xff000000, tone, 25);
        return tone;
    }
    int imageWash(boolean systemDark) {
        return effective(systemDark) == Mode.LIGHT ? color(BrandColors.BACKGROUND, systemDark) : 0xff000000;
    }
    int imageShade(int normalShade, boolean systemDark) {
        return effective(systemDark) == Mode.LIGHT ? Math.max(224, normalShade) : normalShade;
    }

    static int composite(int foreground, int opaqueBackground) {
        int alpha = foreground >>> 24, result = 0xff000000;
        for (int shift = 16; shift >= 0; shift -= 8)
            result |= (((foreground >>> shift & 255) * alpha
                    + (opaqueBackground >>> shift & 255) * (255 - alpha) + 127) / 255) << shift;
        return result;
    }
    private static int mix(int a, int b, int bPercent) {
        int result = 0xff000000;
        for (int shift = 16; shift >= 0; shift -= 8)
            result |= (((a >>> shift & 255) * (100 - bPercent) + (b >>> shift & 255) * bPercent) / 100) << shift;
        return result;
    }
    private static double[] linearTable() {
        double[] values = new double[256];
        for (int i = 0; i < 256; i++) {
            double s = i / 255.0;
            values[i] = s <= .04045 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4);
        }
        return values;
    }
    static double luminance(int color) {
        return .2126 * LINEAR[color >>> 16 & 255] + .7152 * LINEAR[color >>> 8 & 255] + .0722 * LINEAR[color & 255];
    }
    static double contrastRatio(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }
    private static boolean readable(int color, int[] faces, double minimum) {
        for (int face : faces) if (contrastRatio(color, face) < minimum) return false;
        return true;
    }
    private static int legible(int color, int[] faces, double minimum, boolean lighter) {
        if (readable(color, faces, minimum)) return color;
        int endpoint = lighter ? 0xffffffff : 0xff000000;
        int low = 1, high = 100;
        while (low < high) {
            int middle = (low + high) / 2;
            if (readable(mix(color, endpoint, middle), faces, minimum)) high = middle;
            else low = middle + 1;
        }
        int result = mix(color, endpoint, low);
        return readable(result, faces, minimum) ? result : endpoint;
    }
    static String hex(int color) { return String.format(Locale.ROOT, "#%06X", color & 0xffffff); }
    static int parseHex(String text) {
        if (text == null || !text.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("RGB");
        return 0xff000000 | Integer.parseInt(text.substring(1), 16);
    }
    String exportCode() { return "VITA-NATIVE-THEME/1;" + mode.name() + ";" + hex(accent) + ";" + hex(tint) + ";" + opacity; }
    static LibraryTheme importCode(String text) {
        if (text == null || text.length() > 160) throw new IllegalArgumentException("Theme");
        String[] parts = text.strip().split(";", -1);
        if (parts.length != 5 || !parts[0].equals("VITA-NATIVE-THEME/1")
                || !(parts[4].equals("80") || parts[4].equals("90") || parts[4].equals("100")))
            throw new IllegalArgumentException("Theme format");
        return new LibraryTheme(Mode.valueOf(parts[1]), parseHex(parts[2]), parseHex(parts[3]),
                Integer.parseInt(parts[4]));
    }
}
