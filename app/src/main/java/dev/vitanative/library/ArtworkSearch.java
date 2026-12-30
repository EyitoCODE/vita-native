package dev.vitanative.library;

import java.net.URLEncoder;

/** Fixed external image-search destination. Never makes a network request in Vita Native. */
final class ArtworkSearch {
    private ArtworkSearch() {}
    static String query(String title, String titleId, ArtworkRole role) {
        var spec = TitleArtworkSpec.from(title, titleId);
        if (spec.titleId().isEmpty() || role == null) throw new IllegalArgumentException("Invalid artwork search");
        String identity = spec.title().equals(spec.titleId()) ? spec.titleId() : spec.title() + " " + spec.titleId();
        String category = switch (role) {
            case COVER -> "cover artwork";
            case ICON -> "game icon";
            case BACKGROUND -> "background artwork";
        };
        // Region derives from the exact Vita title ID, never the user's
        // location. Unknown region adds nothing; search remains user initiated.
        LibraryRegion region = LibraryRegion.forTitle(spec.titleId());
        String regionTerm = region == LibraryRegion.UNKNOWN ? "" : " " + region.defaultLabel;
        return identity + " PlayStation Vita" + regionTerm + " " + category;
    }
    static String url(String title, String titleId, ArtworkRole role) {
        try {
            return "https://www.google.com/search?tbm=isch&q="
                    + URLEncoder.encode(query(title, titleId, role), "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }
}
