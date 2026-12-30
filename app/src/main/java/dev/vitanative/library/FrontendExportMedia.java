package dev.vitanative.library;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Export only the reviewed local artwork and generated, bounded metadata/templates. */
final class FrontendExportMedia {
    private static final int MAX_EDGE = 1024, MAX_PNG = 6 * 1024 * 1024;
    private FrontendExportMedia() {}

    static byte[] png(Drawable artwork) throws IOException {
        int width = artwork.getIntrinsicWidth(), height = artwork.getIntrinsicHeight();
        if (width <= 0 || height <= 0) throw new IOException("Artwork dimensions unavailable.");
        int edge = Math.max(width, height);
        int w = Math.max(1, (int) ((long) width * Math.min(edge, MAX_EDGE) / edge));
        int h = Math.max(1, (int) ((long) height * Math.min(edge, MAX_EDGE) / edge));
        Bitmap output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(output);
            if (artwork instanceof BitmapDrawable image) {
                Bitmap original = image.getBitmap();
                Bitmap bitmap = original.getConfig() == Bitmap.Config.HARDWARE
                        ? original.copy(Bitmap.Config.ARGB_8888, false) : original;
                if (bitmap == null) throw new IOException("Artwork cannot be read.");
                try { canvas.drawBitmap(bitmap, null, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG)); }
                finally { if (bitmap != original) bitmap.recycle(); }
            } else {
                artwork.setBounds(0, 0, w, h);
                artwork.draw(canvas);
            }
            var bytes = new ByteArrayOutputStream();
            if (!output.compress(Bitmap.CompressFormat.PNG, 100, bytes) || bytes.size() > MAX_PNG)
                throw new IOException("Artwork export exceeds the supported size.");
            return bytes.toByteArray();
        } finally { output.recycle(); }
    }

    static byte[] bundle(FrontendTemplates.Template template, String metadata, byte[] artwork) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            put(zip, template.markerName(), template.markerText().getBytes(StandardCharsets.UTF_8));
            put(zip, template.templateName(), template.text().getBytes(StandardCharsets.UTF_8));
            put(zip, template.shortcut().id() + ".json", metadata.getBytes(StandardCharsets.UTF_8));
            if (artwork != null) {
                if (artwork.length > MAX_PNG) throw new IOException("Artwork export is too large.");
                put(zip, template.shortcut().id() + ".png", artwork);
            }
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        // All names are generated from canonical IDs and fixed enum slugs.
        if (!name.matches("[A-Za-z0-9_.-]+")) throw new IOException("Invalid exported file name.");
        var entry = new ZipEntry(name);
        entry.setTime(0);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }
}
