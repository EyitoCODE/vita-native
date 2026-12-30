package dev.vitanative.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** User-provided covers are app-private overrides, never part of game data or the automatic art cache. */
final class CustomCovers {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_SOURCE_EDGE = 8192;
    private static final int MAX_COVER_EDGE = 512;

    private CustomCovers() {}

    private static Path file(Context context, String title, ArtworkRole role) {
        if (!HostedBuild.validTitle(title) || role == null) throw new IllegalArgumentException("Invalid artwork identity.");
        return context.getFilesDir().toPath().resolve(role.directory).resolve(title + ".png");
    }

    static synchronized boolean has(Context context, String title) {
        return has(context, title, ArtworkRole.COVER);
    }

    static synchronized boolean has(Context context, String title, ArtworkRole role) {
        return HostedBuild.validTitle(title) && role != null
                && Files.isRegularFile(file(context, title, role), java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    static Bitmap preview(Context context, Uri uri) throws IOException {
        return decode(context, uri, MAX_COVER_EDGE);
    }

    static Bitmap editSource(Context context, Uri uri) throws IOException {
        return decode(context, uri, 1024);
    }

    private static Bitmap decode(Context context, Uri uri, int limit) throws IOException {
        if (!"content".equals(uri.getScheme())) throw new IOException("Choose an image from Android Files.");
        try (var input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Cannot open this image.");
            byte[] bytes = StreamReads.read(input, MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Choose an image no larger than 4 MiB.");
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)),
                    (decoder, info, source) -> {
                        String type = info.getMimeType();
                        if (!"image/png".equals(type) && !"image/jpeg".equals(type) && !"image/webp".equals(type))
                            throw new IllegalArgumentException("Choose a PNG, JPEG, or WebP image.");
                        int width = info.getSize().getWidth();
                        int height = info.getSize().getHeight();
                        int edge = Math.max(width, height);
                        if (width < 1 || height < 1 || edge > MAX_SOURCE_EDGE)
                            throw new IllegalArgumentException("Image dimensions must be 8192 pixels or less.");
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        if (edge > limit) {
                            decoder.setTargetSize(Math.max(1, width * limit / edge),
                                    Math.max(1, height * limit / edge));
                        }
                    });
        } catch (IllegalArgumentException error) {
            throw new IOException(error.getMessage() == null ? "Choose a readable PNG, JPEG, or WebP image."
                    : error.getMessage(), error);
        } catch (ImageDecoder.DecodeException | SecurityException error) {
            throw new IOException("Choose a readable PNG, JPEG, or WebP image.", error);
        } catch (IOException error) {
            if (error.getClass() == IOException.class) throw error;
            throw new IOException("Could not open this image. Try choosing it again.", error);
        }
    }

    static synchronized Drawable load(Context context, String title) {
        return load(context, title, ArtworkRole.COVER);
    }

    static synchronized Drawable load(Context context, String title, ArtworkRole role) {
        Bitmap bitmap = loadBitmap(context, title, role);
        return bitmap == null ? null : new BitmapDrawable(context.getResources(), bitmap);
    }

