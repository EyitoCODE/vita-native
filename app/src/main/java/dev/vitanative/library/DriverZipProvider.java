package dev.vitanative.library;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Read-only, non-exported provider; only exact verified digest ZIPs are shareable
 * via the existing explicit driver launch URI grant. Staging files are inaccessible. */
public final class DriverZipProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    private File resolve(Uri uri) {
        return uri.getPathSegments().size() == 1 && uri.getQuery() == null
                ? DriverCatalog.archive(getContext(), uri.getLastPathSegment()) : null;
    }
    @Override public String getType(Uri uri) { return resolve(uri) == null ? null : "application/zip"; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolve(uri);
        if (!"r".equals(mode) || file == null || !file.isFile()) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        var cursor = new MatrixCursor(columns);
        File f = resolve(uri);
        if (f != null && f.isFile()) {
            Object[] values = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) values[i] = switch (columns[i]) {
                case OpenableColumns.DISPLAY_NAME -> f.getName();
                case OpenableColumns.SIZE -> f.length();
                default -> null;
            };
            cursor.addRow(values);
        }
        return cursor;
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
