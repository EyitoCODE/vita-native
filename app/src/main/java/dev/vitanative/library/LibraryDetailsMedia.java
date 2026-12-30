package dev.vitanative.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Bounded read-only metadata from the exact hosted title. No online retrieval or gallery scan. */
final class LibraryDetailsMedia {
    private static final LinkOption NO_LINK = LinkOption.NOFOLLOW_LINKS;
    private static final int SFO_LIMIT = 128 * 1024, IMAGE_LIMIT = 4 * 1024 * 1024;

    private LibraryDetailsMedia() {}

    static Path appRoot(Context context, HostedBuild build) throws IOException {
        if (!HostedBuild.validTitle(build.titleId) || !Files.isDirectory(build.root, NO_LINK)
                || !Files.isDirectory(build.fs, NO_LINK)) throw new IOException("Hosted game data unavailable.");
        Path mount = build.fs.resolve("app0");
        if (!Files.isSymbolicLink(mount)) {
            if (!Files.isDirectory(mount, NO_LINK)) throw new IOException("No local app data.");
            return mount.toRealPath();
        }
        Path target = Files.readSymbolicLink(mount);
        Path configured = new VitaNativeStorage(context).gameRoot(build.titleId);
        if (configured == null || !target.isAbsolute() || target.getParent() == null
                || !configured.resolve(build.titleId).equals(target.getParent())
                || !target.getFileName().toString().matches("app0(-[a-f0-9-]{36})?")
                || !Files.isDirectory(target, NO_LINK) || !target.toRealPath().equals(target))
            throw new IOException("Game data mount unavailable.");
        return target;
    }

    private static byte[] read(Path root, String relative, int limit) throws IOException {
        Path current = root;
        Path path = java.nio.file.Paths.get(relative);
        for (Path element : path) {
            if (element.toString().equals("..")) throw new IOException("Invalid metadata path.");
            current = current.resolve(element);
            if (Files.isSymbolicLink(current)) throw new IOException("Redirected metadata path.");
        }
        if (!Files.isRegularFile(current, NO_LINK) || Files.size(current) > limit
                || !current.toRealPath().startsWith(root)) return null;
        try (var input = Files.newInputStream(current, NO_LINK)) {
            byte[] contents = StreamReads.read(input, limit + 1);
            return contents.length <= limit ? contents : null;
        }
    }

    private static byte[] sfo(Path app, Game game) throws IOException {
        byte[] bytes = read(app, "sce_sys/param.sfo", SFO_LIMIT);
        if (bytes == null || !game.titleId().equals(LibraryFiles.readSfoTitleId(bytes)))
            throw new IOException("Local title metadata unavailable.");
        long expected = GameUpdateReview.number(game.version());
        long actual = GameUpdateReview.number(LibraryFiles.readSfoString(bytes, "APP_VER"));
        if (expected >= 0 && expected != actual) throw new IOException("Local game revision changed.");
        return bytes;
    }

    static String description(Context context, HostedBuild build, Game game) throws IOException {
        byte[] bytes = sfo(appRoot(context, build), game);
        String description = LibraryFiles.readSfoString(bytes, "DESCRIPTION");
        if (description.isBlank()) description = LibraryFiles.readSfoString(bytes, "DESC");
        return LibraryDetailsOptions.cleanDescription(description);
    }

    static Bitmap background(Context context, HostedBuild build, Game game) throws IOException {
        Bitmap custom = CustomCovers.loadBitmap(context, game.titleId(), ArtworkRole.BACKGROUND);
        if (custom != null) return custom;
        Path root = appRoot(context, build);
        sfo(root, game);
        for (String relative : new String[]{"sce_sys/pic0.png", "sce_sys/livearea/contents/bg0.png",
                "sce_sys/livearea/contents/bg.png"}) {
            byte[] bytes = read(root, relative, IMAGE_LIMIT);
            if (bytes == null) continue;
            var bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 4096 || bounds.outHeight > 4096)
                continue;
            var decode = new BitmapFactory.Options();
            decode.inSampleSize = 1;
            int edge = Math.max(bounds.outWidth, bounds.outHeight);
            while (edge / decode.inSampleSize > 1024) decode.inSampleSize *= 2;
            Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, decode);
            if (bitmap != null) return bitmap;
        }
        return null;
    }
}
