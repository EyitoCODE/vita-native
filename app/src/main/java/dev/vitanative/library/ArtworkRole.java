package dev.vitanative.library;

/** Each title has three independent app-private override slots. Existing cover path is unchanged. */
enum ArtworkRole {
    COVER("custom-covers", CoverCrop.Aspect.ORIGINAL),
    ICON("custom-icons", CoverCrop.Aspect.SQUARE),
    BACKGROUND("custom-backgrounds", CoverCrop.Aspect.LANDSCAPE);

    final String directory;
    final CoverCrop.Aspect defaultAspect;
    ArtworkRole(String directory, CoverCrop.Aspect defaultAspect) {
        this.directory = directory;
        this.defaultAspect = defaultAspect;
    }

    static ArtworkRole restore(String value) {
        if (value == null) return COVER; // Historical in-flight picker only supported covers.
        try { return valueOf(value); }
        catch (IllegalArgumentException invalid) { return null; }
    }
}
