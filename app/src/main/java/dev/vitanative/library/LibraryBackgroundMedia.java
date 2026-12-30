package dev.vitanative.library;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Bounded background decode/blur on a worker; never modifies the source or the cover cache. */
final class LibraryBackgroundMedia {
    private static final int MAX_BYTES = 8 * 1024 * 1024, MAX_SOURCE = 8192, MAX_EDGE = 1024;

    private LibraryBackgroundMedia() {}

    static Bitmap preview(Context context, Uri uri) throws IOException {
        if (!"content".equals(uri.getScheme())) throw new IOException("Choose an image through Android Files.");
        try (var input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Wallpaper unavailable.");
            byte[] bytes = StreamReads.read(input, MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Choose an image no larger than 8 MiB.");
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), (decoder, info, source) -> {
                String type = info.getMimeType();
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), edge = Math.max(w,h);
                if (w < 1 || h < 1 || edge > MAX_SOURCE
                        || !("image/png".equals(type) || "image/jpeg".equals(type) || "image/webp".equals(type)))
                    throw new IllegalArgumentException("Choose a PNG, JPEG or WebP image up to 8192 pixels.");
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                if (edge > MAX_EDGE) decoder.setTargetSize(Math.max(1, w * MAX_EDGE / edge), Math.max(1, h * MAX_EDGE / edge));
            });
        } catch (RuntimeException invalid) {
            throw new IOException("Wallpaper unavailable or invalid.", invalid);
        } catch (IOException unavailable) {
            if (unavailable.getClass() == IOException.class) throw unavailable;
            throw new IOException("Wallpaper unavailable or invalid.", unavailable);
        }
    }

    static Bitmap wallpaper(Context context, String reference, LibraryBackground options) throws IOException {
        Uri uri = Uri.parse(reference);
        if (context.getContentResolver().getPersistedUriPermissions().stream()
                .noneMatch(grant -> grant.isReadPermission() && uri.equals(grant.getUri())))
            throw new IOException("Choose the wallpaper again.");
        Bitmap source = preview(context, uri);
        try { return prepare(source, null, options); }
        finally { source.recycle(); }
    }

    static Bitmap artwork(Drawable art, LibraryBackground options) throws IOException {
        if (art == null) throw new IOException("No artwork for the selected game.");
        if (art instanceof BitmapDrawable bitmap) return prepare(bitmap.getBitmap(), null, options);
        return prepare(null, art, options);
    }

    private static Bitmap prepare(Bitmap bitmap, Drawable drawable, LibraryBackground options) throws IOException {
        int width = bitmap != null ? bitmap.getWidth() : Math.max(1, drawable.getIntrinsicWidth());
        int height = bitmap != null ? bitmap.getHeight() : Math.max(1, drawable.getIntrinsicHeight());
        int limit = options.blur() == 0 ? MAX_EDGE : 640;
        int edge = Math.max(width, height);
        if (edge <= 0) throw new IOException("Invalid artwork dimensions.");
        int w = Math.max(1, (int) ((long) width * Math.min(limit, edge) / edge));
        int h = Math.max(1, (int) ((long) height * Math.min(limit, edge) / edge));
        Bitmap output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        canvas.drawColor(options.first().color);
        if (bitmap != null) {
            Bitmap software = bitmap.getConfig() == Bitmap.Config.HARDWARE ? bitmap.copy(Bitmap.Config.ARGB_8888, false) : bitmap;
            if (software == null) throw new IOException("Artwork cannot be rendered.");
            try { canvas.drawBitmap(software, null, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG)); }
            finally { if (software != bitmap) software.recycle(); }
        } else {
            drawable.setBounds(0, 0, w, h);
            drawable.draw(canvas);
        }
        if (options.blur() != 0) {
            int[] pixels = new int[w * h];
            output.getPixels(pixels, 0, w, 0, 0, w, h);
            pixels = LibraryBackground.blurPixels(pixels, w, h, options.blur());
            output.setPixels(pixels, 0, w, 0, 0, w, h);
        }
        return output;
    }
}
