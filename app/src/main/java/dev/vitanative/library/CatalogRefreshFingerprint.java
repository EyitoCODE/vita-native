package dev.vitanative.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import java.util.Map;
import java.util.TreeMap;

/** Stable view-relevant signature for a full catalog scan. Confined to the scan worker. */
record CatalogRefreshFingerprint(Map<String, Item> games, Map<String, String> updates, int unavailable, int pending) {
    record Item(String name, String version, String source, boolean local, String archive, String root,
                boolean legacy, long art, long icon, String backgroundRevision, boolean ready, boolean installedStandalone, boolean disconnected,
                boolean data, boolean recorded, boolean buildable, boolean compiledMissing) {}
    static CatalogRefreshFingerprint capture(Context context, LibraryFiles.Catalog catalog) {
        var rows = new TreeMap<String, Item>();
        for (var entry : catalog.entries()) {
            Game game = entry.game();
            var archived = entry.archive();
            var build = new HostedBuild(context, game.titleId(), game.name(), game.version());
            rows.put(game.titleId(), new Item(game.name(), game.version(), uri(entry.source()), entry.localSource(),
                    archived == null ? "" : uri(archived.uri()), archived == null ? "" : archived.selected().prefix(),
                    archived != null && archived.legacySingle(), artwork(entry.artwork()), artwork(entry.icon()),
                    backgroundRevision(context, game.titleId()), build.ready(),
                    context.getPackageManager().getLaunchIntentForPackage(game.nativePackage()) != null,
                    GameDataStorage.unavailable(build), build.hasData(), build.hasRecordedPreparedBuild(),
                    build.canBuild(), build.missingCompiledFilesInPreparedOnly()));
        }
        var updates = new TreeMap<String, String>();
        catalog.updates().forEach((id, update) -> updates.put(id, uri(update.uri()) + "\n" + update.version()));
        return new CatalogRefreshFingerprint(Map.copyOf(rows), Map.copyOf(updates),
                catalog.health().unavailable(), catalog.health().pending());
    }
    private static String backgroundRevision(Context context, String title) {
        try { return CustomCovers.revision(context, title, ArtworkRole.BACKGROUND); }
        catch (java.io.IOException | RuntimeException unavailable) { return "unavailable"; }
    }
    private static String uri(android.net.Uri uri) { return uri == null ? "" : uri.toString(); }
    private static long artwork(Drawable drawable) {
        if (drawable == null) return 0;
        if (!(drawable instanceof BitmapDrawable image)) return drawable.getClass().getName().hashCode();
        Bitmap bitmap = image.getBitmap();
        if (bitmap == null || bitmap.isRecycled()) return 0;
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        long hash = 0xcbf29ce484222325L ^ ((long) w << 32) ^ h;
        // Catalog covers are bounded thumbnails. Use full rows up to 512x512; larger
        // legacy images are sampled rather than allocating a full bitmap on each scan.
        int stride = Math.max(1, (Math.max(w, h) + 511) / 512);
        try {
            if (stride == 1 && bitmap.getConfig() != Bitmap.Config.HARDWARE) {
                int[] row = new int[w];
                for (int y = 0; y < h; y++) {
                    bitmap.getPixels(row, 0, w, 0, y, w, 1);
                    for (int pixel : row) hash = (hash ^ pixel) * 0x100000001b3L;
                }
            } else if (bitmap.getConfig() != Bitmap.Config.HARDWARE) {
                for (int y = 0; y < h; y += stride)
                    for (int x = 0; x < w; x += stride) hash = (hash ^ bitmap.getPixel(x, y)) * 0x100000001b3L;
            } else return hash ^ System.identityHashCode(bitmap);
        } catch (RuntimeException unreadable) { return hash ^ System.identityHashCode(bitmap); }
        return hash;
    }
}
