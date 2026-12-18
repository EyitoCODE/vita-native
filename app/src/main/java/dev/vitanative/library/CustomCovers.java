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

    private static Path file(Context context, String title) {
        if (!HostedBuild.validTitle(title)) throw new IllegalArgumentException("Invalid Vita title ID.");
        return context.getFilesDir().toPath().resolve("custom-covers").resolve(title + ".png");
    }

    static synchronized boolean has(Context context, String title) {
        return HostedBuild.validTitle(title) && Files.isRegularFile(file(context, title));
    }

    static Bitmap preview(Context context, Uri uri) throws IOException {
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
                        if (edge > MAX_COVER_EDGE) {
                            decoder.setTargetSize(Math.max(1, width * MAX_COVER_EDGE / edge),
                                    Math.max(1, height * MAX_COVER_EDGE / edge));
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
        if (!has(context, title)) return null;
        try (var input = Files.newInputStream(file(context, title))) {
            var bitmap = BitmapFactory.decodeStream(input);
            return bitmap == null ? null : new BitmapDrawable(context.getResources(), bitmap);
        } catch (IOException | RuntimeException unreadable) {
            return null;  // The catalog can still use its normal artwork.
        }
    }

    static synchronized void save(Context context, String title, Bitmap image) throws IOException {
        Path cover = file(context, title);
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

    static synchronized void remove(Context context, String title) throws IOException {
        try { Files.deleteIfExists(file(context, title)); }
        catch (IOException error) { throw new IOException("Could not remove the custom cover.", error); }
    }
}
