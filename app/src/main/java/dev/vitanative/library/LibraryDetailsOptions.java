package dev.vitanative.library;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Only a presentation preference. Name, state, Play, Settings and editor are always available. */
record LibraryDetailsOptions(Set<Part> visible) {
    static final String KEY = "library_details_sections";
    static final String SCREENSHOT_PREFIX = "library_details_screenshots.";
    static final int MAX_SCREENSHOTS = 4;
    enum Part { COVER, BACKGROUND, DESCRIPTION, SCREENSHOTS, EDITION, PLAYTIME, TROPHIES, COMPATIBILITY, STORAGE, DLC, PATCHES }

    LibraryDetailsOptions { visible = Set.copyOf(visible); }

    static LibraryDetailsOptions defaults() { return new LibraryDetailsOptions(EnumSet.allOf(Part.class)); }

    static LibraryDetailsOptions restore(Map<String, ?> preferences) {
        Object stored = preferences.get(KEY);
        if (!(stored instanceof String text)) return defaults();
        var parts = EnumSet.noneOf(Part.class);
        if (!text.isEmpty()) {
            for (String name : text.split(",", -1)) {
                try { parts.add(Part.valueOf(name)); }
                catch (IllegalArgumentException ignored) { /* Unknown part. */ }
            }
            if (parts.isEmpty()) return defaults();
        }
        return new LibraryDetailsOptions(parts);
    }

    boolean shows(Part part) { return visible.contains(part); }
    String encode() {
        return java.util.Arrays.stream(Part.values()).filter(visible::contains).map(Part::name)
                .collect(java.util.stream.Collectors.joining(","));
    }

    static String screenshotKey(String title) {
        if (!LibraryFavourites.validId(title)) throw new IllegalArgumentException("Invalid screenshot title");
        return SCREENSHOT_PREFIX + title;
    }

    static boolean isScreenshotKey(String key) {
        return key.startsWith(SCREENSHOT_PREFIX) && LibraryFavourites.validId(key.substring(SCREENSHOT_PREFIX.length()));
    }

    static Set<String> screenshotRefs(Object stored) {
        if (!(stored instanceof Set<?> values)) return Set.of();
        var refs = new java.util.TreeSet<String>();
        for (Object item : values) if (item instanceof String uri && uri.startsWith("content://")
                && uri.length() <= 2048 && !uri.isBlank()) refs.add(uri);
        return Set.copyOf(refs.stream().limit(MAX_SCREENSHOTS).collect(StreamLists.immutable()));
    }

    enum Field {
        DESCRIPTION("Description", 1600), PUBLISHER("Publisher", 100), GENRE("Genre", 80), RELEASE("Release date", 40);
        final String label;
        final int limit;
        Field(String label, int limit) { this.label = label; this.limit = limit; }
        String key(Game game) { return "local_metadata." + game.titleId() + "." + game.version() + "." + name(); }
        String clean(String raw) {
            String text = cleanDescription(raw);
            if (this != DESCRIPTION) text = text.replace('\n', ' ');
            return text.substring(0, text.offsetByCodePoints(0, Math.min(limit, text.codePointCount(0, text.length()))));
        }
    }

    static String cleanDescription(String raw) {
        if (raw == null) return "";
        StringBuilder clean = new StringBuilder();
        raw.codePoints().limit(1600).forEach(cp -> clean.appendCodePoint(
                cp == '\n' ? cp : Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT ? ' ' : cp));
        return clean.toString().trim();
    }
}