    static synchronized Bitmap loadBitmap(Context context, String title, ArtworkRole role) {
        if (!has(context, title, role)) return null;
        Path path = file(context, title, role);
        try {
            if (Files.size(path) > MAX_BYTES) return null;
            byte[] bytes;
            try (var input = Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                bytes = StreamReads.read(input, MAX_BYTES + 1);
            }
            if (bytes.length > MAX_BYTES) return null;
            var bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth < 1 || bounds.outHeight < 1
                    || Math.max(bounds.outWidth, bounds.outHeight) > MAX_COVER_EDGE) return null;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** Compare exact bytes of the current override, never an automatic embedded or linked cover. */
    static synchronized String revision(Context context, String title, ArtworkRole role) throws IOException {
        Path cover = file(context, title, role);
        if (Files.notExists(cover, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return "none";
        if (!Files.isRegularFile(cover, java.nio.file.LinkOption.NOFOLLOW_LINKS) || Files.size(cover) > MAX_BYTES)
            throw new IOException("The current cover override cannot be reviewed.");
        byte[] bytes;
        try (var input = Files.newInputStream(cover)) { bytes = StreamReads.read(input, MAX_BYTES + 1); }
        if (bytes.length > MAX_BYTES) throw new IOException("The current cover override is too large.");
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            var out = new StringBuilder(64);
            for (byte b : digest) out.append(Character.forDigit((b >>> 4) & 15,16))
                    .append(Character.forDigit(b & 15,16));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static synchronized Bitmap editCurrent(Context context, String title, ArtworkRole role, String before) throws IOException {
        if ("none".equals(before) || !before.equals(revision(context, title, role)))
            throw new IOException("The artwork changed. Reopen the editor.");
        Bitmap current = loadBitmap(context, title, role);
        if (current == null) throw new IOException("The artwork cannot be opened.");
        return current;
    }

    static synchronized void saveReviewed(Context context, String title, ArtworkRole role, String before, Bitmap image) throws IOException {
        if (!before.equals(revision(context, title, role))) throw new IOException("The artwork changed. Reopen the editor.");
        if (image.getWidth() < 1 || image.getHeight() < 1
                || Math.max(image.getWidth(), image.getHeight()) > MAX_COVER_EDGE)
            throw new IOException("The edited cover has invalid dimensions.");
        save(context, title, role, image);
    }

    static synchronized void removeReviewed(Context context, String title, ArtworkRole role, String before) throws IOException {
        if (!before.equals(revision(context, title, role))) throw new IOException("The artwork changed. Reopen the editor.");
        remove(context, title, role);
    }

    record ResetItem(String title, ArtworkRole role, String revision, long bytes) {}
    record ResetResult(int removed, boolean cleanupPending) {}
    @FunctionalInterface interface ResetCommit { void commit() throws IOException; }

    private static final String RESET_STAGE_PREFIX = "artwork-reset-";
    private static final String RESET_COMMITTED = "committed";

    /** Recover interrupted reset staging without touching unrelated directories or overwriting newer art.
     * A committed marker means only the reviewed temporary copies are discarded; otherwise restore them. */
    static synchronized boolean recoverInterruptedResets(Context context) {
        Path root = context.getFilesDir().toPath();
        boolean complete = true;
        int batches = 0;
        try (var stages = Files.newDirectoryStream(root, RESET_STAGE_PREFIX + "*")) {
            for (Path stage : stages) {
                if (++batches > 64) return false;
                String name = stage.getFileName().toString();
                if (!name.matches("artwork-reset-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
                        || !Files.isDirectory(stage, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
                Path marker = stage.resolve(RESET_COMMITTED);
                boolean committed = Files.isRegularFile(marker, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        && Files.size(marker) == 4 && java.util.Arrays.equals(Files.readAllBytes(marker),
                                new byte[]{'d','o','n','e'});
                boolean cleaned = true;
                int count = 0;
                try (var entries = Files.newDirectoryStream(stage)) {
                    for (Path copy : entries) {
                        if (++count > 4097) { cleaned = false; break; }
                        if (copy.equals(marker)) continue;
                        String member = copy.getFileName().toString();
                        ArtworkRole role = null;
                        String title = null;
                        for (var candidate : ArtworkRole.values()) {
                            String prefix = candidate.name() + "-";
                            if (member.startsWith(prefix) && member.endsWith(".png")) {
                                String id = member.substring(prefix.length(), member.length()-4);
                                if (HostedBuild.validTitle(id)) { role = candidate; title = id; }
                                break;
                            }
                        }
                        if (role == null || !Files.isRegularFile(copy, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                            cleaned = false;
                            continue;
                        }
                        try {
                            if (committed) Files.deleteIfExists(copy);
                            else {
                                Path original = file(context, title, role);
                                Path directory = original.getParent();
                                if (Files.notExists(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                                    Files.createDirectory(directory);
                                if (!Files.isDirectory(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                                        || !Files.notExists(original, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                                    cleaned = false; // Keep the recovery copy when a newer override exists.
                                    continue;
                                }
                                Files.move(copy, original, StandardCopyOption.ATOMIC_MOVE);
                            }
                        } catch (IOException | RuntimeException unavailable) { cleaned = false; }
                    }
                }
                if (cleaned) try {
                    if (Files.isRegularFile(marker, java.nio.file.LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(marker);
                    Files.delete(stage);
                } catch (IOException | RuntimeException unavailable) { cleaned = false; }
                if (!cleaned) complete = false;
            }
        } catch (IOException | RuntimeException unavailable) { complete = false; }
        return complete;
    }

    /** Review only canonical override files in the three fixed role directories. Never scan game data. */
    static synchronized java.util.List<ResetItem> reviewReset(Context context) throws IOException {
        if (!recoverInterruptedResets(context))
            throw new IOException("An interrupted artwork reset still has recovery copies. No new artwork reset was started.");
        var items = new java.util.ArrayList<ResetItem>();
        for (var role : ArtworkRole.values()) {
            Path directory = context.getFilesDir().toPath().resolve(role.directory);
            if (Files.notExists(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isDirectory(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Artwork directory is unavailable. No artwork was reset.");
            int seen = 0;
            try (var entries = Files.newDirectoryStream(directory)) {
                for (Path path : entries) {
                    if (++seen > 8192) throw new IOException("Too many artwork entries to review safely.");
                    String name = path.getFileName().toString();
                    if (!name.endsWith(".png")) continue;
                    String title = name.substring(0, name.length() - 4);
                    if (!HostedBuild.validTitle(title)) continue; // Includes unrelated/temp entries.
                    String before = revision(context, title, role);
                    if ("none".equals(before)) throw new IOException("Artwork changed during review.");
                    if (items.size() >= 4096) throw new IOException("Too many custom artwork overrides to review.");
                    items.add(new ResetItem(title, role, before, Files.size(path)));
                }
            }
        }
        items.sort(java.util.Comparator.comparing((ResetItem item) -> item.role().ordinal())
                .thenComparing(ResetItem::title));
        return java.util.List.copyOf(items);
    }

    /** Move only the reviewed overrides to a private staging directory, commit the reviewed preferences,
     * then discard the staged copies. On an ordinary failure, restore without overwriting newer files. */
    static synchronized ResetResult resetReviewed(Context context, java.util.List<ResetItem> approved,
                                                  ResetCommit commit) throws IOException {
        if (!reviewReset(context).equals(approved)) throw new IOException("Artwork changed. Review the reset again.");
        if (approved.isEmpty()) {
            commit.commit();
            return new ResetResult(0, false);
        }
        Path stage = Files.createDirectory(context.getFilesDir().toPath().resolve(RESET_STAGE_PREFIX + java.util.UUID.randomUUID()));
        Path marker = stage.resolve(RESET_COMMITTED);
        var moved = new java.util.LinkedHashMap<ResetItem,Path>();
        boolean preferencesCommitted = false;
        try {
            for (var item : approved) {
                Path original = file(context, item.title(), item.role());
                if (!item.revision().equals(revision(context, item.title(), item.role())))
                    throw new IOException("Artwork changed. Review the reset again.");
                Path staged = stage.resolve(item.role().name() + "-" + item.title() + ".png");
                Files.move(original, staged, StandardCopyOption.ATOMIC_MOVE);
                moved.put(item, staged);
            }
            commit.commit();
            preferencesCommitted = true;
            try (var channel = java.nio.channels.FileChannel.open(marker, java.nio.file.StandardOpenOption.CREATE_NEW,
                    java.nio.file.StandardOpenOption.WRITE)) {
                var bytes = ByteBuffer.wrap(new byte[]{'d','o','n','e'});
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
        } catch (IOException | RuntimeException failure) {
            boolean recovered = true;
            // A partial marker must never make recovery discard uncommitted artwork.
            try { Files.deleteIfExists(marker); }
            catch (IOException | RuntimeException unavailable) { recovered = false; }
            for (var entry : moved.entrySet()) {
                try {
                    Path original = file(context, entry.getKey().title(), entry.getKey().role());
                    if (!Files.notExists(original, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        recovered = false;
                        continue;
                    }
                    Files.move(entry.getValue(), original, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException | RuntimeException rollbackFailure) { recovered = false; }
            }
            if (recovered) try { Files.deleteIfExists(stage); }
            catch (IOException | RuntimeException ignored) {}
            if (!recovered) throw new IOException("Reset stopped; some original artwork copies remain safely in app-private recovery storage.", failure);
            throw new IOException(preferencesCommitted
                    ? "Artwork was restored after a reset recovery error; the reviewed preferences may already be reset."
                    : "Reset was not completed. Reviewed artwork was restored.", failure);
        }
        boolean cleanup = false;
        for (Path staged : moved.values()) {
            try { Files.deleteIfExists(staged); }
            catch (IOException | RuntimeException unavailable) { cleanup = true; }
        }
        if (!cleanup) try {
            Files.deleteIfExists(marker);
            Files.deleteIfExists(stage);
        } catch (IOException | RuntimeException unavailable) { cleanup = true; }
        return new ResetResult(moved.size(), cleanup);
    }

    private static synchronized void save(Context context, String title, ArtworkRole role, Bitmap image) throws IOException {
        Path cover = file(context, title, role);
        Path staged = null;
        try {
            Files.createDirectories(cover.getParent());
            staged = Files.createTempFile(cover.getParent(), ".cover-", ".png");
            try (var output = new FileOutputStream(staged.toFile())) {
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, output))
                    throw new IOException("Could not write the cover image.");
                output.getFD().sync();
            }
            Files.move(staged, cover, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException error) {
            throw new IOException("Could not save the cover. The existing artwork was not changed.", error);
        } finally {
            if (staged != null) {
                try { Files.deleteIfExists(staged); }
                catch (IOException ignored) { /* An unused temporary file does not affect the library. */ }
            }
        }
    }

    private static synchronized void remove(Context context, String title, ArtworkRole role) throws IOException {
        try { Files.deleteIfExists(file(context, title, role)); }
        catch (IOException error) { throw new IOException("Could not remove the custom cover.", error); }
    }
}
