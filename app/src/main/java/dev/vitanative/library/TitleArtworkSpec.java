package dev.vitanative.library;

/** Stable, local title artwork identity. No game files, external asset or generated bitmap is stored. */
record TitleArtworkSpec(String title, String titleId, int palette, int motif) {
    static TitleArtworkSpec from(String title, String titleId) {
        String id = titleId != null && titleId.matches("PCS[A-I][0-9]{5}") ? titleId : "";
        String safe = title == null ? "" : title.replaceAll("[\\p{Cc}\\p{Cf}]", " ")
                .replaceAll("\\s+", " ").trim();
        if (safe.codePointCount(0, safe.length()) > 100)
            safe = safe.substring(0, safe.offsetByCodePoints(0, 100)).trim();
        if (safe.isEmpty()) safe = id.isEmpty() ? "Untitled game" : id;
        int seed = (id + "\n" + safe).hashCode();
        return new TitleArtworkSpec(safe, id, Math.floorMod(seed, 6), Math.floorMod(seed >>> 8, 5));
    }
}
